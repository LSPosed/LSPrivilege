package org.lsposed.lsprivilege.plugin.host

import java.net.URL
import java.net.URLClassLoader
import java.nio.file.Files
import java.nio.file.Path
import java.util.Collections
import java.util.jar.JarFile

class JvmModuleClassLoaderFactory : ModuleClassLoaderFactory {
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
        )
    }
}

private class JvmDependencyClassLoader(
    urls: Array<URL>,
    private val dependencies: List<ModuleRuntimeClassLoader>,
    private val platformLoader: ClassLoader,
    classNames: Set<String>,
    private val nativeLibrarySearchPath: List<Path>,
) : URLClassLoader(urls, ClassLoader.getPlatformClassLoader()), ModuleRuntimeClassLoader, CapturedRuntimeClassLoader {
    override var containerOrigin: PluginRuntimeSet? = null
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

    override fun findResource(name: String): URL? =
        dependencies.firstNotNullOfOrNull { it.classLoader.getResource(name) } ?: super.findResource(name)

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
