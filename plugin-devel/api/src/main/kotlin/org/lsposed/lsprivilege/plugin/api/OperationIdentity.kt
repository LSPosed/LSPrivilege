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

/** Generated contract registration consumed by the Host resolver. Plugin authors do not implement it. */
interface GeneratedOperationContract<T : Any> {
    val contractClass: Class<T>
    val contractId: String
    val shape: String
    val transportAdapter: OperationRequestEncoder? get() = null
    val localDispatcher: GeneratedOperationLocalDispatcher
    fun createProxy(route: GeneratedOperationRoute): T
}

/** Generated direct invocation path. Values stay typed and local to the current process. */
interface GeneratedOperationLocalDispatcher {
    fun invokeBlocking(ref: OperationRef<*, *>, target: Any, arguments: List<Any?>): Any?

    suspend fun invoke(ref: OperationRef<*, *>, target: Any, arguments: List<Any?>): Any?
}

/** Generated binding from an Operation contract to its declared implementation or factory. */
interface GeneratedOperationContribution<T : Any> : GeneratedOperationContract<T> {
    val contributionId: String
    fun create(context: PluginContext): T
}

/** Aggregates the generated contracts in one compiled plugin module. */
interface GeneratedOperationModule {
    fun contracts(): List<GeneratedOperationContract<*>>
    fun contributions(): List<GeneratedOperationContribution<*>>
}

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
