package org.lsposed.lsprivilege.plugin.api

/** Optional plugin-authored display values. The framework supplies the exact PluginContext. */
interface PluginInfo {
    fun displayName(context: PluginContext): String? = null
    fun description(context: PluginContext): String? = null
    /** Resource id declared by the package and owned by this implementation's exact module. */
    fun icon(context: PluginContext): String? = null
}
