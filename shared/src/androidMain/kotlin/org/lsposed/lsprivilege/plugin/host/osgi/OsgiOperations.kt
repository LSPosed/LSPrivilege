package org.lsposed.lsprivilege.plugin.host.osgi

import org.lsposed.lsprivilege.plugin.api.Operations
import org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph

/** Exact selection only; the caller's private Koin graph creates ordinary objects. */
internal class OsgiOperations(
    private val graph: () -> CallerDefinitionGraph,
    selected: Map<Class<*>, String>,
    diagnostics: Map<String, StandardBindingDiagnostic> = emptyMap(),
) : Operations {
    private val selected = selected.toMap()
    private val diagnostics = diagnostics.toMap()

    override fun <T : Any> resolve(contract: Class<T>): T {
        check(diagnostics[contract.name] == null) { diagnostics.getValue(contract.name).toString() }
        val key = checkNotNull(selected[contract]) { "MissingOperation: no frozen selection for ${contract.name}" }
        val instance = graph().get(key)
        check(contract.isInstance(instance)) { "Selected Operation is not assignable to ${contract.name}" }
        return checkNotNull(contract.cast(instance))
    }
}
