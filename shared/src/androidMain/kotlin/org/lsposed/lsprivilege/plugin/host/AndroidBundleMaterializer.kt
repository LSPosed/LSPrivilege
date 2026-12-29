package org.lsposed.lsprivilege.plugin.host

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
    val nativePaths: Set<String> = emptySet(),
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
        codeRoots: List<String> = listOf("."),
        nativePaths: Set<String> = emptySet(),
        nativeLibraries: List<AndroidNativeLibrary> = emptyList(),
        retainedInputs: AutoCloseable,
    ): MaterializedAndroidBundle {
        var directory: File? = null
        try {
            Files.createDirectories(workspaceRoot.toPath())
            val output = Files.createTempDirectory(workspaceRoot.toPath(), "bundle-").toFile()
            directory = output
            require(codeRoots.distinct().size == codeRoots.size && codeRoots.all { it.isNotBlank() }) {
                "Captured module has invalid or repeated code roots: $location"
            }
            val classPathRoots = JarFile(archive).use { bundle ->
                codeRoots.mapIndexedNotNull { index, root ->
                    prepareRoot(bundle, archive, root, output.resolve("classpath-$index.jar"))
                }
            }
            val nativeDirectories = prepareNative(nativeLibraries, abi, output.resolve("native"))
            return MaterializedAndroidBundle(
                AndroidBundleRevision(location, archive, classPathRoots, nativeDirectories, abi,
                    output.resolve("native"), output.resolve("native-links"), nativePaths), output, retainedInputs,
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
                library.source.inputStream().use { copyNative(it, destination, abi) }
            } else {
                ZipFile(library.source).use { archive ->
                    val entry = requireNotNull(archive.getEntry(library.archiveEntry)) { "Missing selected native entry: ${library.archiveEntry}" }
                    archive.getInputStream(entry).use { copyNative(it, destination, abi) }
                }
            }
            directories += parent
        }
        return directories.toList()
    }

    private fun copyNative(input: InputStream, destination: File, abi: String) {
        // Directory names are selection hints; the loaded bytes must match the process architecture.
        val header = ByteArray(20)
        java.io.DataInputStream(input).readFully(header)
        val expected = when (abi) {
            "armeabi-v7a" -> 1 to 40
            "arm64-v8a" -> 2 to 183
            "x86" -> 1 to 3
            "x86_64" -> 2 to 62
            else -> error("Unsupported Android native ABI: $abi")
        }
        val machine = (header[18].toInt() and 255) or ((header[19].toInt() and 255) shl 8)
        require(header.take(4) == listOf<Byte>(127, 69, 76, 70) &&
            header[4].toInt() == expected.first && header[5].toInt() == 1 &&
            header[6].toInt() == 1 && header[16].toInt() == 3 && header[17].toInt() == 0 &&
            machine == expected.second) {
            "IncompatibleNativePayload: ${destination.name} does not contain an Android $abi shared library"
        }
        destination.outputStream().use { output -> output.write(header); input.copyTo(output) }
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
