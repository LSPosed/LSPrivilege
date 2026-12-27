package org.lsposed.lsprivilege.plugin.api

data class OperationRef<Q : Any, R : Any>(
    val contractId: String,
    val dispatchKey: String,
) {
    init {
        ApiValidation.manifestId(contractId, "contractId")
        ApiValidation.stableCode(dispatchKey, "dispatchKey")
    }
}

/** Resolves the implementation selected for the current caller and isolation domain. */
interface Operations {
    fun <T : Any> resolve(contract: Class<T>): T

    /** Returns null only when the frozen selection has no candidate; binding and construction failures propagate. */
    fun <T : Any> resolveOrNull(contract: Class<T>): T?
}

inline fun <reified T : Any> Operations.resolve(): T = resolve(T::class.java)

inline fun <reified T : Any> Operations.resolveOrNull(): T? = resolveOrNull(T::class.java)

/** Host route installed into a caller/domain-scoped Operations instance. */
interface GeneratedOperationRoute {
    suspend fun invoke(ref: OperationRef<*, *>, arguments: List<Any?>): Any?

    fun invokeBlocking(ref: OperationRef<*, *>, arguments: List<Any?>): Any?
}

data class PluginTypeId(
    val coordinate: PluginCoordinate,
    val moduleId: String,
    val className: String,
) {
    init {
        ApiValidation.manifestId(moduleId, "moduleId")
        ApiValidation.jvmClassName(className, "className")
    }
}

enum class ExecutionDomain {
    APP_UID,
    SHIZUKU_SHELL,
}
