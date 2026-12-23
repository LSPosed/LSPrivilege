package org.lsposed.lsprivilege.plugin.api.internal

/** Execution-owner admission SPI. Implementations hold permits until actual body completion.
 * Accepted nested chains retain their permit while new roots are rejected during close.
 * The gate never changes a component's caller/context identity.
 */
interface OperationCallGate {
    /** Blocking bytecode entry; closing the returned permit restores the enclosing chain. */
    fun enterBlocking(): AutoCloseable
    fun <R> blocking(call: () -> R): R
    suspend fun <R> suspending(call: suspend () -> R): R
}

/** Implemented only by the generated business subclass; ordinary base instances have no gate. */
interface OperationGateCarrier {
    fun __lsprivilegeOperationGate(): OperationCallGate
}
