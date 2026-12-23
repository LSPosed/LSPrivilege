package org.lsposed.lsprivilege.plugin.host.osgi

import org.lsposed.lsprivilege.plugin.api.Operations
import org.osgi.framework.BundleContext
import org.osgi.framework.ServiceReference

/** Exact selected DS services. SCR constructs the assignable generated subclass, not this resolver. */
internal class OsgiOperations(
    private val context: BundleContext,
    selected: Map<Class<*>, ServiceReference<*>>,
    private val admission: OperationAdmission,
) : Operations, AutoCloseable {
    private val selected = selected.toMap()
    private val borrowed = ArrayList<ServiceReference<*>>()
    private var closed = false

    override fun <T : Any> resolve(contract: Class<T>): T = admission.blocking {
        synchronized(this) {
            check(!closed) { "Operation service uses are closed" }
            val reference = checkNotNull(selected[contract]) { "No selected Operation for ${contract.name}" }
            val instance = checkNotNull(context.getService(reference)) { "Selected Operation is unavailable: $reference" }
            borrowed += reference
            check(contract.isInstance(instance)) { "Selected Operation is not assignable to ${contract.name}" }
            contract.cast(instance)
        }
    }

    /** Execution owner calls after admission is closed and all admitted work has drained. */
    @Synchronized override fun close() {
        if (closed) return
        closed = true
        borrowed.asReversed().forEach { context.ungetService(it) }
        borrowed.clear()
    }
}
