package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.AttackDefinition
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext

/** A harmless second definition for checking Host selection and page ownership. */
@Contribution(id = "diagnose.ui-lifecycle")
class DiagnoseUiLifecycleDefinition(private val pluginContext: PluginContext) : AttackDefinition<Unit> {
    override val id = "diagnose.ui-lifecycle"
    override val name: String
        get() = DiagnoseInfo.text(pluginContext, "lifecycleBackendName") ?: "UI lifecycle"
    override val description: String
        get() = DiagnoseInfo.text(pluginContext, "lifecycleBackendDescription") ?: "Check backend selection and page lifecycle."
    override fun open(context: PluginContext) = DiagnoseUiLifecycleSession()
}
