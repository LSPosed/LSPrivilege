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
                    outcome = runtime.execute()
                }
            } catch (error: Throwable) {
                runtimeFailure = safeRunDetail(error)
            } finally {
                synchronized(this@PluginRunSession) { closing = true }
                mutableState.value = PluginRunSessionState.Closing
                fun recordFailure(error: Throwable) {
                    runtime.logCleanupFailure(error)
                    runtimeFailure = listOfNotNull(runtimeFailure, safeRunDetail(error)).joinToString("; ")
                }
                synchronized(this@PluginRunSession) { stopDelivery }?.runCatching { join() }
                    ?.fold(onSuccess = { failures -> failures.forEach(::recordFailure) }, onFailure = ::recordFailure)
                runCatching(runtime::closeRuntime).onFailure(::recordFailure)
                val recordedFacts = runCatching { java.util.List.copyOf(runtime.recordedFacts()) }
                    .getOrElse { error -> recordFailure(error); emptyList() }
                val completed = PluginRunTerminal(runtime.workspace.runId, outcome, recordedFacts, runtimeFailure)
                mutableState.value = PluginRunSessionState.Closed(completed)
                synchronized(this@PluginRunSession) {
                    check(!terminalReadyToPublish) { "plugin run terminal is already ready for publication" }
                    terminalReadyToPublish = true
                }
                try {
                    afterTerminalReadyBeforePublish?.invoke()
                } finally {
                    terminal.complete(completed)
                    scope.cancel()
                }
            }
        }
    }

    override suspend fun await(): PluginRunTerminal = terminal.await()

    override fun requestStop() {
        synchronized(this) {
            if (terminal.isCompleted || closing || stopRequested) return
            stopRequested = true
            val admissionFailure = runCatching(runtime::stopAccepting).exceptionOrNull()
            mutableState.value = PluginRunSessionState.StopRequested
            stopDelivery = try {
                CompletableFuture.supplyAsync {
                    buildList {
                        admissionFailure?.let(::add)
                        try { addAll(runtime.requestStopHandlers()) } catch (error: Throwable) { add(error) }
                    }
                }
            } catch (error: Throwable) {
                CompletableFuture.completedFuture(listOfNotNull(admissionFailure, error))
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

/** Lifecycle owner for an already prepared execution body; it does not discover or construct plugins. */
class PluginRunRuntime internal constructor(
    internal val workspace: MaterializedRunWorkspace,
    private val executeBody: suspend () -> OperationCallResult?,
    private val stopAdmission: () -> Unit,
    private val deliverStop: () -> List<Throwable>,
    private val facts: () -> List<OperationFact>,
    private val releaseExecution: () -> Unit,
    private val reportCleanup: (String, Throwable) -> Unit,
) {
    internal suspend fun execute(): OperationCallResult? = executeBody()
    internal fun stopAccepting() = stopAdmission()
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

    internal fun recordedFacts(): List<OperationFact> = facts()
    internal fun requestStopHandlers(): List<Throwable> = deliverStop()
    internal fun logCleanupFailure(error: Throwable) {
        runCatching { reportCleanup("execution cleanup", error) }
    }

    internal fun closeRuntime() {
        synchronized(this) {
            if (closed) return
            closed = true
        }
        cleanupBestEffort(listOf("execution" to releaseExecution, "workspace" to { workspace.close() }), reportCleanup)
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
        if (frozen.ref.contract != ref.contract) return FrozenRefStatus.TYPE_MISMATCH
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
