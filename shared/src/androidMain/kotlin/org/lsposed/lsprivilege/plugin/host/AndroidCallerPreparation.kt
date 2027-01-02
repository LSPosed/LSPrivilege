package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.PluginContext
import java.nio.file.Path
import java.util.jar.JarFile
import org.lsposed.lsprivilege.plugin.host.distribution.PluginDescriptionCodec

/** Loads already copied inputs; management selection and input ownership remain with the caller. */
internal fun prepareAndroidCaller(
    input: StandardPreparationInput,
    copies: List<StandardBundleCopy>,
    archiveRoot: Path,
    retention: PluginMaterialRetention,
    dexCacheRoot: Path,
    abi: String,
    environment: PluginRuntimeEnvironment,
    compatibility: HostCompatibility,
    containerWorker: Boolean = false,
): PluginRuntimeSet.Companion.PreparedCaller {
    val factory = AndroidModuleClassLoaderFactory(dexCacheRoot, containerWorker)
    var modules: PluginModuleRuntime? = null
    try {
        modules = openAndroidPreparationModules(copies, retention, abi, factory)
        val content = materializeReleaseContents(copies, retention)
        return PluginRuntimeSet.prepareCaller(input, modules, content, factory, environment, compatibility).also { prepared ->
            prepared.runtime.retainContainerSources(buildMap {
                capturedMaterialFeatures(input).forEach { feature ->
                    put("archive:${feature.archiveSha256}", archiveRoot.resolve("${feature.archiveSha256}.zip"))
                }
                copies.forEach { put(it.location, it.source) }
            })
        }
    } catch (failure: Throwable) {
        modules?.let { runCatching(it::close).onFailure(failure::addSuppressed) }
        throw failure
    }
}

private fun openAndroidPreparationModules(
    copies: List<StandardBundleCopy>,
    retention: PluginMaterialRetention,
    abi: String,
    factory: AndroidModuleClassLoaderFactory,
): PluginModuleRuntime {
    val platform = requireNotNull(PluginContext::class.java.classLoader)
    val hostApi = java.util.Properties().apply {
        requireNotNull(platform.getResourceAsStream("META-INF/lsprivilege/host-api.properties")) {
            "Host SDK API identity is missing"
        }.use(::load)
    }.getProperty("contract") ?: error("Host SDK API contract is missing")
    // Reject incompatible inputs before creating any loader, including dependency-only/data nodes.
    copies.forEach { copy ->
        val description = requireNotNull(copy.description) { "Captured plugin.conf is missing: ${copy.location}" }
        PluginDescriptionCodec.requireHostApi(description, hostApi)
        require(description.target.platform == "android") {
            "IncompatiblePlatformPayload: ${copy.location} is not Android"
        }
        val minimum = description.target.minimumApi
        require(minimum > 0 && minimum <= android.os.Build.VERSION.SDK_INT) {
            "IncompatiblePlatformPayload: ${copy.location} requires Android API $minimum"
        }
    }
    return PluginModuleRuntime.openCaptured(copies, factory::apiClassNames) { copy, dependencies ->
        val declaredNativePaths = copy.module?.nativePaths.orEmpty()
        val native = JarFile(copy.source.toFile()).use { archive ->
            archive.entries().asSequence().filter {
                !it.isDirectory && it.name in declaredNativePaths && it.name.startsWith("jni/$abi/") && it.name.endsWith(".so")
            }.map { entry ->
                AndroidNativeLibrary(abi, copy.source.toFile(), entry.name.removePrefix("jni/$abi/"), entry.name)
            }.toList()
        }
        val material = AndroidBundleMaterializer.materialize(
            copy.location, copy.source.toFile(), copy.childRoot.resolve("materialized").toFile(), abi,
            codeRoots = copy.module?.codeRoots?.map { it.path } ?: listOf("."), nativePaths = declaredNativePaths,
            nativeLibraries = native,
            retainedInputs = AutoCloseable { /* The enclosing captured directory owns every copied input. */ },
        )
        factory.open(material.revision, dependencies, platform, retention)
    }

}

/** Performs the runtime's actual Class/metadata checks without opening Context or data services. */
internal fun inspectAndroidInstallation(
    input: StandardPreparationInput,
    directory: Path,
    dexCacheRoot: Path,
    abi: String,
    inspect: (StandardBindingPlan) -> Unit,
) {
    val retention = PluginMaterialRetention(directory.toFile())
    try {
        val copies = arrayListOf<StandardBundleCopy>()
        copyCapturedPreparationInputs(input, directory, copies::add)
        val factory = AndroidModuleClassLoaderFactory(dexCacheRoot)
        openAndroidPreparationModules(copies, retention, abi, factory).use { modules ->
            inspect(PluginRuntimeSet.prepareBindingPlan(input, modules))
        }
    } finally {
        retention.close()
    }
}

internal fun validateAndroidInstallationMaterials(
    input: StandardPreparationInput,
    directory: Path,
    dexCacheRoot: Path,
    abi: String,
) {
    val retention = PluginMaterialRetention(directory.toFile())
    try {
        val copies = arrayListOf<StandardBundleCopy>()
        copyCapturedPreparationInputs(input, directory, copies::add)
        openAndroidPreparationModules(copies, retention, abi, AndroidModuleClassLoaderFactory(dexCacheRoot)).use { modules ->
            PluginRuntimeSet.prepareProviderMetadata(input, modules)
            materializeReleaseContents(copies, retention)
        }
    } finally {
        retention.close()
    }
}

internal fun MaterializedRunWorkspace.prepareAndroidCaller(
    graph: PhysicalGraphDescriptor,
    abi: String,
    environment: PluginRuntimeEnvironment,
    compatibility: HostCompatibility,
): PluginRuntimeSet.Companion.PreparedCaller {
    val input = graph.preparationInput(sources)
    // Physical worker materials share the run workspace's lifetime, including process-death cleanup.
    val directory = java.nio.file.Files.createTempDirectory(root, "caller-")
    val retention = PluginMaterialRetention(directory.toFile())
    try {
        val copies = arrayListOf<StandardBundleCopy>()
        copyCapturedPreparationInputs(input, directory, copies::add)
        return prepareAndroidCaller(input, copies, directory.resolve("archives"), retention, directory.resolve("dex"), abi,
            environment.copy(settingsStorageRoot = java.nio.file.Paths.get(requireNotNull(graph.settingsStorageRoot) {
                "Captured Settings/Storage root is missing"
            }), temporaryRoot = graph.temporaryRoot?.let(java.nio.file.Paths::get)), compatibility, containerWorker = true)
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
    val origins = linkedMapOf<Int, PluginRuntimeSet>()
    val payloads = linkedMapOf<String, ContainerFrozenPayload>()
    val codec = ContainerGraphCodec(deliveredPayloads = payloads, origins = origins,
        executionDirectory = workspace.root.resolve("attack-scripts"))
    val receiverReferences = java.util.IdentityHashMap<Any, Int>()
    fun closeExecution() {
        val failures = arrayListOf<Throwable>()
        origins.values.forEach(PluginRuntimeSet::endContainerCallbacks)
        runCatching(codec::close).onFailure(failures::add)
        origins.values.toList().asReversed().forEach { runCatching(it::close).onFailure(failures::add) }
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("Container captured graphs failed to close", failures)
    }
    val storage = invocation.resourceStorage
    val block = try {
        workspace.descriptor.graphs.forEach { graph ->
            val runtime = workspace.prepareAndroidCaller(graph, abi, environment, compatibility).runtime
            origins[graph.id] = runtime
            runtime.containerMaterializePayload = workspace::materializePayload
            runtime.containerStorage = { contextId, operation, args ->
                ContainerGraphCodec(origins = LinkedHashMap(origins)).use { wire ->
                    wire.decode(requireNotNull(storage) { "Resource storage connector is unavailable" }
                        .invoke(graph.id, contextId, operation, wire.encode(args)))
                }
            }
        }
        codec.capturedOrigins()
        workspace.descriptor.payloads.forEach { payload ->
            payloads[payload.id] = MaterializedContainerPayload(payload.id,
                workspace.sources.getValue(payload.id), payload.size, payload.sha256, workspace)
        }
        origins.values.forEach { it.containerPayloads.putAll(payloads) }
        @Suppress("UNCHECKED_CAST")
        val decoded = (codec.decode(invocation.graph, receiverReferences) as? (suspend () -> Any?))
            ?: error("Container payload is not a suspend function")
        val transfer = invocation.transfer
        origins.values.forEach { runtime ->
            runtime.bindContainerCallback { receiver, owner, name, descriptor, arguments ->
                val target = codec.transferTarget(receiver, owner, name, descriptor, receiverReferences)
                ContainerGraphCodec(deliveredPayloads = payloads, origins = LinkedHashMap(origins)).use { wire ->
                    val outcome = requireNotNull(transfer) { "Container Transfer connector is unavailable" }
                        .invoke(target, wire.encode(arguments))
                    transferValue(wire, outcome)
                }
            }
        }
        decoded
    } catch (failure: Throwable) {
        runCatching(::closeExecution).onFailure(failure::addSuppressed)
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
        closeExecution()
    }, reportCleanup = { message, failure ->
        environment.loggerProvider("lsprivilege.container").warn(message, failure)
    })
}

internal actual fun pluginMaterialPlatform(): String = "android"
