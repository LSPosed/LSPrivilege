package org.lsposed.lsprivilege.plugin.api

/** Optional plugin-authored display values from its module's captured PluginEnv. */
interface PluginInfo {
    fun displayName(): String? = null
    fun description(): String? = null
    /** Resource id declared by the package and owned by this implementation's exact module. */
    fun icon(): String? = null
}
