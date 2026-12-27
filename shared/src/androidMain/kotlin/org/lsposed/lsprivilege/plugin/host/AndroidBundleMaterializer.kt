package org.lsposed.lsprivilege.plugin.host

import org.apache.felix.utils.manifest.Parser
import org.osgi.framework.Constants
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.jar.JarFile
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Exact immutable code and resource paths prepared from one captured module artifact. */
internal class AndroidBundleRevision(
    val location: String,
    archive: File,
    classPathFiles: List<File>,
    nativeLibraryDirectories: List<File> = emptyList(),
    val nativeAbi: String? = null,
    val nativeRoot: File? = null,
    val nativeLinkDirectory: File? = null,
) {
    val archive: File = archive.canonicalFile
    val classPathFiles: List<File> = classPathFiles.map { it.canonicalFile }
    val nativeLibraryDirectories: List<File> = nativeLibraryDirectories.map { it.canonicalFile }

    init {
        require(location.isNotBlank())
        require(this.archive.isFile) { "Missing frozen module artifact: ${this.archive}" }
        require(this.classPathFiles.all(File::isFile)) { "Missing Android class/resource path for $location" }
        require(this.nativeLibraryDirectories.all(File::isDirectory)) { "Missing native directory for $location" }
    }
}

/** A captured native input selected upstream for the process ABI. */
internal data class AndroidNativeLibrary(
    val abi: String,
    val source: File,
    val relativePath: String,
    val archiveEntry: String? = null,
)

/**
 * Owns only derived files and the transferred retention of immutable source artifacts.
 * The execution owner closes this after all class/resource/native users finish, not on framework STOPPED.
 */
internal class MaterializedAndroidBundle internal constructor(
    val revision: AndroidBundleRevision,
    private val directory: File,
    private val retainedInputs: AutoCloseable,
) : AutoCloseable {
    private var closed = false

    @Synchronized override fun close() {
        if (closed) return
        deleteMaterializedDirectory(directory)
        retainedInputs.close()
        closed = true
    }
}

/** A loader keeps this token reachable; the cleanup action contains paths only, never a loader. */
internal class AndroidMaterialRetention(directory: File) : AutoCloseable {
    private val reference = Reaper.register(this, directory.canonicalFile)
    override fun close() = reference.release()

    private class RetainedDirectory(owner: Any, val directory: File, queue: java.lang.ref.ReferenceQueue<Any>) :
        java.lang.ref.PhantomReference<Any>(owner, queue) {
        private var released = false
        @Synchronized fun release() {
            if (released) return
            deleteMaterializedDirectory(directory)
            released = true
            Reaper.references.remove(this)
            clear()
        }
    }

    private object Reaper {
        val references = java.util.concurrent.ConcurrentHashMap.newKeySet<RetainedDirectory>()
        private val queue = java.lang.ref.ReferenceQueue<Any>()
        init {
            Thread({
                while (true) {
                    val reference = queue.remove() as RetainedDirectory
                    try {
                        reference.release()
                    } catch (failure: Exception) {
                        references.remove(reference)
                        org.apache.logging.log4j.LogManager.getLogger("lsprivilege.plugin.material").warn(
                            "Cannot release unreachable plugin material {}", reference.directory, failure)
                    }
                }
            }, "plugin-material-release").apply {
                isDaemon = true
                contextClassLoader = AndroidMaterialRetention::class.java.classLoader
                start()
            }
        }
        fun register(owner: Any, directory: File): RetainedDirectory = RetainedDirectory(owner, directory, queue).also(references::add)
    }
}

/** Prepares platform paths from fixed bytes; it neither selects versions nor resolves module dependencies. */
internal object AndroidBundleMaterializer {
    /**
     * Ownership of retainedInputs transfers on entry, including failures. It retains archive and every
     * native source independently of installation updates. workspaceRoot contains derived session files.
     */
    fun materialize(
        location: String,
        archive: File,
        workspaceRoot: File,
        abi: String,
        nativeLibraries: List<AndroidNativeLibrary> = emptyList(),
        retainedInputs: AutoCloseable,
    ): MaterializedAndroidBundle {
        var directory: File? = null
        try {
            Files.createDirectories(workspaceRoot.toPath())
            val output = Files.createTempDirectory(workspaceRoot.toPath(), "bundle-").toFile()
            directory = output
            val classPathRoots = JarFile(archive).use { bundle ->
                val header = bundle.manifest?.mainAttributes?.getValue(Constants.BUNDLE_CLASSPATH) ?: "."
                Parser.parseHeader(header).mapIndexedNotNull { index, clause ->
                    val root = clause.name.removeSurrounding("\"")
                    prepareRoot(bundle, archive, root, output.resolve("classpath-$index.jar"))
                }
            }
            val nativeDirectories = prepareNative(nativeLibraries, abi, output.resolve("native"))
            return MaterializedAndroidBundle(
                AndroidBundleRevision(location, archive, classPathRoots, nativeDirectories, abi,
                    output.resolve("native"), output.resolve("native-links")), output, retainedInputs,
            )
        } catch (failure: Throwable) {
            directory?.let { runCatching { deleteMaterializedDirectory(it) }.onFailure(failure::addSuppressed) }
            runCatching { retainedInputs.close() }.onFailure(failure::addSuppressed)
            throw failure
        }
    }

    private fun prepareRoot(bundle: JarFile, archive: File, root: String, output: File): File? {
        if (root == ".") return archiveRoot(bundle, archive, ".")
        val prefix = root.trimEnd('/') + "/"
        val entries = bundle.entries().asSequence().filter { !it.isDirectory && it.name.startsWith(prefix) }.toList()
        if (bundle.getJarEntry(prefix)?.isDirectory == true || entries.isNotEmpty()) {
            requirePreparedCode(entries.map { it.name.removePrefix(prefix) }, root)
            // Android's DEX loader requires archive roots. Keep order and strip only this directory prefix.
            ZipOutputStream(output.outputStream()).use { target ->
                entries.forEach { entry ->
                    target.putNextEntry(ZipEntry(entry.name.removePrefix(prefix)))
                    bundle.getInputStream(entry).use { it.copyTo(target) }
                    target.closeEntry()
                }
            }
            makeReadOnly(output)
            return output
        }
        val entry = bundle.getJarEntry(root) ?: return null // Standard missing class-path entries are ignored.
        if (entry.isDirectory) return null
        bundle.getInputStream(entry).use { input -> output.outputStream().use(input::copyTo) }
        JarFile(output).use { archiveRoot(it, output, root) }
        makeReadOnly(output)
        return output
    }

    private fun archiveRoot(jar: JarFile, file: File, name: String): File {
        requirePreparedCode(jar.entries().asSequence().filterNot { it.isDirectory }.map { it.name }.toList(), name)
        return file
    }

    private fun requirePreparedCode(entries: List<String>, root: String) {
        val hasDex = entries.any { it == "classes.dex" }
        check(hasDex || entries.none { it.endsWith(".class") }) {
            "Android Bundle-ClassPath root '$root' contains JVM classes without prepared classes.dex"
        }
    }

    private fun prepareNative(libraries: List<AndroidNativeLibrary>, abi: String, root: File): List<File> {
        val selected = libraries.filter { it.abi == abi }
        val destinations = HashSet<String>()
        val directories = LinkedHashSet<File>()
        for (library in selected) {
            val relative = library.relativePath
            require(relative.isNotEmpty() && !File(relative).isAbsolute && relative.split('/').none { it == ".." || it.isEmpty() }) {
                "Native library path must remain inside its materialized directory: $relative"
            }
            val destination = root.resolve(relative).canonicalFile
            require(destination.toPath().startsWith(root.canonicalFile.toPath())) { "Native library escapes materialized directory: $relative" }
            require(destinations.add(destination.path)) { "Multiple selected native artifacts use the same path: $relative" }
            val parent = requireNotNull(destination.parentFile)
            Files.createDirectories(parent.toPath())
            if (library.archiveEntry == null) {
                library.source.inputStream().use { copyNative(it, destination) }
            } else {
                ZipFile(library.source).use { archive ->
                    val entry = requireNotNull(archive.getEntry(library.archiveEntry)) { "Missing selected native entry: ${library.archiveEntry}" }
                    archive.getInputStream(entry).use { copyNative(it, destination) }
                }
            }
            directories += parent
        }
        return directories.toList()
    }

    private fun copyNative(input: InputStream, destination: File) {
        destination.outputStream().use(input::copyTo)
        makeReadOnly(destination)
    }

    private fun makeReadOnly(file: File) {
        check(file.setReadOnly()) { "Cannot make prepared Android content read-only: $file" }
    }
}

internal fun deleteMaterializedDirectory(directory: File) {
    if (!directory.exists()) return
    Files.walk(directory.toPath()).use { paths ->
        paths.sorted(Comparator.reverseOrder()).forEach(Files::delete)
    }
}
