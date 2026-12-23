package org.lsposed.lsprivilege.plugin.host.osgi

import dalvik.system.DexClassLoader
import org.osgi.framework.BundleActivator
import org.osgi.framework.BundleContext
import org.osgi.framework.BundleException
import org.osgi.framework.connect.ConnectContent
import org.osgi.framework.connect.ConnectModule
import org.osgi.framework.connect.ModuleConnector
import org.osgi.framework.wiring.BundleWiring
import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.net.URL
import java.util.Enumeration
import java.util.IdentityHashMap
import java.util.Optional
import java.util.jar.JarFile

/**
 * The installation materializer supplies the complete Android Bundle-ClassPath in manifest order.
 * Resource-only roots remain in this ordered path even though they contain no DEX.
 * Files and native directories remain retained by the execution owner, including after framework close.
 */
internal class AndroidBundleRevision(
    val location: String,
    archive: File,
    classPathFiles: List<File>,
    nativeLibraryDirectories: List<File> = emptyList(),
) {
    val archive: File = archive.canonicalFile
    val classPathFiles: List<File> = classPathFiles.map { it.canonicalFile }
    val nativeLibraryDirectories: List<File> = nativeLibraryDirectories.map { it.canonicalFile }
    init {
        require(location.isNotBlank())
        require(archive.isFile) { "Missing frozen bundle: $archive" }
        require(classPathFiles.all(File::isFile)) { "Missing Android class/resource path for $location" }
        require(nativeLibraryDirectories.all(File::isDirectory)) { "Missing native directory for $location" }
    }
}

/** Connects exact installed locations. It does not download, resolve or select plugin versions. */
internal class AndroidModuleConnector(revisions: Collection<AndroidBundleRevision>) : ModuleConnector {
    private val revisions = revisions.associateBy { it.location }.also { require(it.size == revisions.size) }
    @Volatile private var context: BundleContext? = null
    private lateinit var storage: File

    override fun initialize(storage: File, configuration: Map<String, String>) {
        this.storage = storage
    }

    override fun newBundleActivator(): Optional<BundleActivator> = Optional.of(object : BundleActivator {
        override fun start(context: BundleContext) { this@AndroidModuleConnector.context = context }
        override fun stop(context: BundleContext) { this@AndroidModuleConnector.context = null }
    })

    override fun connect(location: String): Optional<ConnectModule> {
        val revision = revisions[location] ?: return Optional.empty()
        val content = ArchiveContent(revision)
        return Optional.of(ConnectModule { content })
    }

    private inner class ArchiveContent(private val revision: AndroidBundleRevision) : ConnectContent {
        private var archive: JarFile? = null
        private val loaders = IdentityHashMap<BundleWiring, ClassLoader>()

        @Synchronized override fun open() {
            if (archive == null) archive = JarFile(revision.archive)
        }

        @Synchronized override fun close() {
            archive?.close()
            archive = null
        }

        @Synchronized override fun getHeaders(): Optional<Map<String, String>> {
            opened()
            return Optional.empty() // Let Felix parse the standard manifest.
        }

        @Synchronized override fun getEntries(): Iterable<String> = opened().entries().toList().map { it.name }

        @Synchronized override fun getEntry(path: String): Optional<ConnectContent.ConnectEntry> {
            val source = opened()
            val entry = source.getJarEntry(path) ?: if (path.endsWith("/") &&
                source.entries().asSequence().any { it.name.startsWith(path) }
            ) java.util.jar.JarEntry(path) else return Optional.empty()
            return Optional.of(object : ConnectContent.ConnectEntry {
                override fun getName(): String = entry.name
                override fun getContentLength(): Long = entry.size
                override fun getLastModified(): Long = entry.time
                override fun getInputStream(): InputStream {
                    // A resource stream owns its descriptor. Framework close cannot invalidate an active read.
                    if (entry.isDirectory) return java.io.ByteArrayInputStream(byteArrayOf())
                    val source = JarFile(revision.archive)
                    return try {
                        val content = requireNotNull(source.getJarEntry(entry.name))
                        object : FilterInputStream(source.getInputStream(content)) {
                            override fun close() = source.use { super.close() }
                        }
                    } catch (failure: Throwable) {
                        source.close()
                        throw failure
                    }
                }
            })
        }

        @Synchronized override fun getClassLoader(): Optional<ClassLoader> {
            opened()
            val bundle = checkNotNull(context).getBundle(revision.location)
                ?: throw BundleException("Connect bundle is not installed: ${revision.location}")
            val wiring = checkNotNull(bundle.adapt(BundleWiring::class.java)) { "Connect bundle is not resolved" }
            loaders[wiring]?.let { return Optional.of(it) }
            revision.classPathFiles.forEach { file ->
                if (file.canWrite()) check(file.setReadOnly()) { "Cannot prepare read-only Android code: $file" }
            }
            val platform = AndroidModuleConnector::class.java.classLoader!!
            val loader = AndroidWireDexClassLoader(revision, storage, wiring, platform)
            loaders[wiring] = loader
            return Optional.of(loader)
        }

        private fun opened(): JarFile = checkNotNull(archive) { "Connect content is closed: ${revision.location}" }
    }
}

private class AndroidWireDexClassLoader(
    revision: AndroidBundleRevision,
    storage: File,
    wiring: BundleWiring,
    platform: ClassLoader,
) : DexClassLoader(
    revision.classPathFiles.joinToString(File.pathSeparator) { it.absolutePath },
    storage.absolutePath,
    revision.nativeLibraryDirectories.joinToString(File.pathSeparator) { it.absolutePath },
    platform,
) {
    private val classSpace = AndroidBundleClassSpace(wiring, platform)

    override fun loadClass(name: String, resolve: Boolean): Class<*> = classSpace.loadClass(name) {
        // Android has no getClassLoadingLock API. Lock only this loader's local definition;
        // imports and required-bundle delegation above remain outside this monitor.
        synchronized(this) {
            findLoadedClass(it) ?: findClass(it)
        }
    }.also { if (resolve) resolveClass(it) }

    override fun getResource(name: String): URL? = classSpace.getResource(name) { super.findResource(it) }
    override fun getResources(name: String): Enumeration<URL> = classSpace.getResources(name) { super.findResources(it) }
}
