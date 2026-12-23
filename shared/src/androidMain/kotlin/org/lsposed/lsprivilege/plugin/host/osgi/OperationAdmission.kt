package org.lsposed.lsprivilege.plugin.host.osgi

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.withContext
import org.lsposed.lsprivilege.plugin.api.internal.OperationCallGate

/** Session admission only. This token never changes the component's caller or PluginContext. */
internal class OperationAdmission : OperationCallGate {
    private class Permit(var users: Int = 0)
    private val current = ThreadLocal<Permit?>()
    private var accepting = true
    private var inFlight = 0
    private val drained = CompletableDeferred<Unit>()

    @Synchronized private fun enter(): Permit {
        val inherited = current.get()?.takeIf { it.users > 0 }
        check(accepting || inherited != null) { "Operation admission is closed" }
        val permit = inherited ?: Permit()
        permit.users++
        inFlight++
        return permit
    }

    @Synchronized private fun leave(permit: Permit) {
        permit.users--
        inFlight--
        if (!accepting && inFlight == 0) drained.complete(Unit)
    }

    override fun enterBlocking(): AutoCloseable {
        val previous = current.get()
        val permit = enter()
        current.set(permit)
        return AutoCloseable {
            current.set(previous)
            leave(permit)
        }
    }

    override fun <R> blocking(call: () -> R): R = enterBlocking().use { call() }

    override suspend fun <R> suspending(call: suspend () -> R): R {
        val permit = enter()
        try { return withContext(current.asContextElement(permit)) { call() } }
        finally { leave(permit) }
    }

    @Synchronized fun closeAdmission() {
        accepting = false
        if (inFlight == 0) drained.complete(Unit)
    }

    suspend fun awaitDrained() {
        synchronized(this) { check(!accepting) { "Close admission before waiting for completion" } }
        drained.await()
    }
}
