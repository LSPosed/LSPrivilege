package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.Operations

/** Resolves a frozen caller selection. Products belong to the caller, never this view. */
internal class ScopedOperations(
    factories: Map<Class<*>, () -> Any>,
    diagnostics: Map<String, StandardBindingDiagnostic> = emptyMap(),
    missingContracts: Set<Class<*>> = emptySet(),
) : Operations {
    private val factories = factories.toMap()
    private val diagnostics = diagnostics.toMap()
    private val missingContracts = missingContracts.toSet()

    override fun <T : Any> resolve(contract: Class<T>): T = resolveOrNull(contract) ?: error(
        diagnostics[contract.name]?.toString() ?: "No frozen Operation for ${contract.name}",
    )

    override fun <T : Any> resolveOrNull(contract: Class<T>): T? {
        factories[contract]?.let { create -> return contract.cast(create()) }
        diagnostics[contract.name]?.let { diagnostic ->
            check(diagnostic.code == "MissingOperation") { diagnostic.toString() }
            if (contract in missingContracts) return null
        }
        error("ClassSpaceMismatch: No frozen Operation contract for the supplied Class: ${contract.name}")
    }
}

/** Host-owned identity for one attack-root activation in an isolation domain. */
internal data class OperationActivationDomain(
    val attackRoot: ExactExtensionRef,
    val hostDomainId: String,
) {
    init {
        require(hostDomainId.isNotBlank()) { "Host operation domain id must not be blank" }
    }
}
