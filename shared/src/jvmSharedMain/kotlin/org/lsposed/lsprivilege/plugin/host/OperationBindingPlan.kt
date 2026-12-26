package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import java.util.LinkedHashSet

/** Host-owned per-activation operation selections. The activation domain is supplied by the run. */
internal class OperationBindingPlan(
    selections: Collection<OperationBindingSelection> = emptyList(),
    domainEnabledInstallations: Collection<InstalledFeatureIdentity> = emptyList(),
    extensionSelections: Collection<ExtensionBindingSelection> = emptyList(),
) {
    val selections: List<OperationBindingSelection> = java.util.List.copyOf(selections)
    val domainEnabledInstallations: Set<InstalledFeatureIdentity> =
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

    fun isEnabled(identity: InstalledFeatureIdentity, @Suppress("UNUSED_PARAMETER") caller: ExactExtensionRef): Boolean =
        identity in domainEnabledInstallations

    fun requireDomainEnabledSelections() {
        selections.forEach { selection ->
            require(selection.caller.module.plugin.toFeatureInstallation() in domainEnabledInstallations) {
                "operation binding caller is not enabled in this domain: ${selection.caller}"
            }
            require(selection.implementation.module.plugin.toFeatureInstallation() in domainEnabledInstallations) {
                "operation binding implementation is not enabled in this domain: ${selection.implementation}"
            }
        }
        extensionSelections.forEach { selection ->
            require(selection.caller.module.plugin.toFeatureInstallation() in domainEnabledInstallations) {
                "extension binding caller is not enabled in this domain: ${selection.caller}"
            }
            require(selection.contributions.all { it.module.plugin.toFeatureInstallation() in domainEnabledInstallations }) {
                "extension binding contribution is not enabled in this domain: ${selection.extensionPointId}"
            }
        }
    }

    fun selectedExtensions(caller: ExactExtensionRef, extensionPointId: String): List<ExactExtensionRef>? =
        extensionsByKey[caller to extensionPointId]?.contributions

    fun includingDomainInstallation(identity: InstalledFeatureIdentity): OperationBindingPlan =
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
