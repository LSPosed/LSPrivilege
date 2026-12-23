package org.lsposed.lsprivilege.plugin.host.rpc

import org.lsposed.lsprivilege.plugin.api.ExternalEffectState
import org.lsposed.lsprivilege.plugin.api.OperationFact
import org.lsposed.lsprivilege.plugin.api.OperationInvocationId
import org.lsposed.lsprivilege.plugin.api.OperationOutcome
import org.lsposed.lsprivilege.plugin.api.OperationRef
import org.lsposed.lsprivilege.plugin.api.OperationTerminal
import org.lsposed.lsprivilege.plugin.api.OperationValue
import org.lsposed.lsprivilege.plugin.host.PackageExtensionRef as ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginArchitecture
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginPlatform
import org.lsposed.lsprivilege.plugin.api.PluginRuntimeTarget
import org.lsposed.lsprivilege.plugin.host.PluginRunTerminal
import kotlinx.serialization.Serializable

/** Host-only Android/JVM execution transport DTOs; these are not part of the plugin SDK or ABI. */
@Serializable
internal data class RunExecuteRequest(
    val runId: String,
    val caller: OperationCallerWire,
    val operation: OperationRefWire,
    val request: OperationValueWire,
) {
    init { require(runId.isNotBlank()) }
}

@Serializable
internal data class OperationCallerWire(
    val groupId: String,
    val pluginId: String,
    val versionCode: Long,
    val platform: String,
    val architecture: String,
    val minimumPlatformVersion: Int?,
    val moduleId: String,
    val extensionPointId: String,
    val extensionId: String,
)

@Serializable
internal data class OperationRefWire(
    val contractId: String,
    val dispatchKey: String,
)

@Serializable
internal sealed interface OperationValueWire {
    @Serializable data object Null : OperationValueWire
    @Serializable data class BooleanValue(val value: Boolean) : OperationValueWire
    @Serializable data class SignedIntegerValue(val canonicalDecimal: String) : OperationValueWire
    @Serializable data class UnsignedIntegerValue(val canonicalDecimal: String) : OperationValueWire
    @Serializable data class DecimalValue(val canonicalDecimal: String) : OperationValueWire
    @Serializable data class StringValue(val value: String) : OperationValueWire
    @Serializable data class BytesValue(val value: ByteArray) : OperationValueWire
    @Serializable data class ListValue(val value: List<OperationValueWire>) : OperationValueWire
    @Serializable data class ObjectValue(val value: List<ObjectEntryWire>) : OperationValueWire
}

@Serializable
internal data class ObjectEntryWire(val key: String, val value: OperationValueWire)

@Serializable
internal sealed interface RunHostCommand {
    @Serializable data object Cancel : RunHostCommand
}

@Serializable
internal sealed interface WorkerEvent {
    @Serializable data class Started(val runId: String) : WorkerEvent
    @Serializable data class Terminal(val terminal: PluginRunTerminalWire) : WorkerEvent
}

@Serializable
internal data class PluginRunTerminalWire(
    val runId: String,
    val primaryOutcome: OperationOutcomeWire?,
    val facts: List<OperationFactWire>,
    val runtimeFailure: String?,
)

@Serializable
internal sealed interface OperationOutcomeWire {
    @Serializable data class Completed(val value: OperationValueWire, val effect: ExternalEffectStateWire) : OperationOutcomeWire
    @Serializable data class Refused(val code: String, val message: String) : OperationOutcomeWire
    @Serializable data class Failed(
        val code: String,
        val message: String,
        val effect: ExternalEffectStateWire,
    ) : OperationOutcomeWire
    @Serializable data class Cancelled(val effect: ExternalEffectStateWire) : OperationOutcomeWire
    @Serializable data class Unknown(
        val code: String,
        val message: String,
        val effect: ExternalEffectStateWire,
    ) : OperationOutcomeWire
}

@Serializable
internal data class OperationFactWire(
    val invocationSequence: Long,
    val ref: OperationRefWire,
    val terminal: OperationTerminalWire,
    val effect: ExternalEffectStateWire,
    val reasonCode: String?,
)

@Serializable internal enum class ExternalEffectStateWire { NONE, HELD, APPLIED, UNKNOWN }
@Serializable internal enum class OperationTerminalWire { COMPLETED, REFUSED, FAILED, CANCELLED, UNKNOWN }

internal object RunExecutionWireCodec {
    fun caller(value: ExactExtensionRef): OperationCallerWire = OperationCallerWire(
        value.plugin.coordinate.groupId,
        value.plugin.coordinate.pluginId,
        value.plugin.versionCode,
        value.plugin.target.platform.name,
        value.plugin.target.architecture.name,
        value.plugin.target.minimumPlatformVersion,
        value.moduleId,
        value.extensionPointId,
        value.extensionId,
    )

    fun caller(value: OperationCallerWire): ExactExtensionRef = ExactExtensionRef(
        org.lsposed.lsprivilege.plugin.host.PluginPackageIdentity(
            org.lsposed.lsprivilege.plugin.api.PluginCoordinate(value.groupId, value.pluginId), value.versionCode,
            org.lsposed.lsprivilege.plugin.core.TargetModel(
                org.lsposed.lsprivilege.plugin.core.PlatformModel.valueOf(value.platform),
                org.lsposed.lsprivilege.plugin.core.ArchitectureModel.valueOf(value.architecture), value.minimumPlatformVersion)),
        value.moduleId, value.extensionPointId, value.extensionId,
    )

    fun operationRef(value: OperationRef<*, *>): OperationRefWire = OperationRefWire(
        value.contractId,
        value.dispatchKey,
    )

    fun operationRef(value: OperationRefWire): OperationRef<Any, Any> = OperationRef(
        value.contractId,
        value.dispatchKey,
    )

    fun operationValue(value: OperationValue): OperationValueWire = when (value) {
        OperationValue.Null -> OperationValueWire.Null
        is OperationValue.BooleanValue -> OperationValueWire.BooleanValue(value.value)
        is OperationValue.SignedIntegerValue -> OperationValueWire.SignedIntegerValue(value.canonicalDecimal)
        is OperationValue.UnsignedIntegerValue -> OperationValueWire.UnsignedIntegerValue(value.canonicalDecimal)
        is OperationValue.DecimalValue -> OperationValueWire.DecimalValue(value.canonicalDecimal)
        is OperationValue.StringValue -> OperationValueWire.StringValue(value.value)
        is OperationValue.BytesValue -> OperationValueWire.BytesValue(value.value)
        is OperationValue.ListValue -> OperationValueWire.ListValue(value.value.map(::operationValue))
        is OperationValue.ObjectValue -> OperationValueWire.ObjectValue(
            value.value.map { (key, child) -> ObjectEntryWire(key, operationValue(child)) },
        )
    }

    fun operationValue(value: OperationValueWire): OperationValue = when (value) {
        OperationValueWire.Null -> OperationValue.Null
        is OperationValueWire.BooleanValue -> OperationValue.BooleanValue(value.value)
        is OperationValueWire.SignedIntegerValue -> OperationValue.SignedIntegerValue(value.canonicalDecimal)
        is OperationValueWire.UnsignedIntegerValue -> OperationValue.UnsignedIntegerValue(value.canonicalDecimal)
        is OperationValueWire.DecimalValue -> OperationValue.DecimalValue(value.canonicalDecimal)
        is OperationValueWire.StringValue -> OperationValue.StringValue(value.value)
        is OperationValueWire.BytesValue -> OperationValue.BytesValue(value.value)
        is OperationValueWire.ListValue -> OperationValue.ListValue(value.value.map(::operationValue))
        is OperationValueWire.ObjectValue -> {
            require(value.value.map(ObjectEntryWire::key).toSet().size == value.value.size) {
                "operation object wire keys must be unique"
            }
            OperationValue.ObjectValue(value.value.associate { it.key to operationValue(it.value) })
        }
    }

    fun terminal(value: PluginRunTerminal): PluginRunTerminalWire = PluginRunTerminalWire(
        value.runId,
        value.primaryOutcome?.let(::outcome),
        value.facts.map(::fact),
        value.runtimeFailure,
    )

    fun terminal(value: PluginRunTerminalWire): PluginRunTerminal = PluginRunTerminal(
        value.runId,
        value.primaryOutcome?.let(::outcome),
        value.facts.map(::fact),
        value.runtimeFailure,
    )

    private fun outcome(value: OperationOutcome<OperationValue>): OperationOutcomeWire = when (value) {
        is OperationOutcome.Completed -> OperationOutcomeWire.Completed(operationValue(value.value), effect(value.effect))
        is OperationOutcome.Refused -> OperationOutcomeWire.Refused(value.code, value.message)
        is OperationOutcome.Failed -> OperationOutcomeWire.Failed(value.code, value.message, effect(value.effect))
        is OperationOutcome.Cancelled -> OperationOutcomeWire.Cancelled(effect(value.effect))
        is OperationOutcome.Unknown -> OperationOutcomeWire.Unknown(value.code, value.message, effect(value.effect))
    }

    private fun outcome(value: OperationOutcomeWire): OperationOutcome<OperationValue> = when (value) {
        is OperationOutcomeWire.Completed -> OperationOutcome.Completed(operationValue(value.value), effect(value.effect))
        is OperationOutcomeWire.Refused -> OperationOutcome.Refused(value.code, value.message)
        is OperationOutcomeWire.Failed -> OperationOutcome.Failed(value.code, value.message, effect(value.effect))
        is OperationOutcomeWire.Cancelled -> OperationOutcome.Cancelled(effect(value.effect))
        is OperationOutcomeWire.Unknown -> OperationOutcome.Unknown(value.code, value.message, effect(value.effect))
    }

    private fun fact(value: OperationFact): OperationFactWire = OperationFactWire(
        value.invocationId.sequence,
        operationRef(value.ref),
        OperationTerminalWire.valueOf(value.terminal.name),
        effect(value.effect),
        value.reasonCode,
    )

    private fun fact(value: OperationFactWire): OperationFact = OperationFact(
        OperationInvocationId(value.invocationSequence),
        operationRef(value.ref),
        OperationTerminal.valueOf(value.terminal.name),
        effect(value.effect),
        value.reasonCode,
    )

    private fun effect(value: ExternalEffectState): ExternalEffectStateWire = ExternalEffectStateWire.valueOf(value.name)
    private fun effect(value: ExternalEffectStateWire): ExternalEffectState = ExternalEffectState.valueOf(value.name)
}
