package org.lsposed.lsprivilege.plugin.host

import dalvik.system.DexClassLoader
import dalvik.system.DexFile
import java.io.File
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections

class AndroidModuleClassLoaderFactory(
    private val optimizedDirectory: Path,
    private val containerWorker: Boolean = false,
) : ModuleClassLoaderFactory {
    internal fun apiClassNames(bytes: ByteArray): Set<String> {
        Files.createDirectories(optimizedDirectory)
        val archive = Files.createTempFile(optimizedDirectory, "api-check-", ".jar")
        return try {
            Files.write(archive, bytes)
            check(archive.toFile().setReadOnly()) { "Cannot make shared API inspection JAR read-only: $archive" }
            androidDexClassNames(archive)
        } finally {
            Files.deleteIfExists(archive)
        }
    }

    override fun open(
        source: ModuleCodeSource,
        dependencies: List<ModuleRuntimeClassLoader>,
        platformLoader: ClassLoader,
    ): ModuleRuntimeClassLoader {
        return open(source.codeRoots, source.nativeLibrarySearchPath, dependencies, platformLoader, source.id.toString())
    }

    internal fun open(
        revision: AndroidBundleRevision,
        dependencies: List<ModuleRuntimeClassLoader>,
        platformLoader: ClassLoader,
        retention: PluginMaterialRetention,
    ): ModuleRuntimeClassLoader {
        val native = revision.nativeLinkDirectory?.let {
            AndroidNativeLibraryScope(revision, dependencies.filterIsInstance<AndroidDependencyClassLoader>().mapNotNull { it.nativeScope })
        }
        return open(revision.classPathFiles.map { it.toPath() }, revision.nativeLibraryDirectories.map { it.toPath() },
            dependencies, platformLoader, revision.location, retention, native)
    }

    private fun open(
        roots: List<Path>, nativeDirectories: List<Path>, dependencies: List<ModuleRuntimeClassLoader>,
        platformLoader: ClassLoader, location: String, retention: PluginMaterialRetention? = null,
        nativeScope: AndroidNativeLibraryScope? = null,
    ): ModuleRuntimeClassLoader {
        Files.createDirectories(optimizedDirectory)
        roots.forEach { require(Files.isRegularFile(it)) { "Code root is not a file: $it" } }
        val names = linkedSetOf<String>()
        roots.forEach { root ->
            androidDexClassNames(root).forEach { name ->
                require(names.add(name)) { "Duplicate class $name in module $location" }
            }
        }
        return AndroidDependencyClassLoader(roots.joinToString(File.pathSeparator), optimizedDirectory.toString(),
            nativeScope?.searchPath ?: nativeDirectories.joinToString(File.pathSeparator),
            dependencies, platformLoader, names, retention, nativeDirectories, nativeScope, containerWorker)
    }

}

internal fun androidNativeLibrarySearchPath(source: ModuleCodeSource): String =
    source.nativeLibrarySearchPath.joinToString(File.pathSeparator)

@Suppress("DEPRECATION")
internal fun androidDexClassNames(root: Path): Set<String> {
    val dex = DexFile(root.toFile())
    return try {
        val names = linkedSetOf<String>()
        val entries = dex.entries()
        while (entries.hasMoreElements()) names += entries.nextElement()
        names
    } finally {
        dex.close()
    }
}

private class AndroidDependencyClassLoader(
    dexPath: String,
    optimizedDirectory: String,
    nativeLibraryPath: String,
    private val dependencies: List<ModuleRuntimeClassLoader>,
    private val platformLoader: ClassLoader,
    classNames: Set<String>,
    @field:androidx.annotation.Keep
    @Suppress("unused") private val retention: PluginMaterialRetention?,
    nativeDirectories: List<Path>,
    val nativeScope: AndroidNativeLibraryScope?,
    override val isWorker: Boolean,
) : DexClassLoader(dexPath, optimizedDirectory, nativeLibraryPath, ClassLoader.getSystemClassLoader().parent),
    ModuleRuntimeClassLoader, CapturedRuntimeClassLoader,
    org.lsposed.lsprivilege.plugin.api.internal.TransferRuntime.Environment,
    org.lsposed.lsprivilege.plugin.api.internal.PluginEnvironmentRuntime {
    override var containerOrigin: PluginRuntimeSet? = null
    override val pluginContext get() =
        (containerOrigin ?: error("PluginEnvNotReady: captured runtime is not bound")).contextFor(this)
    override val pluginModule: ScopedPluginModule get() =
        (containerOrigin ?: error("PluginEnvNotReady: captured runtime is not bound")).moduleFor(this)
    override suspend fun invoke(receiver: Any, owner: Class<*>, name: String, descriptor: String,
        arguments: Array<Any?>): Any? =
        (containerOrigin ?: throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure("ContainerCallbackNotReady"))
            .invokeContainerCallback(receiver, owner, name, descriptor, arguments)
    private val nativeResources = buildMap<String, URL> {
        nativeDirectories.forEach { directory ->
            Files.list(directory).use { files -> files.filter(Files::isRegularFile).forEach { file ->
                val name = file.fileName.toString()
                require(put(name, file.toUri().toURL()) == null) { "Ambiguous fixed native resource: $name" }
            } }
        }
    }
    override val classLoader: ClassLoader get() = this
    override fun findLibrary(name: String): String? = nativeScope?.findLibrary(name) ?: super.findLibrary(name)
    override val ownedClassNames: Set<String> = Collections.unmodifiableSet(classNames.toSet())
    private val classSources: Map<String, ClassLoader> = buildMap {
        dependencies.forEach { dependency ->
            dependency.visibleClassNames.forEach { name ->
                val owner = requireNotNull(dependency.classSource(name)) {
                    "Dependency exposes $name without a fixed source"
                }
                val previous = put(name, owner)
                require(previous == null || previous === owner) { "Ambiguous class source: $name" }
            }
        }
        ownedClassNames.forEach { name ->
            require(name !in this) { "Module duplicates dependency-owned class: $name" }
            put(name, this@AndroidDependencyClassLoader)
        }
    }
    override val visibleClassNames: Set<String> = Collections.unmodifiableSet(classSources.keys)
    override fun classSource(name: String): ClassLoader? = classSources[name]

    @Synchronized
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        findLoadedClass(name)?.let { return it }
        val loaded = if (isPlatformClass(name) || name.startsWith("dalvik.") || (name.startsWith(JNA_PREFIX) && name !in classSources)) {
            platformLoader.loadClass(name)
        } else {
            val owner = classSources[name] ?: throw ClassNotFoundException("No fixed class source: $name")
            if (owner === this) findClass(name) else owner.loadClass(name)
        }
        if (resolve && loaded.classLoader === this) resolveClass(loaded)
        return loaded
    }

    override fun getResource(name: String): URL? = findResource(name)

    override fun findResource(name: String): URL? {
        nativeResources[name]?.let { return it }
        super.findResource(name)?.let { return it }
        val sources = dependencies.mapNotNull { it.classLoader.getResource(name) }.distinctBy(URL::toExternalForm)
        require(sources.size <= 1) { "Ambiguous fixed resource source: $name" }
        return sources.singleOrNull()
    }

    override fun getResources(name: String): java.util.Enumeration<URL> {
        val sources = listOfNotNull(nativeResources[name]) + super.findResources(name).toList() + dependencies.flatMap { it.classLoader.getResources(name).toList() }
        return Collections.enumeration(sources.distinctBy(URL::toExternalForm))
    }

    override fun close() = Unit

    private companion object {
        const val JNA_PREFIX = "com.sun.jna."
    }
}
