package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ArtifactRef
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.FrozenRefStatus
import org.lsposed.lsprivilege.plugin.api.OperationCall
import org.lsposed.lsprivilege.plugin.api.OperationCallResult
import org.lsposed.lsprivilege.plugin.api.OperationFact
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginTypeId
import org.lsposed.lsprivilege.plugin.api.RunArtifact
import org.lsposed.lsprivilege.plugin.api.RunResources
import java.util.concurrent.CompletableFuture
import java.util.Collections
import java.lang.reflect.Modifier
import java.nio.file.Files
import java.nio.file.Path
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed interface PluginRunSessionState {
    data object Starting : PluginRunSessionState
    data object Running : PluginRunSessionState
    data object StopRequested : PluginRunSessionState
    data object Closing : PluginRunSessionState
    data class Closed(val terminal: PluginRunTerminal) : PluginRunSessionState
}

/** Host-owned handle for one execution launched from a frozen snapshot. */
interface PluginRunHandle : AutoCloseable {
    suspend fun await(): PluginRunTerminal
    fun requestStop()
}

class PluginRunTerminal(
    val runId: String,
    val primaryOutcome: OperationCallResult?,
    facts: List<OperationFact>,
    val runtimeFailure: String?,
) {
    val facts: List<OperationFact> = java.util.List.copyOf(facts)
}

@OptIn(DelicateCoroutinesApi::class)
class PluginRunSession internal constructor(
    private val runtime: PluginRunRuntime,
    private val beforeOperationAdmission: (() -> Unit)? = null,
    private val onOperationAdmission: ((Boolean) -> Unit)? = null,
    private val beforeCloseTerminalAwait: (() -> Unit)? = null,
    private val afterTerminalReadyBeforePublish: (suspend () -> Unit)? = null,
    private val afterCloseReadyDecisionBeforeAwait: ((Boolean) -> Unit)? = null,
) : PluginRunHandle {
    private val mutableState = MutableStateFlow<PluginRunSessionState>(PluginRunSessionState.Starting)
    private val terminal = CompletableDeferred<PluginRunTerminal>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var stopRequested = false
    private var closing = false
    private var stopDelivery: CompletableFuture<List<Throwable>>? = null
    private var terminalReadyToPublish = false

    val state: StateFlow<PluginRunSessionState> = mutableState.asStateFlow()

    init {
        scope.launch(start = CoroutineStart.ATOMIC) {
            var outcome: OperationCallResult? = null
            var runtimeFailure: String? = null
            try {
                beforeOperationAdmission?.invoke()
                val operationAdmitted = synchronized(this@PluginRunSession) {
                    if (stopRequested) false else true.also {
                        mutableState.value = PluginRunSessionState.Running
                    }
                }
                onOperationAdmission?.invoke(operationAdmitted)
                if (operationAdmitted) {
                    outcome = runtime.registry.invokeRoot(
                        OperationCall(runtime.invocation.operation, runtime.invocation.request),
                        runtime.invocation.caller,
                    )
                }
            } catch (error: Throwable) {
                runtimeFailure = safeRunDetail(error)
            } finally {
                synchronized(this@PluginRunSession) { closing = true }
                mutableState.value = PluginRunSessionState.Closing
                synchronized(this@PluginRunSession) { stopDelivery }?.runCatching { join() }
                    ?.fold(
                        onSuccess = { failures -> failures.forEach(runtime::logCleanupFailure) },
                        onFailure = runtime::logCleanupFailure,
                    )
                runtime.closeRuntime()
                val completed = PluginRunTerminal(
                    runtime.workspace.runId,
                    outcome,
                    runtime.recordedFacts(),
                    runtimeFailure,
                )
                mutableState.value = PluginRunSessionState.Closed(completed)
                synchronized(this@PluginRunSession) {
                    check(!terminalReadyToPublish) { "plugin run terminal is already ready for publication" }
                    terminalReadyToPublish = true
                }
                try {
                    afterTerminalReadyBeforePublish?.invoke()
                } finally {
                    terminal.complete(completed)
                }
                scope.cancel()
            }
        }
    }

    override suspend fun await(): PluginRunTerminal = terminal.await()

    override fun requestStop() {
        synchronized(this) {
            if (terminal.isCompleted || closing || stopRequested) return
            stopRequested = true
            runtime.registry.stopAccepting()
            mutableState.value = PluginRunSessionState.StopRequested
            stopDelivery = try {
                CompletableFuture.supplyAsync(runtime::requestStopHandlers)
            } catch (error: Throwable) {
                CompletableFuture.completedFuture(listOf(error))
            }
        }
    }

    override fun close() {
        requestStop()
        val readyToPublish = synchronized(this) {
            terminalReadyToPublish.also { ready ->
                if (!ready) beforeCloseTerminalAwait?.invoke()
            }
        }
        afterCloseReadyDecisionBeforeAwait?.invoke(readyToPublish)
        runBlocking { terminal.await() }
    }

}

class PluginRunRuntime private constructor(
    internal val workspace: MaterializedRunWorkspace,
    internal val invocation: FrozenOperationInvocation,
    private val pluginSet: PluginSet,
    private val modules: PluginModuleRuntime,
    private val extensions: PluginExtensionRuntime,
    private val contexts: PluginRuntimeContextFactory,
    internal val registry: OperationRegistryImpl,
) {
    private var started = false
    private var closed = false

    @Synchronized
    fun start(): PluginRunSession {
        return startSession()
    }

    @Synchronized
    internal fun startWithAdmissionHookForTest(
        beforeOperationAdmission: () -> Unit,
        onOperationAdmission: (Boolean) -> Unit,
    ): PluginRunSession {
        return startSession(beforeOperationAdmission, onOperationAdmission)
    }

    @Synchronized
    internal fun startWithTerminalHooksForTest(
        beforeCloseTerminalAwait: (() -> Unit)? = null,
        afterTerminalReadyBeforePublish: (suspend () -> Unit)? = null,
        afterCloseReadyDecisionBeforeAwait: ((Boolean) -> Unit)? = null,
    ): PluginRunSession {
        return startSession(
            beforeCloseTerminalAwait = beforeCloseTerminalAwait,
            afterTerminalReadyBeforePublish = afterTerminalReadyBeforePublish,
            afterCloseReadyDecisionBeforeAwait = afterCloseReadyDecisionBeforeAwait,
        )
    }

    private fun startSession(
        beforeOperationAdmission: (() -> Unit)? = null,
        onOperationAdmission: ((Boolean) -> Unit)? = null,
        beforeCloseTerminalAwait: (() -> Unit)? = null,
        afterTerminalReadyBeforePublish: (suspend () -> Unit)? = null,
        afterCloseReadyDecisionBeforeAwait: ((Boolean) -> Unit)? = null,
    ): PluginRunSession {
        check(!started && !closed) { "plugin run runtime can be started exactly once" }
        started = true
        return PluginRunSession(
            this,
            beforeOperationAdmission,
            onOperationAdmission,
            beforeCloseTerminalAwait,
            afterTerminalReadyBeforePublish,
            afterCloseReadyDecisionBeforeAwait,
        )
    }

    internal fun recordedFacts(): List<OperationFact> = registry.facts()

    internal fun requestStopHandlers(): List<Throwable> = registry.requestStopHandlers()

    internal fun logCleanupFailure(error: Throwable) {
        contexts.logCleanupFailure("stop handlers", error)
    }

    internal fun closeRuntime() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        val steps = buildList {
            add("dispatchers" to { registry.close() })
            add("extensions" to { extensions.close() })
            add("plugin-contexts" to { contexts.close() })
            add("module-loaders" to { modules.close() })
            add("plugin-set" to { pluginSet.close() })
            add("workspace" to { workspace.close() })
        }
        cleanupBestEffort(steps, contexts::logCleanupFailure)
    }

    companion object {
        internal fun open(
            workspace: MaterializedRunWorkspace,
            invocation: FrozenOperationInvocation,
            classLoaders: ModuleClassLoaderFactory,
            environment: PluginRuntimeEnvironment,
            compatibility: HostCompatibility,
            nativeLibrarySearchPathConfigurer: NativeLibrarySearchPathConfigurer? = null,
        ): PluginRunRuntime {
            require(workspace.executionDomain == ExecutionDomain.APP_UID) {
                "in-process plugin runtime accepts APP_UID runs only"
            }
            workspace.plugins.forEach { installed ->
                val range = installed.admitted.manifest.hostApi
                val maximumMinor = range.maxMinor
                require(
                    range.major == workspace.hostApiMajor &&
                        workspace.hostApiMinor >= range.minMinor &&
                        (maximumMinor == null || workspace.hostApiMinor <= maximumMinor),
                ) { "materialized plugin is incompatible with the frozen Host API" }
            }
            val opened = ArrayList<AutoCloseable>()
            try {
                val pluginSet = workspace.toPluginSet().also(opened::add)
                val nativeLibraries = workspace.materializedNativeLibraries()
                nativeLibrarySearchPathConfigurer?.let { configurer ->
                    nativeLibraries.forEach { library ->
                        configurer.addSearchPath(library.logicalName, library.file.parent)
                    }
                }
                val nativeLibrarySearchPathByModule = nativeLibraries
                    .groupBy(MaterializedNativeLibrary::module)
                    .mapValues { (_, libraries) -> libraries.map { it.file.parent }.distinct() }
                val modules = PluginModuleRuntime.open(
                    pluginSet,
                    classLoaders,
                    nativeLibrarySearchPathByModule = nativeLibrarySearchPathByModule,
                ).also(opened::add)
                val loaded = pluginSet.moduleOrder.associateBy {
                    it.runtimeId()
                }
                val contexts = PluginRuntimeContextFactory(
                    loaded,
                    environment,
                    compatibility,
                    environment.contextRoot ?: workspace.root.resolve("plugin-context"),
                    environment.runIdentity,
                    settingsMigrationFactory = { module, migration ->
                        val extension = module.module.extensions.single {
                            it.point == migration.implementationPoint && it.id == migration.implementationId
                        }
                        val className = requireNotNull(extension.implementationClass)
                        val implementation = modules.requireOwnedClass(module.runtimeId(), className)
                        require(org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration::class.java.isAssignableFrom(implementation)) {
                            "settings migration $className does not implement PluginSettingsMigration"
                        }
                        @Suppress("UNCHECKED_CAST")
                        val constructor = implementation.getDeclaredConstructor()
                        require(java.lang.reflect.Modifier.isPublic(constructor.modifiers)) {
                            "settings migration $className must expose a public no-argument constructor"
                        }
                        constructor.newInstance() as org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration
                    },
                ).also(opened::add)
                val extensions = PluginExtensionRuntime(pluginSet, modules, contexts).also(opened::add)
                contexts.extensions = extensions::view
                val admission = OperationRuntimeAdmission(modules, extensions, contexts)
                val expected = admission.activate(
                    workspace.activationDomain,
                    invocation.caller,
                    workspace.operationBindings,
                ).runtime(invocation.operation)
                val operation = requireNotNull(expected.descriptor.operations.singleOrNull {
                    it.ref == invocation.operation
                }) { "materialized primary operation is not admitted" }
                require(operationValueMatches(operation.requestType, invocation.request)) {
                    "frozen operation request differs from the admitted request type"
                }
                val registry = OperationRegistryImpl(
                    admission,
                    contexts,
                    workspace.activationDomain,
                    workspace.operationBindings,
                ).also(opened::add)
                val resources = FrozenRunResources(workspace, modules)
                registry.bindResources(resources)
                return PluginRunRuntime(
                    workspace,
                    invocation,
                    pluginSet,
                    modules,
                    extensions,
                    contexts,
                    registry,
                )
            } catch (error: Throwable) {
                opened.asReversed().forEach { owner ->
                    try {
                        owner.close()
                    } catch (cleanup: Throwable) {
                        error.addSuppressed(cleanup)
                    }
                }
                throw error
            }
        }
    }
}

private class FrozenRunResources(
    private val workspace: MaterializedRunWorkspace,
    private val modules: PluginModuleRuntime,
) : RunResources {
    override val executionDomain: ExecutionDomain = workspace.executionDomain
    private val artifactsById = workspace.artifacts.associateBy { it.ref.id }
    private val resourcesById = workspace.resources.associateBy { it.ref.id }

    override fun checkArtifact(ref: ArtifactRef): FrozenRefStatus {
        val frozen = artifactsById[ref.id] ?: return FrozenRefStatus.MISSING
        if (frozen.ref.kind != ref.kind) return FrozenRefStatus.TYPE_MISMATCH
        if (frozen.ref.digest != ref.digest) return FrozenRefStatus.DIGEST_MISMATCH
        return FrozenRefStatus.MATCH
    }

    override fun checkResource(ref: org.lsposed.lsprivilege.plugin.api.ResourceRef<*>): FrozenRefStatus {
        val frozen = resourcesById[ref.id] ?: return FrozenRefStatus.MISSING
        if (frozen.ref.typeId != ref.typeId) return FrozenRefStatus.TYPE_MISMATCH
        if (frozen.ref.revision != ref.revision) return FrozenRefStatus.REVISION_MISMATCH
        return FrozenRefStatus.MATCH
    }

    override fun artifact(ref: ArtifactRef): RunArtifact {
        val frozen = requireNotNull(artifactsById[ref.id]) { "artifact is not frozen" }
        require(checkArtifact(ref) == FrozenRefStatus.MATCH) { "artifact ref differs from the frozen input" }
        return object : RunArtifact {
            override val ref: ArtifactRef = frozen.ref
            override val verifiedPath: String = frozen.path.toString()
        }
    }

    override fun <T : Any> resource(
        ref: org.lsposed.lsprivilege.plugin.api.ResourceRef<T>,
        decode: (ByteArray) -> T,
    ): T {
        try {
            val frozen = requireNotNull(resourcesById[ref.id]) { "resource is not frozen for this run" }
            require(checkResource(ref) == FrozenRefStatus.MATCH) { "resource ref differs from the frozen run input" }
            val value = decode(Files.readAllBytes(frozen.path))
            val owner = modules.resolveUniqueModule(frozen.valueType.coordinate, frozen.valueType.moduleId)
            val expectedClass = modules.loader(owner).loadClass(frozen.valueType.className)
            require(expectedClass.isInstance(value)) { "resource decoder returned the wrong document class" }
            return value
        } catch (failure: org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure) {
            throw failure
        } catch (failure: Throwable) {
            throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure(
                "frozen ResourceRef could not be materialized or decoded",
                failure,
            )
        }
    }
}

private fun MaterializedRunWorkspace.toPluginSet(): PluginSet {
    val installedByIdentity = plugins.associateBy { it.identity }
    val order = modules.map { frozen ->
        val installed = requireNotNull(installedByIdentity[frozen.plugin])
        val sourceModel = installed.admitted.manifest.modules.singleOrNull { it.id == frozen.id.moduleId }
            ?: error("materialized module is absent from its manifest")
        require(sourceModel == frozen.model) { "materialized module declaration differs from the frozen closure" }
        LoadedPluginModule(installed, sourceModel, frozen.resolvedDependencies)
    }
    val loadedPlugins = order.map { it.plugin }.distinctBy { it.identity }.map { installed ->
        LoadedPlugin(installed, order.filter { it.plugin.identity == installed.identity }.map { it.module })
    }
    val reverse = linkedMapOf<PluginPackageIdentity, MutableSet<PluginPackageIdentity>>()
    order.forEach { loaded ->
        loaded.resolvedDependencies.forEach { dependency ->
            if (dependency.plugin != loaded.plugin.identity) {
                reverse.getOrPut(dependency.plugin, ::linkedSetOf) += loaded.plugin.identity
            }
        }
    }
    val retention = InstalledDirectoryRetention(root.resolve("plugins"))
        .retain(loadedPlugins.map { it.installed.directory })
    return PluginSet(loadedPlugins, order, reverse.mapValues { it.value.toSet() }, retention)
}

private fun MaterializedRunWorkspace.materializedNativeLibraries(): List<MaterializedNativeLibrary> =
    modules.flatMap { frozen ->
        frozen.model.nativeLibraries.map { native ->
            val file = requireNotNull(files[fileId(frozen.plugin, native.path)]) {
                "materialized native library is missing: ${native.logicalName}"
            }
            require(Files.isRegularFile(file)) { "materialized native library is not a regular file: $file" }
            MaterializedNativeLibrary(frozen.id, native.logicalName, file)
        }
    }

internal fun cleanupBestEffort(
    steps: List<Pair<String, () -> Unit>>,
    logFailure: (String, Throwable) -> Unit,
) {
    steps.forEach { (label, close) ->
        runCatching(close).onFailure { error ->
            runCatching { logFailure(label, error) }
        }
    }
}

private fun safeRunDetail(error: Throwable): String =
    runCatching { error.message }.getOrNull()?.takeIf(String::isNotBlank) ?: error::class.java.name
