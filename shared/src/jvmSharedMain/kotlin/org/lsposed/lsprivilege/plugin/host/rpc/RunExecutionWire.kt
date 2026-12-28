package org.lsposed.lsprivilege.plugin.host.rpc

import kotlinx.serialization.Serializable
import org.lsposed.lsprivilege.plugin.host.ContainerObjectGraph
import org.lsposed.lsprivilege.plugin.host.ContainerExecutionResult
import org.lsposed.lsprivilege.plugin.host.PluginRunTerminal

@Serializable
internal data class RunExecuteRequest(val runId: String, val graph: ContainerObjectGraph) {
    init { require(runId.isNotBlank()) }
}

@Serializable internal sealed interface RunHostCommand {
    @Serializable data object Cancel : RunHostCommand
    @Serializable data class StorageReply(val id: Long, val value: ContainerObjectGraph?, val failure: String?) : RunHostCommand
}
@Serializable internal sealed interface WorkerEvent {
    @Serializable data class StorageRequest(val id: Long, val contextId: Int, val operation: String, val arguments: ContainerObjectGraph) : WorkerEvent
    @Serializable data class Started(val runId: String) : WorkerEvent
    @Serializable data class Terminal(val terminal: PluginRunTerminalWire) : WorkerEvent
}
@Serializable internal data class PluginRunTerminalWire(
    val runId: String, val result: ContainerExecutionResult?, val runtimeFailure: String?,
)
internal object RunExecutionWireCodec {
    fun terminal(value: PluginRunTerminal) = PluginRunTerminalWire(value.runId, value.result, value.runtimeFailure)
    fun terminal(value: PluginRunTerminalWire) = PluginRunTerminal(value.runId, value.result, value.runtimeFailure)
}
