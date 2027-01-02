package org.lsposed.lsprivilege.core.runhost

import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptExecutionPlan
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptFinishExecution
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptFinishKind
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptFinishSeverity
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptPayloadAcceptance
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptPayloadExecution
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.RootScriptPayloadKind

/** Product Payload and Finish inputs used by root-script preview and plan materialization. */
data class ProductRootScriptPlanInput(
    val payloadItems: List<ProductPayloadItem>,
    val finishItems: List<ProductFinishItem>,
)

data class ProductPayloadItem(
    val itemId: String,
    val kind: ProductPayloadKind,
    val required: Boolean,
    val artifactId: String?,
    val args: List<String>,
    val acceptance: ProductPayloadAcceptance,
)

data class ProductFinishItem(
    val itemId: String,
    val kind: ProductFinishKind,
    val severity: ProductFinishSeverity,
    val alwaysRun: Boolean,
    val artifactId: String?,
    val args: List<String>,
)

enum class ProductPayloadKind { COMMAND, SCRIPT, ROOT_MANAGER, LKM, DETACHED_PROCESS }
enum class ProductPayloadAcceptance { EXIT_ZERO, DAEMON_ACK, MODULE_PRESENT, TAKEOVER_ACK }
enum class ProductFinishKind { COMMAND, SCRIPT, REBOOT }
enum class ProductFinishSeverity { NORMAL, SAFETY_CRITICAL }

/** Pure mapper from one product plan input and staged catalog to the normalized root-script plan. */
class ProductRootScriptPlanMapper {
    /**
     * Maps and validates the sole root-script execution plan.
     *
     * @param identity Exact accepted run identity.
     * @param request Product Payload and Finish data for root-script preview.
     * @param artifacts Host-published staged catalog keyed by logical id.
     * @return Validated normalized Payload and Finish plan.
     */
    fun map(
        identity: RunHostIdentity,
        request: ProductRootScriptPlanInput,
        artifacts: Map<String, String>,
    ): RootScriptExecutionPlan = RootScriptExecutionPlan(
        runId = identity.runId,
        generation = identity.generation,
        payload = request.payloadItems.map { item -> item.toExecution(artifacts) },
        finish = request.finishItems.map { item -> item.toExecution(artifacts) },
        retainedArtifacts = emptyList(),
    ).also(RootScriptExecutionPlan::validate)

    /** Maps one validated Payload request to a fully resolved execution operation. */
    private fun ProductPayloadItem.toExecution(
        artifacts: Map<String, String>,
    ): RootScriptPayloadExecution {
        val artifact = artifactId?.let { logicalId ->
            requireNotNull(artifacts[logicalId]) { "Payload artifact was not staged" }
        }
        return RootScriptPayloadExecution(
            itemId = itemId,
            kind = when (kind) {
                ProductPayloadKind.COMMAND -> RootScriptPayloadKind.COMMAND
                ProductPayloadKind.SCRIPT -> RootScriptPayloadKind.SCRIPT
                ProductPayloadKind.ROOT_MANAGER -> RootScriptPayloadKind.ROOT_MANAGER
                ProductPayloadKind.LKM -> RootScriptPayloadKind.LKM
                ProductPayloadKind.DETACHED_PROCESS -> RootScriptPayloadKind.DETACHED_PROCESS
            },
            required = required,
            stagedPath = artifact,
            args = args.toList(),
            acceptance = when (acceptance) {
                ProductPayloadAcceptance.EXIT_ZERO -> RootScriptPayloadAcceptance.EXIT_ZERO
                ProductPayloadAcceptance.DAEMON_ACK -> RootScriptPayloadAcceptance.DAEMON_ACK
                ProductPayloadAcceptance.MODULE_PRESENT -> RootScriptPayloadAcceptance.MODULE_PRESENT
                ProductPayloadAcceptance.TAKEOVER_ACK -> RootScriptPayloadAcceptance.TAKEOVER_ACK
            },
        )
    }

    /** Maps one validated Finish request to a fully resolved execution operation. */
    private fun ProductFinishItem.toExecution(
        artifacts: Map<String, String>,
    ): RootScriptFinishExecution {
        val artifact = artifactId?.let { logicalId ->
            requireNotNull(artifacts[logicalId]) { "Finish artifact was not staged" }
        }
        return RootScriptFinishExecution(
            itemId = itemId,
            kind = when (kind) {
                ProductFinishKind.COMMAND -> RootScriptFinishKind.COMMAND
                ProductFinishKind.SCRIPT -> RootScriptFinishKind.SCRIPT
                ProductFinishKind.REBOOT -> RootScriptFinishKind.REBOOT
            },
            severity = when (severity) {
                ProductFinishSeverity.NORMAL -> RootScriptFinishSeverity.NORMAL
                ProductFinishSeverity.SAFETY_CRITICAL -> RootScriptFinishSeverity.SAFETY_CRITICAL
            },
            alwaysRun = alwaysRun,
            stagedPath = artifact,
            args = args.toList(),
        )
    }
}
