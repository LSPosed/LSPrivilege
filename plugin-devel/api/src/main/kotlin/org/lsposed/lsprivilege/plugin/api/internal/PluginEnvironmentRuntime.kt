package org.lsposed.lsprivilege.plugin.api.internal

import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginModule

/** Implemented by the defining module loader, before plugin code can run. */
interface PluginEnvironmentRuntime {
    val pluginContext: PluginContext
    val pluginModule: PluginModule
}

@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
annotation class PluginEnvironmentEntry(val moduleId: String)
