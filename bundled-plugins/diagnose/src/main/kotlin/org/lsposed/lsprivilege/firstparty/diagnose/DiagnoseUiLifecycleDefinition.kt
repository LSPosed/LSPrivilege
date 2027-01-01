package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.AttackDefinition
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext

/** A harmless second definition for checking Host selection and page ownership. */
@Contribution(id = "diagnose.ui-lifecycle", name = "UI lifecycle", description = "Check backend selection and page lifecycle.")
class DiagnoseUiLifecycleDefinition(private val pluginContext: PluginContext) : AttackDefinition<Unit> {
    init {
        // Opt-in observation for the real Diagnose Host test; normal use records nothing.
        System.getProperties().computeIfPresent("lsprivilege.diagnose.backend.constructed") { _, value ->
            (value.toString().toInt() + 1).toString()
        }
    }
    override val id = "diagnose.ui-lifecycle"
    override val name: String
        get() {
            when (System.getProperty("lsprivilege.diagnose.backend.nameFailure")) {
                "exception" -> {
                    System.setProperty("lsprivilege.diagnose.backend.observedFailure", "exception")
                    error("Diagnose display getter failure")
                }
                "linkage" -> {
                    System.setProperty("lsprivilege.diagnose.backend.observedFailure", "linkage")
                    throw AbstractMethodError("Diagnose missing name getter")
                }
            }
            return DiagnoseInfo.text(pluginContext, "lifecycleBackendName") ?: "UI lifecycle"
        }
    override val description: String
        get() = DiagnoseInfo.text(pluginContext, "lifecycleBackendDescription") ?: "Check backend selection and page lifecycle."
    override fun open(context: PluginContext): DiagnoseUiLifecycleSession {
        System.getProperties().computeIfPresent("lsprivilege.diagnose.backend.opened") { _, value ->
            (value.toString().toInt() + 1).toString()
        }
        return DiagnoseUiLifecycleSession()
    }
}
