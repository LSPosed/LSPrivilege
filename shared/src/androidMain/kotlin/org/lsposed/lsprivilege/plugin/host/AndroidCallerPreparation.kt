package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.PluginContext
import java.nio.file.Path
import java.util.jar.JarFile

/** Loads already copied inputs; management selection and input ownership remain with the caller. */
internal fun prepareAndroidCaller(
    input: StandardPreparationInput,
    copies: List<StandardBundleCopy>,
    retention: AndroidMaterialRetention,
    dexCacheRoot: Path,
    abi: String,
    environment: PluginRuntimeEnvironment,
    compatibility: HostCompatibility,
): PluginRuntimeSet.Companion.PreparedCaller {
    val factory = AndroidModuleClassLoaderFactory(dexCacheRoot)
    val platform = requireNotNull(PluginContext::class.java.classLoader)
    var modules: PluginModuleRuntime? = null
    try {
        modules = PluginModuleRuntime.openCaptured(copies) { copy, dependencies ->
            val native = JarFile(copy.source.toFile()).use { archive ->
                archive.entries().asSequence().filter {
                    !it.isDirectory && it.name.startsWith("jni/$abi/") && it.name.endsWith(".so")
                }.map { entry ->
                    AndroidNativeLibrary(abi, copy.source.toFile(), entry.name.removePrefix("jni/$abi/"), entry.name)
                }.toList()
            }
            val material = AndroidBundleMaterializer.materialize(
                copy.location, copy.source.toFile(), copy.childRoot.resolve("materialized").toFile(), abi, native,
                retainedInputs = AutoCloseable { /* The enclosing captured directory owns every copied input. */ },
            )
            factory.open(material.revision, dependencies, platform, retention)
        }
        val content = copies.associate { it.location to it.materializeContent(retention) }
        return PluginRuntimeSet.prepareCaller(input, modules, content, factory, environment, compatibility)
    } catch (failure: Throwable) {
        modules?.let { runCatching(it::close).onFailure(failure::addSuppressed) }
        throw failure
    }
}
