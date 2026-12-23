package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.host.PackageExtensionRef as ExactExtensionRef
import java.util.LinkedHashSet

/** Host-owned per-activation operation selections. The activation domain is supplied by the run. */
internal class OperationBindingPlan(
    selections: Collection<OperationBindingSelection> = emptyList(),
    domainEnabledInstallations: Collection<PluginPackageIdentity> = emptyList(),
    extensionSelections: Collection<ExtensionBindingSelection> = emptyList(),
) {
    val selections: List<OperationBindingSelection> = java.util.List.copyOf(selections)
    val domainEnabledInstallations: Set<PluginPackageIdentity> =
        java.util.Collections.unmodifiableSet(LinkedHashSet(domainEnabledInstallations))
    val extensionSelections: List<ExtensionBindingSelection> = java.util.List.copyOf(extensionSelections)
    private val extensionsByKey = this.extensionSelections.associateBy { it.caller to it.extensionPointId }.also {
        require(it.size == this.extensionSelections.size) {
            "extension binding plan contains duplicate caller/point selections"
        }
    }
    private val byKey = this.selections.associateBy { it.caller to it.contractId }.also {
        require(it.size == this.selections.size) { "operation binding plan contains duplicate caller/contract selections" }
    }

    fun selected(caller: ExactExtensionRef, contractId: String): ExactExtensionRef? =
        byKey[caller to contractId]?.implementation

    fun isEnabled(identity: PluginPackageIdentity, @Suppress("UNUSED_PARAMETER") caller: ExactExtensionRef): Boolean =
        identity in domainEnabledInstallations

    fun requireDomainEnabledSelections() {
        selections.forEach { selection ->
            require(selection.caller.plugin.toPackageIdentity() in domainEnabledInstallations) {
                "operation binding caller is not enabled in this domain: ${selection.caller}"
            }
            require(selection.implementation.plugin.toPackageIdentity() in domainEnabledInstallations) {
                "operation binding implementation is not enabled in this domain: ${selection.implementation}"
            }
        }
        extensionSelections.forEach { selection ->
            require(selection.caller.plugin.toPackageIdentity() in domainEnabledInstallations) {
                "extension binding caller is not enabled in this domain: ${selection.caller}"
            }
            require(selection.contributions.all { it.plugin.toPackageIdentity() in domainEnabledInstallations }) {
                "extension binding contribution is not enabled in this domain: ${selection.extensionPointId}"
            }
        }
    }

    fun selectedExtensions(caller: ExactExtensionRef, extensionPointId: String): List<ExactExtensionRef>? =
        extensionsByKey[caller to extensionPointId]?.contributions

    fun includingDomainInstallation(identity: PluginPackageIdentity): OperationBindingPlan =
        if (identity in domainEnabledInstallations) this else OperationBindingPlan(
            selections = selections,
            domainEnabledInstallations = domainEnabledInstallations + identity,
            extensionSelections = extensionSelections,
        )

    override fun equals(other: Any?): Boolean =
        other is OperationBindingPlan && selections.toSet() == other.selections.toSet() &&
            domainEnabledInstallations == other.domainEnabledInstallations &&
            extensionSelections.toSet() == other.extensionSelections.toSet()

    override fun hashCode(): Int = arrayOf(
        selections.toSet(), domainEnabledInstallations, extensionSelections.toSet(),
    ).contentHashCode()

    companion object {
        val EMPTY = OperationBindingPlan()
    }
}

internal data class ExtensionBindingSelection(
    val caller: ExactExtensionRef,
    val extensionPointId: String,
    val contributions: List<ExactExtensionRef>,
) {
    init {
        require(extensionPointId.isNotBlank()) { "extension binding point id must not be blank" }
        require(contributions.distinct().size == contributions.size) {
            "extension binding contains duplicate contributions"
        }
    }
}

internal data class OperationBindingSelection(
    val caller: ExactExtensionRef,
    val contractId: String,
    val implementation: ExactExtensionRef,
) {
    init {
        require(contractId.isNotBlank()) { "operation binding contract id must not be blank" }
    }
}

internal data class ActivatedOperationBindingKey(
    val domain: OperationActivationDomain,
    val caller: ExactExtensionRef,
    val contractId: String,
)

internal data class OperationBindingCandidate<T>(
    val identity: ExactExtensionRef,
    val contractId: String,
    val shape: String,
    val value: T,
)

internal fun <T> resolveOperationBinding(
    domain: OperationActivationDomain,
    caller: ExactExtensionRef,
    contractId: String,
    candidates: List<OperationBindingCandidate<T>>,
    plan: OperationBindingPlan,
): OperationBindingCandidate<T> {
    require(candidates.isNotEmpty()) { "operation contract is not admitted: $contractId" }
    require(candidates.all { it.contractId == contractId }) {
        "operation binding candidates contain another contract id"
    }
    require(candidates.map { it.shape }.toSet().size == 1) {
        "operation activation conflict for $contractId in $domain: candidates have different contract shapes"
    }
    val requested = plan.selected(caller, contractId)
    return when {
        requested != null -> candidates.singleOrNull { it.identity == requested }
            ?: error("operation binding for $contractId selects an unavailable contribution")
        candidates.size == 1 -> candidates.single()
        else -> error("operation activation conflict for $contractId in $domain: caller has multiple implementations")
    }
}
