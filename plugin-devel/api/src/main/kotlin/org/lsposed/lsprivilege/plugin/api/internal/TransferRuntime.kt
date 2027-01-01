package org.lsposed.lsprivilege.plugin.api.internal

import org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure

/** Shared ABI used by the SDK's generated member entry branch. */
object TransferRuntime {
    interface Environment {
        val isWorker: Boolean
        suspend fun invoke(receiver: Any, owner: Class<*>, name: String, descriptor: String,
            arguments: Array<Any?>): Any?
    }

    @JvmStatic
    fun isRemote(receiver: Any): Boolean =
        (receiver.javaClass.classLoader as? Environment)?.isWorker == true

    @JvmStatic
    suspend fun invoke(receiver: Any, owner: Class<*>, name: String, descriptor: String,
        arguments: Array<Any?>): Any? =
        ((receiver.javaClass.classLoader as? Environment)?.takeIf { it.isWorker }
            ?: throw RunInfrastructureFailure("ContainerCallbackEnvironmentMissing"))
            .invoke(receiver, owner, name, descriptor, arguments)
}
