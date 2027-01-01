package org.lsposed.lsprivilege.logging.rpc

import org.lsposed.lsprivilege.plugin.host.rpc.RunHostKrpcClient
import org.lsposed.lsprivilege.plugin.host.rpc.RunExecuteRequest
import org.lsposed.lsprivilege.plugin.host.rpc.RunHostCommand
import org.lsposed.lsprivilege.plugin.host.rpc.WorkerEvent
import org.lsposed.lsprivilege.plugin.host.PreparedPluginRun
import org.lsposed.lsprivilege.plugin.host.PluginRunTerminal
import org.lsposed.lsprivilege.plugin.host.rpc.RunExecutionWireCodec
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.ensureActive

sealed interface PluginRunRemoteCommand {
    data object Cancel : PluginRunRemoteCommand
}

sealed interface PluginRunRemoteEvent {
    data class Started(val runId: String) : PluginRunRemoteEvent
    data class Terminal(val value: PluginRunTerminal) : PluginRunRemoteEvent
}

/** App-process Host facade; execution DTOs remain outside the plugin SDK and its ABI. */
class AndroidRunHostLoggingClient(
    private val transport: AndroidKrpcTransport,
) : AutoCloseable {
    private val client = RunHostKrpcClient(transport)

    fun connect(identity: RunLoggingIdentity, hostReplies: Flow<BarrierResult>): Flow<WorkerLogItem> =
        client.logging.connect(identity, hostReplies)

    /** Opens the one Host-owned execution call over the same composite transport as logging. */
    fun execute(run: PreparedPluginRun, commands: Flow<PluginRunRemoteCommand>): Flow<PluginRunRemoteEvent> = channelFlow {
        val outbound = kotlinx.coroutines.channels.Channel<RunHostCommand>(kotlinx.coroutines.channels.Channel.RENDEZVOUS)
        val graphs = org.lsposed.lsprivilege.plugin.host.rpc.ContainerGraphTransfer(
            sendPart = { id, part -> outbound.send(RunHostCommand.GraphPart(id, part)) },
            sendAcknowledgement = { id, sequence -> outbound.send(RunHostCommand.GraphAcknowledgement(id, sequence)) },
        )
        val commandJob = launch {
            commands.collect { command ->
                when (command) { PluginRunRemoteCommand.Cancel -> outbound.send(RunHostCommand.Cancel) }
            }
        }
        val inputJob = launch { graphs.send(0L, run.invocation.graph) }
        val storageJobs = java.util.concurrent.ConcurrentHashMap<Long, kotlinx.coroutines.Job>()
        val transferJobs = java.util.concurrent.ConcurrentHashMap<Long, kotlinx.coroutines.Job>()
        try {
            client.execution.execute(RunExecuteRequest(run.runId), outbound.receiveAsFlow()).collect { event ->
                when (event) {
                    is WorkerEvent.GraphPart -> graphs.receive(event.id, event.part)
                    is WorkerEvent.GraphAcknowledgement -> graphs.acknowledge(event.id, event.sequence)
                    is WorkerEvent.StorageRequest -> {
                        val arguments = graphs.take(event.id)
                        val job = launch(kotlinx.coroutines.Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
                            val reply = try {
                                val result = run.resourceStorage(event.graphId, event.contextId, event.operation, arguments, this@channelFlow)
                                graphs.send(event.id, result)
                                RunHostCommand.StorageReply(event.id, null)
                            } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                            catch (failure: Throwable) { RunHostCommand.StorageReply(event.id, failure.stackTraceToString()) }
                            outbound.send(reply)
                        }
                        storageJobs[event.id] = job
                        job.invokeOnCompletion { storageJobs.remove(event.id, job) }
                        job.start()
                    }
                    is WorkerEvent.StorageCancel -> { storageJobs.remove(event.id)?.cancel(); graphs.discard(event.id) }
                    is WorkerEvent.TransferRequest -> {
                        if (graphs.isCancelled(event.id)) return@collect
                        val arguments = graphs.take(event.id)
                        val job = launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                            var replied = false
                            try {
                                val result = run.transfer(event.target, arguments)
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                result.value?.let { graphs.send(event.id, it) }
                                outbound.send(RunHostCommand.TransferReply(event.id, RunExecutionWireCodec.result(result)))
                                replied = true
                            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                                outbound.send(RunHostCommand.TransferReply(event.id,
                                    org.lsposed.lsprivilege.plugin.host.rpc.ContainerResultWire(
                                        org.lsposed.lsprivilege.plugin.host.ContainerExecutionResult.Kind.CANCELLED,
                                        false, cancelled.message, emptyList())))
                                replied = true
                            }
                            catch (failure: Throwable) {
                                outbound.send(RunHostCommand.TransferReply(event.id, null, failure.stackTraceToString()))
                                replied = true
                            } finally {
                                if (replied) graphs.discard(event.id) else graphs.cancel(event.id)
                            }
                        }
                        check(transferJobs.putIfAbsent(event.id, job) == null) { "Duplicate Transfer request" }
                        job.invokeOnCompletion { transferJobs.remove(event.id, job) }
                        job.start()
                    }
                    is WorkerEvent.TransferCancel -> {
                        graphs.cancel(event.id)
                        transferJobs.remove(event.id)?.cancel()
                    }
                    is WorkerEvent.Started -> send(PluginRunRemoteEvent.Started(event.runId))
                    is WorkerEvent.Terminal -> {
                        val graph = if (event.terminal.result?.hasValue == true) graphs.take(0L) else null
                        send(PluginRunRemoteEvent.Terminal(RunExecutionWireCodec.terminal(event.terminal, graph)))
                    }
                }
            }
        } finally {
            commandJob.cancel()
            inputJob.cancel()
            run.cancelStorageWork()
            storageJobs.values.forEach { it.cancel() }
            transferJobs.values.forEach { it.cancel() }
            outbound.close()
            graphs.close()
        }
    }

    override fun close() {
        transport.close()
        client.close()
    }
}
