package org.lsposed.lsprivilege.plugin.api

/** Resolves the implementation selected for the current caller and isolation domain. */
interface Operations {
    fun <T : Any> resolve(contract: Class<T>): T

    /** Returns null only when the frozen selection has no candidate; binding and construction failures propagate. */
    fun <T : Any> resolveOrNull(contract: Class<T>): T?
}

inline fun <reified T : Any> Operations.resolve(): T = resolve(T::class.java)

inline fun <reified T : Any> Operations.resolveOrNull(): T? = resolveOrNull(T::class.java)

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
