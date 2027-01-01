package org.lsposed.lsprivilege.plugin.host.rpc

import org.lsposed.lsprivilege.plugin.host.FrozenContainerInvocation
import org.lsposed.lsprivilege.plugin.host.MaterializedRunWorkspace
import org.lsposed.lsprivilege.plugin.host.PluginRunRuntime
import org.lsposed.lsprivilege.plugin.host.PluginRunSession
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
    private val prepareExecution: (MaterializedRunWorkspace, FrozenContainerInvocation) -> PluginRunRuntime,
    private val testHooks: RunExecutionSessionTestHooks = RunExecutionSessionTestHooks(),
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
        synchronized(this@RunExecutionSessionService) {
            check(!closed) { "run execution service is closed" }
            check(!executeClaimed) { "run execution service accepts exactly one execute call" }
            executeClaimed = true
        }
        val pending = java.util.concurrent.ConcurrentHashMap<Long, kotlinx.coroutines.CompletableDeferred<org.lsposed.lsprivilege.plugin.host.ContainerObjectGraph>>()
        val transfers = java.util.concurrent.ConcurrentHashMap<Long, kotlinx.coroutines.CompletableDeferred<org.lsposed.lsprivilege.plugin.host.ContainerExecutionResult>>()
        val nextId = java.util.concurrent.atomic.AtomicLong()
        val transportEnded = java.util.concurrent.atomic.AtomicBoolean()
        val initialGraph = kotlinx.coroutines.CompletableDeferred<org.lsposed.lsprivilege.plugin.host.ContainerObjectGraph>()
        val graphs = ContainerGraphTransfer(
            sendPart = { id, part -> send(WorkerEvent.GraphPart(id, part)) },
            sendAcknowledgement = { id, sequence -> send(WorkerEvent.GraphAcknowledgement(id, sequence)) },
        )
        var cancelledBeforeStart = false
        val commandJob = launch {
            try {
                hostCommands.collect { command ->
                    when (command) {
                        RunHostCommand.Cancel -> {
                            requestStop()
                            if (!initialGraph.isCompleted) {
                                cancelledBeforeStart = true
                                graphs.discard(0L)
                                initialGraph.cancel()
                            }
                        }
                        is RunHostCommand.GraphPart -> {
                            if (command.id == 0L && cancelledBeforeStart) return@collect
                            if (command.id != 0L && !pending.containsKey(command.id) && !transfers.containsKey(command.id)) {
                                graphs.discard(command.id)
                                send(WorkerEvent.GraphAcknowledgement(command.id, command.part.sequence))
                                return@collect
                            }
                            graphs.receive(command.id, command.part)
                            if (command.id == 0L && command.part.last) {
                                check(initialGraph.complete(graphs.take(0L))) { "Duplicate initial graph" }
                            }
                        }
                        is RunHostCommand.GraphAcknowledgement -> graphs.acknowledge(command.id, command.sequence)
                        is RunHostCommand.StorageReply -> pending[command.id]?.let { response ->
                            if (command.failure != null) {
                                graphs.discard(command.id)
                                response.completeExceptionally(org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure(command.failure))
                            } else response.complete(graphs.take(command.id))
                        } ?: graphs.discard(command.id)
                        is RunHostCommand.TransferReply -> transfers[command.id]?.let { response ->
                            synchronized(response) {
                                if (transfers[command.id] !== response || response.isCompleted) graphs.discard(command.id)
                                else if (command.failure != null) response.completeExceptionally(
                                    org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure(command.failure))
                                else {
                                    val result = requireNotNull(command.result) { "Missing Transfer response" }
                                    response.complete(RunExecutionWireCodec.result(result, if (result.hasValue) graphs.take(command.id) else null))
                                }
                            }
                        } ?: graphs.cancel(command.id)
                    }
                }
            } finally {
                transportEnded.set(true)
                initialGraph.cancel()
                pending.values.forEach { it.cancel(kotlinx.coroutines.CancellationException("Resource transport ended")) }
                transfers.values.forEach { it.cancel(kotlinx.coroutines.CancellationException("Transfer transport ended")) }
                requestStop()
            }
        }
        var runSession: PluginRunSession? = null
        try {
            runSession = openSession(request, initialGraph.await(), transfer = { target, arguments ->
                check(!transportEnded.get()) { "Container Transfer transport ended" }
                val id = nextId.incrementAndGet()
                val response = kotlinx.coroutines.CompletableDeferred<org.lsposed.lsprivilege.plugin.host.ContainerExecutionResult>()
                transfers[id] = response
                try {
                    check(!transportEnded.get()) { "Container Transfer transport ended" }
                    graphs.send(id, arguments)
                    send(WorkerEvent.TransferRequest(id, target))
                    response.await()
                } finally {
                    val cancelled = synchronized(response) {
                        transfers.remove(id, response)
                        (!response.isCompleted).also {
                            if (it) { response.cancel(); graphs.cancel(id) } else graphs.discard(id)
                        }
                    }
                    if (cancelled && !transportEnded.get()) {
                        // The cancelled call releases its ACK wait immediately; control delivery stays on the existing stream.
                        launch { send(WorkerEvent.TransferCancel(id)) }
                    }
                }
            }) { graphId, contextId, operation, arguments ->
                check(!transportEnded.get()) { "Container storage transport ended" }
                val id = nextId.incrementAndGet()
                val response = kotlinx.coroutines.CompletableDeferred<org.lsposed.lsprivilege.plugin.host.ContainerObjectGraph>()
                pending[id] = response
                try {
                    check(!transportEnded.get()) { "Container storage transport ended" }
                    graphs.send(id, arguments)
                    send(WorkerEvent.StorageRequest(id, graphId, contextId, operation))
                    response.await()
                } finally {
                    pending.remove(id)
                    if (!response.isCompleted && !transportEnded.get()) withContext(NonCancellable) {
                        // Cancellation must wait for transport capacity; trySend can silently lose it.
                        runCatching { send(WorkerEvent.StorageCancel(id)) }
                    }
                }
            }
            testHooks.afterSessionOpenedBeforeStarted?.invoke(runSession)
            send(WorkerEvent.Started(workspace.runId))
            val terminal = runSession.await()
            terminal.result?.value?.let { graphs.send(0L, it) }
            send(WorkerEvent.Terminal(RunExecutionWireCodec.terminal(terminal)))
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            if (runSession != null || !cancelledBeforeStart) throw cancelled
            send(WorkerEvent.Terminal(PluginRunTerminalWire(workspace.runId,
                ContainerResultWire(org.lsposed.lsprivilege.plugin.host.ContainerExecutionResult.Kind.CANCELLED,
                    false, "Container cancelled before graph admission", emptyList()), null)))
        } finally {
            transportEnded.set(true)
            pending.values.forEach { it.cancel(kotlinx.coroutines.CancellationException("Container execution ended")) }
            transfers.values.forEach { it.cancel(kotlinx.coroutines.CancellationException("Container execution ended")) }
            runSession?.requestStop()
            withContext(NonCancellable) { commandJob.cancelAndJoin() }
            graphs.close()
        }
    }

    private fun openSession(request: RunExecuteRequest,
        graph: org.lsposed.lsprivilege.plugin.host.ContainerObjectGraph,
        transfer: suspend (org.lsposed.lsprivilege.plugin.host.ContainerTransferTarget, org.lsposed.lsprivilege.plugin.host.ContainerObjectGraph) -> org.lsposed.lsprivilege.plugin.host.ContainerExecutionResult,
        storage: suspend (Int, String, String, org.lsposed.lsprivilege.plugin.host.ContainerObjectGraph) -> org.lsposed.lsprivilege.plugin.host.ContainerObjectGraph,
    ): PluginRunSession {
        val openingCompletion = synchronized(this) {
            check(!closed) { "run execution service is closed" }
            CompletableFuture<Unit>().also { openingSettled = it }
        }
        val opened = try {
            require(request.runId == workspace.runId) { "run execution RPC runId mismatch" }
            val invocation = FrozenContainerInvocation(graph, resourceStorage = storage, transfer = transfer)
            val runtime = prepareExecution(workspace, invocation)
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
