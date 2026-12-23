package org.lsposed.lsprivilege.plugin.host.osgi

import org.lsposed.lsprivilege.plugin.api.Operations
import org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph

/** Exact selection only; the caller's private Koin graph creates ordinary objects. */
internal class OsgiOperations(
    private val graph: () -> CallerDefinitionGraph,
    selected: Map<Class<*>, String>,
) : Operations {
    private val selected = selected.toMap()

    override fun <T : Any> resolve(contract: Class<T>): T {
        val key = checkNotNull(selected[contract]) { "No selected Operation for ${contract.name}" }
        val instance = graph().get(key)
        check(contract.isInstance(instance)) { "Selected Operation is not assignable to ${contract.name}" }
        return checkNotNull(contract.cast(instance))
    }
}
