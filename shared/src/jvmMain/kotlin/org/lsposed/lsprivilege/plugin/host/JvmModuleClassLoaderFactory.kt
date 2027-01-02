package org.lsposed.lsprivilege.plugin.host

import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.jar.JarFile

class JvmModuleClassLoaderFactory private constructor(private val retention: Any?) : ModuleClassLoaderFactory {
    constructor() : this(null)
    internal constructor(retention: PluginMaterialRetention) : this(retention as Any)
    internal fun linkNativeDependencies(directory: Path, dependencies: List<ModuleRuntimeClassLoader>) {
        val sources = dependencies.filterIsInstance<JvmDependencyClassLoader>().flatMap { it.nativeLibrarySearchPath }
        val names = linkedMapOf<String, Path>()
        sources.forEach { source -> Files.list(source).use { files ->
            files.filter(Files::isRegularFile).forEach { file ->
                val previous = names.putIfAbsent(file.fileName.toString(), file.toRealPath())
                require(previous == null || previous == file.toRealPath()) { "Ambiguous native dependency: ${file.fileName}" }
            }
        } }
        names.forEach { (name, source) ->
            Files.createDirectories(directory)
            val target = directory.resolve(name)
            if (Files.notExists(target)) Files.createLink(target, source)
        }
    }

    override fun open(
        source: ModuleCodeSource,
        dependencies: List<ModuleRuntimeClassLoader>,
        platformLoader: ClassLoader,
    ): ModuleRuntimeClassLoader {
        source.codeRoots.forEach { require(Files.isRegularFile(it)) { "code root is not a file: $it" } }
        val names = source.codeRoots.flatMapTo(linkedSetOf()) { root ->
            JarFile(root.toFile()).use { jar ->
                jar.entries().asSequence()
                    .filter { !it.isDirectory && it.name.endsWith(".class") }
                    .map { it.name.removeSuffix(".class").replace('/', '.') }
                    .toList()
            }
        }
        return JvmDependencyClassLoader(
            source.codeRoots.map { it.toUri().toURL() }.toTypedArray(),
            dependencies,
            platformLoader,
            names,
            source.nativeLibrarySearchPath,
            retention,
        )
    }
}

private class JvmDependencyClassLoader(
    urls: Array<URL>,
    private val dependencies: List<ModuleRuntimeClassLoader>,
    private val platformLoader: ClassLoader,
    classNames: Set<String>,
    val nativeLibrarySearchPath: List<Path>,
    @Suppress("unused") private val retention: Any?,
) : URLClassLoader(urls, ClassLoader.getPlatformClassLoader()), ModuleRuntimeClassLoader, CapturedRuntimeClassLoader,
    org.lsposed.lsprivilege.plugin.api.internal.PluginEnvironmentRuntime {
    override var containerOrigin: PluginRuntimeSet? = null
    override val pluginContext get() =
        (containerOrigin ?: error("PluginEnvNotReady: captured runtime is not bound")).contextFor(this)
    override val pluginModule: ScopedPluginModule get() =
        (containerOrigin ?: error("PluginEnvNotReady: captured runtime is not bound")).moduleFor(this)
    override val classLoader: ClassLoader get() = this
    override val ownedClassNames: Set<String> = Collections.unmodifiableSet(classNames.toSet())
    override val visibleClassNames: Set<String> = Collections.unmodifiableSet(
        dependencies.flatMapTo(linkedSetOf()) { it.visibleClassNames }.apply { addAll(ownedClassNames) },
    )

    @Synchronized
    override fun loadClass(name: String, resolve: Boolean): Class<*> {
        findLoadedClass(name)?.let { return it }
        val loaded = if (isPlatformClass(name) || name.startsWith(JNA_PREFIX)) {
            platformLoader.loadClass(name)
        } else {
            dependencies.firstNotNullOfOrNull { dependency ->
                try {
                    dependency.classLoader.loadClass(name)
                } catch (_: ClassNotFoundException) {
                    null
                }
            } ?: findClass(name)
        }
        if (resolve && loaded.classLoader === this) resolveClass(loaded)
        return loaded
    }

    // Closing a preparation must not invalidate objects already returned to a caller.
    override fun close() { if (retention == null) super.close() }

    override fun findResource(name: String): URL? =
        nativeLibrarySearchPath.firstNotNullOfOrNull { root ->
            root.resolve(name).normalize().takeIf { it.startsWith(root) && Files.isRegularFile(it) }?.toUri()?.toURL()
        } ?: dependencies.firstNotNullOfOrNull { it.classLoader.getResource(name) } ?: super.findResource(name)

    override fun findLibrary(libname: String): String? {
        val mappedName = System.mapLibraryName(libname)
        return nativeLibrarySearchPath.firstNotNullOfOrNull { directory ->
            directory.resolve(mappedName).takeIf { Files.isRegularFile(it) }?.toString()
        }
    }

    private companion object {
        const val JNA_PREFIX = "com.sun.jna."
    }
}
