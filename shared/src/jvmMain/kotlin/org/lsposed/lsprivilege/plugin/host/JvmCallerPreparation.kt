package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity
import org.lsposed.lsprivilege.plugin.host.distribution.PluginDescriptionCodec
import org.lsposed.lsprivilege.plugin.host.distribution.sha256
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import java.util.zip.ZipInputStream

/** Executes the same captured module graph with JVM artifacts; no live version selection occurs here. */
internal fun openJvmCapturedModules(
    copies: List<StandardBundleCopy>,
    factory: JvmModuleClassLoaderFactory,
): PluginModuleRuntime {
    val platform = requireNotNull(PluginContext::class.java.classLoader)
    val hostApi = java.util.Properties().apply {
        requireNotNull(platform.getResourceAsStream("META-INF/lsprivilege/host-api.properties")).use(::load)
    }.getProperty("contract") ?: error("Host SDK API contract is missing")
    copies.forEach { copy ->
        val description = requireNotNull(copy.description)
        PluginDescriptionCodec.requireHostApi(description, hostApi)
        require(description.target.platform == "jvm" && description.target.minimumJava <= Runtime.version().feature()) {
            "IncompatiblePlatformPayload: ${copy.location} requires ${description.target}"
        }
    }
    return PluginModuleRuntime.openCaptured(copies, { bytes ->
        ZipInputStream(bytes.inputStream()).use { zip ->
            buildSet {
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory && entry.name.endsWith(".class")) add(entry.name.removeSuffix(".class").replace('/', '.'))
                }
            }
        }
    }) { copy, dependencies ->
        val root = copy.childRoot.resolve("materialized")
        Files.createDirectories(root)
        val code = arrayListOf<Path>()
        val native = root.resolve("native")
        JarFile(copy.source.toFile()).use { jar ->
            (copy.module?.codeRoots?.map { it.path } ?: listOf(".")).forEachIndexed { index, path ->
                when {
                    path == "." -> code += listOf(copy.source)
                    path.endsWith(".jar") -> {
                        val target = root.resolve("code-$index.jar")
                        Files.write(target, jar.getInputStream(requireNotNull(jar.getJarEntry(path))).use { it.readBytes() })
                        code += listOf(target)
                    }
                    else -> {
                        val prefix = path.trimEnd('/') + "/"
                        val target = root.resolve("code-$index.jar")
                        java.util.jar.JarOutputStream(Files.newOutputStream(target)).use { output ->
                            jar.entries().asSequence().filter { !it.isDirectory && it.name.startsWith(prefix) }.forEach { entry ->
                                output.putNextEntry(java.util.jar.JarEntry(entry.name.removePrefix(prefix)))
                                jar.getInputStream(entry).use { it.copyTo(output) }
                                output.closeEntry()
                            }
                        }
                        code += listOf(target)
                    }
                }
            }
            val prefix = "native/${com.sun.jna.Platform.RESOURCE_PREFIX}/"
            copy.description?.nativeLibraries?.forEach { value ->
                val item = value.jsonObject
                val path = item.getValue("path").jsonPrimitive.content
                if (path in copy.module?.nativePaths.orEmpty() && path.startsWith(prefix)) {
                    Files.createDirectories(native)
                    val target = native.resolve(path.removePrefix(prefix))
                    require(target.parent == native) { "Nested native library: $path" }
                    val bytes = jar.getInputStream(requireNotNull(jar.getJarEntry(path))).use { it.readBytes() }
                    Files.write(target, bytes)
                    require(sha256(bytes) == item.getValue("sha256").jsonPrimitive.content) { "Native content differs: $path" }
                }
            }
        }
        // System linkers resolve dependent libraries relative to the owning native image.
        factory.linkNativeDependencies(native, dependencies)
        val release = copy.description?.release
        val identity = PluginIdentity(PluginReleaseIdentity(release?.group ?: "shared", release?.artifact ?: "api",
            release?.version ?: "1", release?.variant ?: "jvm"), copy.sha256)
        factory.open(ModuleCodeSource(RuntimeModuleId(identity, copy.moduleId), code,
            listOf(native).filter(Files::isDirectory)), dependencies, platform)
    }
}

internal fun prepareJvmCaller(
    input: StandardPreparationInput,
    copies: List<StandardBundleCopy>,
    retention: PluginMaterialRetention,
    environment: PluginRuntimeEnvironment,
    compatibility: HostCompatibility,
): PluginRuntimeSet.Companion.PreparedCaller {
    val factory = JvmModuleClassLoaderFactory(retention)
    val modules = openJvmCapturedModules(copies, factory)
    try {
        return PluginRuntimeSet.prepareCaller(input, modules, materializeReleaseContents(copies, retention),
            factory, environment, compatibility)
    } catch (failure: Throwable) {
        runCatching(modules::close).onFailure(failure::addSuppressed)
        throw failure
    }
}

internal fun PluginManager.prepareJvmCaller(
    hostDomainId: String,
    environment: PluginRuntimeEnvironment,
    compatibility: HostCompatibility,
): PluginRuntimeSet.Companion.PreparedCaller = PluginRuntimeSet.Companion.PreparedCaller(buildRuntime(hostDomainId) { input ->
    val parent = requireNotNull(environment.contextRoot).resolveSibling("prepared")
    Files.createDirectories(parent)
    val directory = Files.createTempDirectory(parent, "caller-")
    val retention = PluginMaterialRetention(directory.toFile())
    try {
        val copies = arrayListOf<StandardBundleCopy>()
        copyStandardPreparation(input, directory, copies::add)
        prepareJvmCaller(input, copies, retention, environment, compatibility).runtime
    } catch (failure: Throwable) {
        runCatching(retention::close).onFailure(failure::addSuppressed)
        throw failure
    }
})
