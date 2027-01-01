package org.lsposed.lsprivilege.firstparty.diagnose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackUiScope
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackPhase
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackDefinition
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
        return DiagnoseUiLifecycleSession(context)
    }
    @Composable override fun Content(scope: AttackUiScope<Unit>) {
        val phase = scope.phase.collectAsState().value
        if (phase == AttackPhase.Idle) Preparation(scope) else Runtime(scope)
    }

    @Composable
    private fun Preparation(scope: AttackUiScope<Unit>) {
        Button(
            modifier = Modifier.testTag("diagnose.ui-lifecycle.configure"),
            onClick = { (scope.session as DiagnoseUiLifecycleSession).configure() },
        ) { Text("Prepare UI lifecycle check") }
    }

    @Composable
    private fun Runtime(scope: AttackUiScope<Unit>) {
        Text(
            scope.infrastructureFailure?.message ?: if (scope.outcome != null) "Finished" else "Running",
            modifier = Modifier.testTag("diagnose.ui-lifecycle.result"),
        )
    }
}
