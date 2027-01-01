package org.lsposed.lsprivilege.plugin.api.host.extensionpoint

import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.ResourceType

interface ProviderDefinition<T : Any> {
    val id: String
    val resourceType: ResourceType<T>
    fun open(context: PluginContext): ResourceProvider<T>
}
