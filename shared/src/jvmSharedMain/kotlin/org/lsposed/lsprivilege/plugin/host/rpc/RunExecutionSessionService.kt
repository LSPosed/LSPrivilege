package org.lsposed.lsprivilege.plugin.host.rpc

import org.lsposed.lsprivilege.plugin.host.FrozenOperationInvocation
import org.lsposed.lsprivilege.plugin.host.MaterializedRunWorkspace
import org.lsposed.lsprivilege.plugin.host.ModuleClassLoaderFactory
import org.lsposed.lsprivilege.plugin.host.NativeLibrarySearchPathConfigurer
import org.lsposed.lsprivilege.plugin.host.PluginRunRuntime
import org.lsposed.lsprivilege.plugin.host.PluginRunSession
import org.lsposed.lsprivilege.plugin.host.PluginRuntimeEnvironment
import org.lsposed.lsprivilege.plugin.host.HostCompatibility
import org.lsposed.lsprivilege.plugin.host.platformNativeLibrarySearchPathConfigurer
import java.util.concurrent.CompletableFuture
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class RunExecutionSessionService(
    private val workspace: MaterializedRunWorkspace,
    private val classLoaders: ModuleClassLoaderFactory,
    private val environment: PluginRuntimeEnvironment,
    private val compatibility: HostCompatibility,
    private val testHooks: RunExecutionSessionTestHooks = RunExecutionSessionTestHooks(),
    private val prepareExecution: ((MaterializedRunWorkspace, FrozenOperationInvocation) -> PluginRunRuntime)? = null,
    private val nativeLibrarySearchPathConfigurer: NativeLibrarySearchPathConfigurer =
        platformNativeLibrarySearchPathConfigurer(),
) : AutoCloseable {
    private var executeClaimed = false
    private var closed = false
    private var stopRequested = false
    private var openingSettled: CompletableFuture<Unit>? = null
    private var session: PluginRunSession? = null
    private var workspaceOwned = true
    private var workspaceCloseInFlight: CompletableFuture<Throwable?>? = null

    val rpc: RunExecutionRpc = object : RunExecutionRpc {
        override fun execute(
            request: RunExecuteRequest,
            hostCommands: Flow<RunHostCommand>,
        ): Flow<WorkerEvent> = executeOnce(request, hostCommands)
    }

    private fun executeOnce(
        request: RunExecuteRequest,
        hostCommands: Flow<RunHostCommand>,
    ): Flow<WorkerEvent> = channelFlow {
        val runSession = openSession(request)
        var commandJob: Job? = null
        try {
            testHooks.afterSessionOpenedBeforeStarted?.invoke(runSession)
            send(WorkerEvent.Started(workspace.runId))
            commandJob = launch {
                try {
                    hostCommands.collect { command ->
                        when (command) {
                            RunHostCommand.Cancel -> runSession.requestStop()
                        }
                    }
                } finally {
                    runSession.requestStop()
                }
            }
            send(WorkerEvent.Terminal(RunExecutionWireCodec.terminal(runSession.await())))
        } finally {
            runSession.requestStop()
            withContext(NonCancellable) {
                commandJob?.cancelAndJoin()
            }
        }
    }

    private fun openSession(request: RunExecuteRequest): PluginRunSession {
        val openingCompletion = synchronized(this) {
            check(!closed) { "run execution service is closed" }
            check(!executeClaimed) { "run execution service accepts exactly one execute call" }
            executeClaimed = true
            CompletableFuture<Unit>().also { openingSettled = it }
        }
        val opened = try {
            require(request.runId == workspace.runId) { "run execution RPC runId mismatch" }
            val invocation = FrozenOperationInvocation(
                RunExecutionWireCodec.caller(request.caller),
                RunExecutionWireCodec.operationRef(request.operation),
                RunExecutionWireCodec.operationValue(request.request),
            )
            val prepare = requireNotNull(prepareExecution) { "The retired Operation request transport has no execution backend" }
            val runtime = prepare(workspace, invocation)
            require(runtime.workspace === workspace) { "Prepared execution owns a different workspace" }
            if (
                testHooks.beforeSessionCloseTerminalAwait != null ||
                testHooks.afterTerminalReadyBeforePublish != null ||
                testHooks.afterCloseReadyDecisionBeforeAwait != null
            ) {
                runtime.startWithTerminalHooksForTest(
                    testHooks.beforeSessionCloseTerminalAwait,
                    testHooks.afterTerminalReadyBeforePublish,
                    testHooks.afterCloseReadyDecisionBeforeAwait,
                )
            } else {
                runtime.start()
            }
        } catch (error: Throwable) {
            synchronized(this) {
                openingSettled = null
            }
            openingCompletion.complete(Unit)
            closeWorkspaceOwnedOnce()?.let(error::addSuppressed)
            throw error
        }
        val deliverStop = synchronized(this) {
            workspaceOwned = false
            session = opened
            openingSettled = null
            stopRequested || closed
        }
        openingCompletion.complete(Unit)
        if (deliverStop) opened.requestStop()
        return opened
    }

    fun requestStop() {
        val active = synchronized(this) {
            if (stopRequested) return
            stopRequested = true
            session
        }
        active?.requestStop()
    }

    override fun close() {
        while (true) {
            val action = synchronized(this) {
                closed = true
                stopRequested = true
                session?.let { return@synchronized CloseAction.Active(it) }
                openingSettled?.let { return@synchronized CloseAction.WaitOpening(it) }
                if (!workspaceOwned) return
                workspaceCloseInFlight?.let { return@synchronized CloseAction.WaitWorkspaceClose(it) }
                val completion = CompletableFuture<Throwable?>()
                workspaceCloseInFlight = completion
                CloseAction.CloseWorkspace(completion)
            }
            when (action) {
                is CloseAction.Active -> {
                    action.session.requestStop()
                    action.session.close()
                    return
                }
                is CloseAction.WaitOpening -> action.completion.join()
                is CloseAction.WaitWorkspaceClose -> {
                    testHooks.onWorkspaceCloseAction(false)
                    action.completion.join()?.let { throw it }
                    return
                }
                is CloseAction.CloseWorkspace -> {
                    testHooks.onWorkspaceCloseAction(true)
                    val failure = runCatching { testHooks.closeWorkspace(workspace) }.exceptionOrNull()
                    synchronized(this) {
                        check(workspaceCloseInFlight === action.completion)
                        if (failure == null) workspaceOwned = false
                        workspaceCloseInFlight = null
                    }
                    action.completion.complete(failure)
                    if (failure != null) throw failure
                    return
                }
            }
        }
    }

    private fun closeWorkspaceOwnedOnce(): Throwable? {
        val (completion, ownsAttempt) = synchronized(this) {
            if (!workspaceOwned) return null
            workspaceCloseInFlight?.let { return@synchronized it to false }
            CompletableFuture<Throwable?>().also { workspaceCloseInFlight = it } to true
        }
        if (!ownsAttempt) return completion.join()
        val failure = runCatching { testHooks.closeWorkspace(workspace) }.exceptionOrNull()
        synchronized(this) {
            if (failure == null) workspaceOwned = false
            workspaceCloseInFlight = null
        }
        completion.complete(failure)
        return failure
    }

    private sealed interface CloseAction {
        data class Active(val session: PluginRunSession) : CloseAction
        data class WaitOpening(val completion: CompletableFuture<Unit>) : CloseAction
        data class WaitWorkspaceClose(val completion: CompletableFuture<Throwable?>) : CloseAction
        data class CloseWorkspace(val completion: CompletableFuture<Throwable?>) : CloseAction
    }
}

internal data class RunExecutionSessionTestHooks(
    val afterSessionOpenedBeforeStarted: (suspend (PluginRunSession) -> Unit)? = null,
    val beforeSessionCloseTerminalAwait: (() -> Unit)? = null,
    val afterTerminalReadyBeforePublish: (suspend () -> Unit)? = null,
    val afterCloseReadyDecisionBeforeAwait: ((Boolean) -> Unit)? = null,
    val onWorkspaceCloseAction: (ownsAttempt: Boolean) -> Unit = {},
    val closeWorkspace: (MaterializedRunWorkspace) -> Unit = MaterializedRunWorkspace::close,
)
