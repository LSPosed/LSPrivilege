package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.PluginContext
import java.nio.file.Path
import java.util.jar.JarFile

/** Loads already copied inputs; management selection and input ownership remain with the caller. */
internal fun prepareAndroidCaller(
    input: StandardPreparationInput,
    copies: List<StandardBundleCopy>,
    archiveRoot: Path,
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
        return PluginRuntimeSet.prepareCaller(input, modules, content, factory, environment, compatibility).also { prepared ->
            prepared.runtime.retainContainerSources(buildMap {
                input.features.filter { it.installation in input.eligibleFeatures }.forEach { feature ->
                    put("archive:${feature.installation.archiveSha256}", archiveRoot.resolve("${feature.installation.archiveSha256}.zip"))
                }
                copies.forEach { put(it.location, it.source) }
            })
        }
    } catch (failure: Throwable) {
        modules?.let { runCatching(it::close).onFailure(failure::addSuppressed) }
        throw failure
    }
}

internal fun MaterializedRunWorkspace.prepareAndroidCaller(
    abi: String,
    environment: PluginRuntimeEnvironment,
    compatibility: HostCompatibility,
): PluginRuntimeSet.Companion.PreparedCaller {
    val input = preparationInput()
    val directory = java.nio.file.Files.createTempDirectory(root.parent, "caller-")
    val retention = AndroidMaterialRetention(directory.toFile())
    try {
        val copies = arrayListOf<StandardBundleCopy>()
        copyCapturedPreparationInputs(input, directory, copies::add)
        return prepareAndroidCaller(input, copies, directory.resolve("archives"), retention, directory.resolve("dex"), abi, environment, compatibility)
    } catch (failure: Throwable) {
        runCatching(retention::close).onFailure(failure::addSuppressed)
        throw failure
    }
}

internal fun prepareAndroidContainerExecution(
    workspace: MaterializedRunWorkspace,
    invocation: FrozenContainerInvocation,
    abi: String,
    environment: PluginRuntimeEnvironment,
    compatibility: HostCompatibility,
): PluginRunRuntime {
    val runtime = if (workspace.descriptor.domain == null) null
        else workspace.prepareAndroidCaller(abi, environment, compatibility).runtime
    runtime?.containerMaterializePayload = workspace::materializePayload
    val payloads = runtime?.containerPayloads ?: linkedMapOf()
    workspace.descriptor.payloads.forEach { payload ->
        payloads[payload.id] = MaterializedContainerPayload(payload.id,
            workspace.sources.getValue(payload.id), payload.size, payload.sha256, workspace)
    }
    runtime?.containerStorage = { contextId, operation, args ->
        val wire = ContainerGraphCodec(runtime)
        wire.decode(requireNotNull(invocation.resourceStorage) { "Resource storage connector is unavailable" }
            .invoke(contextId, operation, wire.encode(args)))
    }
    val codec = ContainerGraphCodec(runtime, payloads)
    val block = try {
        @Suppress("UNCHECKED_CAST")
        (codec.decode(invocation.graph) as? (suspend () -> Any?))
            ?: error("Container payload is not a suspend function")
    } catch (failure: Throwable) {
        runCatching(codec::close).onFailure(failure::addSuppressed)
        runCatching { runtime?.close() }.onFailure(failure::addSuppressed)
        throw failure
    }
    val stop = java.util.concurrent.atomic.AtomicBoolean()
    val active = java.util.concurrent.atomic.AtomicReference<kotlinx.coroutines.Job?>()
    return PluginRunRuntime(workspace, executeBody = {
        active.set(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job])
        try {
            if (stop.get()) throw kotlinx.coroutines.CancellationException("Container was cancelled before execution")
            val result = try {
                block()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                return@PluginRunRuntime ContainerExecutionResult(ContainerExecutionResult.Kind.CANCELLED, null, cancelled.message)
            } catch (body: Throwable) {
                val stack = body.stackTrace.map { ContainerStackFrame(it.className, it.methodName, it.fileName, it.lineNumber) }
                return@PluginRunRuntime ContainerExecutionResult(ContainerExecutionResult.Kind.THREW,
                    runCatching { codec.encode(body) }.getOrNull(), body.stackTraceToString(), stack)
            }
            ContainerExecutionResult(ContainerExecutionResult.Kind.RETURNED, codec.encode(result))
        } finally {
            active.set(null)
        }
    }, stopAdmission = { stop.set(true) }, deliverStop = {
        stop.set(true)
        active.get()?.cancel(kotlinx.coroutines.CancellationException("Container cancellation requested"))
        emptyList()
    }, releaseExecution = {
        try { codec.close() } finally { runtime?.close() }
    }, reportCleanup = { message, failure ->
        environment.loggerProvider("lsprivilege.container").warn(message, failure)
    })
}
