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
        val outbound = kotlinx.coroutines.channels.Channel<RunHostCommand>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val commandJob = launch {
            commands.collect { command ->
                when (command) { PluginRunRemoteCommand.Cancel -> outbound.send(RunHostCommand.Cancel) }
            }
        }
        try {
            client.execution.execute(RunExecuteRequest(run.runId, run.invocation.graph), outbound.receiveAsFlow()).collect { event ->
                when (event) {
                    is WorkerEvent.StorageRequest -> launch {
                        val reply = try {
                            RunHostCommand.StorageReply(event.id, run.resourceStorage(event.contextId, event.operation, event.arguments), null)
                        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
                        catch (failure: Throwable) { RunHostCommand.StorageReply(event.id, null, failure.stackTraceToString()) }
                        outbound.send(reply)
                    }
                    is WorkerEvent.Started -> send(PluginRunRemoteEvent.Started(event.runId))
                    is WorkerEvent.Terminal -> send(PluginRunRemoteEvent.Terminal(RunExecutionWireCodec.terminal(event.terminal)))
                }
            }
        } finally { commandJob.cancel(); outbound.close() }
    }

    override fun close() {
        transport.close()
        client.close()
    }
}
