package org.lsposed.lsprivilege.plugin.host.rpc

import kotlinx.serialization.Serializable
import org.lsposed.lsprivilege.plugin.host.ContainerObjectGraph
import org.lsposed.lsprivilege.plugin.host.ContainerExecutionResult
import org.lsposed.lsprivilege.plugin.host.PluginRunTerminal

@Serializable
internal data class RunExecuteRequest(val runId: String) {
    init { require(runId.isNotBlank()) }
}

@Serializable internal sealed interface RunHostCommand {
    @Serializable data object Cancel : RunHostCommand
    @Serializable data class GraphPart(val id: Long, val part: ContainerGraphPart) : RunHostCommand
    @Serializable data class GraphAcknowledgement(val id: Long, val sequence: Int) : RunHostCommand
    @Serializable data class StorageReply(val id: Long, val failure: String?) : RunHostCommand
    @Serializable data class TransferReply(val id: Long, val result: ContainerResultWire?, val failure: String? = null) : RunHostCommand
}
@Serializable internal sealed interface WorkerEvent {
    @Serializable data class GraphPart(val id: Long, val part: ContainerGraphPart) : WorkerEvent
    @Serializable data class GraphAcknowledgement(val id: Long, val sequence: Int) : WorkerEvent
    @Serializable data class StorageRequest(val id: Long, val graphId: Int, val contextId: String, val operation: String) : WorkerEvent
    @Serializable data class StorageCancel(val id: Long) : WorkerEvent
    @Serializable data class TransferRequest(val id: Long, val target: org.lsposed.lsprivilege.plugin.host.ContainerTransferTarget) : WorkerEvent
    @Serializable data class TransferCancel(val id: Long) : WorkerEvent
    @Serializable data class Started(val runId: String) : WorkerEvent
    @Serializable data class Terminal(val terminal: PluginRunTerminalWire) : WorkerEvent
}
@Serializable internal data class PluginRunTerminalWire(
    val runId: String, val result: ContainerResultWire?, val runtimeFailure: String?,
)
@Serializable internal data class ContainerResultWire(
    val kind: ContainerExecutionResult.Kind, val hasValue: Boolean, val detail: String?,
    val remoteStack: List<org.lsposed.lsprivilege.plugin.host.ContainerStackFrame>,
)
internal object RunExecutionWireCodec {
    fun result(value: ContainerExecutionResult) = ContainerResultWire(value.kind, value.value != null, value.detail, value.remoteStack)
    fun result(value: ContainerResultWire, graph: ContainerObjectGraph?): ContainerExecutionResult {
        require(value.hasValue == (graph != null)) { "Container result graph differs from its response" }
        return ContainerExecutionResult(value.kind, graph, value.detail, value.remoteStack)
    }
    fun terminal(value: PluginRunTerminal) = PluginRunTerminalWire(value.runId, value.result?.let {
        ContainerResultWire(it.kind, it.value != null, it.detail, it.remoteStack)
    }, value.runtimeFailure)
    fun terminal(value: PluginRunTerminalWire, graph: ContainerObjectGraph?) = PluginRunTerminal(value.runId,
        value.result?.let {
            require(it.hasValue == (graph != null)) { "Container result graph differs from its terminal" }
            ContainerExecutionResult(it.kind, graph, it.detail, it.remoteStack)
        }, value.runtimeFailure)
}
