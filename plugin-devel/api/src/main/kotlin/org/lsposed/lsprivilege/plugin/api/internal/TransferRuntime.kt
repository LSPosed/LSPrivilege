package org.lsposed.lsprivilege.plugin.api.internal

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.Continuation
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/** Shared ABI used by the SDK's generated member entry branch. */
object TransferRuntime {
    class Element(val invoke: suspend (Any, Class<*>, String, String, Array<Any?>) -> Any?) :
        AbstractCoroutineContextElement(Key)

    object Key : CoroutineContext.Key<Element>

    @JvmStatic
    fun isRemote(completion: Continuation<*>): Boolean = completion.context[Key] != null

    @JvmStatic
    suspend fun invoke(receiver: Any, owner: Class<*>, name: String, descriptor: String,
        arguments: Array<Any?>): Any? =
        requireNotNull(coroutineContext[Key]) { "Transfer execution context is missing" }
            .invoke(receiver, owner, name, descriptor, arguments)
}
