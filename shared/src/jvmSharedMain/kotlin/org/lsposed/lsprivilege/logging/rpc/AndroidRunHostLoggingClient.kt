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
    fun execute(run: PreparedPluginRun, commands: Flow<PluginRunRemoteCommand>): Flow<PluginRunRemoteEvent> {
        val invocation = run.invocation
        val request = RunExecuteRequest(
            runId = run.runId,
            caller = RunExecutionWireCodec.caller(invocation.caller),
            operation = RunExecutionWireCodec.operationRef(invocation.operation),
            request = RunExecutionWireCodec.operationValue(invocation.request),
        )
        return client.execution.execute(request, commands.map { command ->
            when (command) {
                PluginRunRemoteCommand.Cancel -> RunHostCommand.Cancel
            }
        }).map { event ->
            when (event) {
                is WorkerEvent.Started -> PluginRunRemoteEvent.Started(event.runId)
                is WorkerEvent.Terminal -> PluginRunRemoteEvent.Terminal(
                    RunExecutionWireCodec.terminal(event.terminal),
                )
            }
        }
    }

    override fun close() {
        transport.close()
        client.close()
    }
}
