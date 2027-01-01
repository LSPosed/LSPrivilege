package org.lsposed.lsprivilege.plugin.api.host.extensionpoint

import org.lsposed.lsprivilege.plugin.api.AttackSession
import org.lsposed.lsprivilege.plugin.api.AttackUiScope
import org.lsposed.lsprivilege.plugin.api.ExtensionCardinality
import org.lsposed.lsprivilege.plugin.api.ExtensionPoint
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.ProviderDefinition

@ExtensionPoint(id = "lsprivilege.attack", cardinality = ExtensionCardinality.MULTIPLE)
interface AttackDefinition<R> {
    val id: String
    /** Localized backend name, read from an already constructed definition. */
    val name: String
    /** Localized description supplied by this backend. */
    val description: String
    /** Named provider points the Host exposes for this Attack activation. */
    val providerPoints: List<ExtensionPointName<ProviderDefinition<*>>> get() = emptyList()
    @androidx.compose.runtime.Composable
    fun Content(scope: AttackUiScope<R>) {}
    fun open(context: PluginContext): AttackSession<R>
}
