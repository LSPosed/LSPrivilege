package org.lsposed.lsprivilege.plugin.host.osgi

import dalvik.system.DexClassLoader
import org.osgi.framework.BundleActivator
import org.osgi.framework.BundleContext
import org.osgi.framework.Bundle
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
    @Volatile private var nativeSearch: AndroidNativeSearch? = null
    @Synchronized fun installNativeSearch(search: AndroidNativeSearch) {
        check(nativeSearch == null) { "Native selection already fixed for $location" }
        nativeSearch = search
    }
    @Synchronized internal fun selectedNativeSearch(): AndroidNativeSearch = nativeSearch
        ?: AndroidNativeSearch(nativeLibraryDirectories, emptyMap()).also {
            // Direct connector inputs without a native declaration need no environment selection.
            check(JarFile(archive).use { jar -> jar.manifest?.mainAttributes?.getValue("Bundle-NativeCode").isNullOrBlank() }) {
                "Native selection must precede loader creation for $location"
            }
            nativeSearch = it
        }
    init {
        require(location.isNotBlank())
        require(archive.isFile) { "Missing frozen bundle: $archive" }
        require(classPathFiles.all(File::isFile)) { "Missing Android class/resource path for $location" }
        require(nativeLibraryDirectories.all(File::isDirectory)) { "Missing native directory for $location" }
    }
}

/** Connects exact installed locations. It does not download, resolve or select plugin versions. */
internal class AndroidModuleConnector(revisions: Collection<AndroidBundleRevision>, materialLifetime: AndroidMaterialLifetime? = null) : ModuleConnector {
    private val revisions = revisions.associateBy { it.location }.also { require(it.size == revisions.size) }
    private val graph = AndroidClassSpaceGraph(materialLifetime)
    private val loaders = linkedMapOf<String, AndroidWireDexClassLoader>()
    private val suppliedLoaders = IdentityHashMap<BundleWiring, ClassLoader>()
    @Volatile private var captureContext: BundleContext? = null
    @Volatile private var frozen = false
    private lateinit var storage: File
    private var initializationProperties: Map<String, String> = emptyMap()
    internal fun nativePropertyNames(): Set<String> = initializationProperties.keys.toSet()

    override fun initialize(storage: File, configuration: Map<String, String>) {
        this.storage = storage
        initializationProperties = configuration.toMap()
    }

    override fun newBundleActivator(): Optional<BundleActivator> = Optional.of(object : BundleActivator {
        override fun start(context: BundleContext) { captureContext = context }
        override fun stop(context: BundleContext) { captureContext = null }
    })

    @Synchronized private fun ownedLoader(revision: AndroidBundleRevision): AndroidWireDexClassLoader =
        loaders.getOrPut(revision.location) {
            revision.classPathFiles.forEach { file ->
                if (file.canWrite()) check(file.setReadOnly()) { "Cannot prepare read-only Android code: $file" }
            }
            AndroidWireDexClassLoader(revision, revision.selectedNativeSearch(), storage, graph, AndroidModuleConnector::class.java.classLoader!!)
        }

    fun freezeResolvedClassSpaces(bundles: Collection<Bundle>, host: Bundle) {
        val inputs = bundles.associateWith { bundle ->
            checkNotNull(revisions[bundle.location]) { "UnmappedResolvedProvider: no frozen input for ${bundle.location}" }
        }
        // Build every unique loader before requesting any framework loader or traversing edges.
        inputs.values.forEach(::ownedLoader)
        val targets = linkedMapOf<BundleWiring, AndroidClassSpaceTarget>()
        inputs.forEach { (bundle, revision) ->
            val wiring = checkNotNull(bundle.adapt(BundleWiring::class.java)) { "Unresolved input ${bundle.location}" }
            checkNotNull(wiring.classLoader) { "Resolved input has no loader: ${bundle.location}" }
            check(synchronized(this) { suppliedLoaders[wiring] === ownedLoader(revision) }) {
                "UnmappedResolvedProvider: Connect did not supply its owned loader for resolved revision ${bundle.location}"
            }
            targets[wiring] = AndroidClassSpaceTarget(bundle.location, ownedLoader(revision))
        }
        targets[checkNotNull(host.adapt(BundleWiring::class.java))] =
            AndroidClassSpaceTarget("host", AndroidModuleConnector::class.java.classLoader!!)
        graph.capture(targets)
        synchronized(this) {
            frozen = true
            suppliedLoaders.clear()
            captureContext = null
        }
    }

    override fun connect(location: String): Optional<ConnectModule> {
        val revision = revisions[location] ?: return Optional.empty()
        val content = ArchiveContent(revision)
        return Optional.of(ConnectModule { content })
    }

    private inner class ArchiveContent(private val revision: AndroidBundleRevision) : ConnectContent {
        private var archive: JarFile? = null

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
            val loader = ownedLoader(revision)
            if (!frozen) {
                val bundle = captureContext?.getBundle(revision.location)
                val wiring = bundle?.adapt(BundleWiring::class.java)
                synchronized(this@AndroidModuleConnector) {
                    if (!frozen) suppliedLoaders[checkNotNull(wiring) { "Connect input is not resolved: ${revision.location}" }] = loader
                }
            }
            return Optional.of(loader)
        }

        private fun opened(): JarFile = checkNotNull(archive) { "Connect content is closed: ${revision.location}" }
    }
}

private class AndroidWireDexClassLoader(
    revision: AndroidBundleRevision,
    private val nativeSearch: AndroidNativeSearch,
    storage: File,
    private val graph: AndroidClassSpaceGraph,
    platform: ClassLoader,
) : DexClassLoader(
    revision.classPathFiles.joinToString(File.pathSeparator) { it.absolutePath },
    storage.absolutePath,
    nativeSearch.directories.joinToString(File.pathSeparator) { it.absolutePath },
    platform,
) {
    private val classSpace = AndroidBundleClassSpace(graph, revision.location, platform)

    override fun findLibrary(name: String): String? = nativeSearch.declaredPath(System.mapLibraryName(name)) ?: super.findLibrary(name)

    override fun loadClass(name: String, resolve: Boolean): Class<*> = classSpace.loadClass(name) {
        // Android has no getClassLoadingLock API. Lock only this loader's local definition;
        // imports and required-bundle delegation above remain outside this monitor.
        synchronized(this) {
            findLoadedClass(it) ?: findClass(it)
        }
    }.also { if (resolve) resolveClass(it) }

    override fun getResource(name: String): URL? = classSpace.getResource(name) { super.findResource(it) }?.let(graph::retainResource)
    override fun getResources(name: String): Enumeration<URL> = java.util.Collections.enumeration(classSpace.getResources(name) { super.findResources(it) }.toList().map(graph::retainResource))
}
