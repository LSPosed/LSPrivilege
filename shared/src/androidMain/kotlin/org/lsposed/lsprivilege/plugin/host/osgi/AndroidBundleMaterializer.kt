package org.lsposed.lsprivilege.plugin.host.osgi

import org.apache.felix.utils.manifest.Parser
import org.osgi.framework.Constants
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.util.jar.JarFile
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Already selected native content. Standard Bundle-NativeCode/Feature selection belongs upstream. */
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

    @Synchronized fun prepareNative(paths: List<String>): AndroidNativeSearch {
        check(!closed)
        return AndroidBundleMaterializer.prepareDeclaredNative(revision.archive, paths, directory.resolve("native"), revision.nativeLibraryDirectories)
    }

    @Synchronized override fun close() {
        if (closed) return
        deleteMaterializedDirectory(directory)
        retainedInputs.close()
        closed = true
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
        abi: String? = null,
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
                AndroidBundleRevision(location, archive, classPathRoots, nativeDirectories), output, retainedInputs,
            )
        } catch (failure: Throwable) {
            directory?.let { runCatching { deleteMaterializedDirectory(it) }.onFailure(failure::addSuppressed) }
            runCatching { retainedInputs.close() }.onFailure(failure::addSuppressed)
            throw failure
        }
    }

    private fun prepareRoot(bundle: JarFile, archive: File, root: String, output: File): File? {
        if (root == "." || root == "/") return archiveRoot(bundle, archive, root)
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

    /** Missing selected files remain mapped: actual load must fail, never substitute another basename. */
    internal fun prepareDeclaredNative(archive: File, paths: List<String>, root: File, initialDirectories: List<File>): AndroidNativeSearch {
        val targets = linkedMapOf<String, File>()
        val directories = linkedSetOf<File>().apply { addAll(initialDirectories) }
        ZipFile(archive).use { zip ->
            paths.forEach { path ->
                val relative = org.lsposed.lsprivilege.plugin.host.requireArchivePath(path).toString()
                val destination = root.resolve(relative).canonicalFile
                check(destination.toPath().startsWith(root.canonicalFile.toPath())) { "Native path leaves its materialized root" }
                if (targets.putIfAbsent(destination.name, destination) != null) return@forEach
                val entry = zip.getEntry(path)
                if (entry != null && !entry.isDirectory) {
                    Files.createDirectories(destination.parentFile.toPath())
                    zip.getInputStream(entry).use { copyNative(it, destination) }
                    directories += destination.parentFile
                }
            }
        }
        return AndroidNativeSearch(directories.toList(), targets)
    }

    private fun prepareNative(libraries: List<AndroidNativeLibrary>, abi: String?, root: File): List<File> {
        require(libraries.isEmpty() || abi != null) { "Already selected native inputs need their ABI" }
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
