package org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack

import androidx.compose.runtime.Composable
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.ProviderDefinition
import org.lsposed.lsprivilege.plugin.api.*

@ExtensionPoint(id = "lsprivilege.attack", cardinality = ExtensionCardinality.MULTIPLE)
interface AttackDefinition<R> {
    val id: String

    /** Localized backend name, read from an already constructed definition. */
    val name: String

    /** Localized description supplied by this backend. */
    val description: String

    /** Named provider points the Host exposes for this Attack activation. */
    val providerPoints: List<ExtensionPointName<ProviderDefinition<*>>> get() = emptyList()

    @Composable
    fun Content(scope: AttackUiScope<R>) {
    }

    fun open(context: PluginContext): AttackSession<R>
}
