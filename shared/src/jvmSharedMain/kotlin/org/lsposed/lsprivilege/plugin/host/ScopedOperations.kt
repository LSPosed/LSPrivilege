package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.Operations

/** Resolves a frozen caller selection. Products belong to the caller, never this view. */
internal class ScopedOperations(
    factories: Map<Class<*>, () -> Any>,
    diagnostics: Map<String, StandardBindingDiagnostic> = emptyMap(),
) : Operations {
    private val factories = factories.toMap()
    private val diagnostics = diagnostics.toMap()

    override fun <T : Any> resolve(contract: Class<T>): T {
        val create = factories[contract] ?: error(
            diagnostics[contract.name]?.toString() ?: "No frozen Operation for ${contract.name}",
        )
        return contract.cast(create())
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
