package org.lsposed.lsprivilege.firstparty.diagnose

import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.ui.AttackUiProfile
import org.lsposed.lsprivilege.plugin.ui.AttackUiScope

@Contribution(id = "diagnose.ui-lifecycle.profile", name = "Lifecycle options", description = "Prepare the page lifecycle check.")
class DiagnoseUiLifecycleProfile(private val pluginContext: PluginContext) : AttackUiProfile<Unit> {
    override val attackId = "diagnose.ui-lifecycle"
    override val name get() = DiagnoseInfo.text(pluginContext, "lifecycleProfileName") ?: "Lifecycle options"
    override val description get() = DiagnoseInfo.text(pluginContext, "lifecycleProfileDescription") ?: "Prepare the page lifecycle check."

    @Composable
    override fun Preparation(scope: AttackUiScope<Unit>) {
        Button(
            modifier = Modifier.testTag("diagnose.ui-lifecycle.configure"),
            onClick = { (scope.session as DiagnoseUiLifecycleSession).configure() },
        ) { Text("Prepare UI lifecycle check") }
    }

    @Composable
    override fun Runtime(scope: AttackUiScope<Unit>) {
        Text(
            scope.infrastructureFailure?.message ?: if (scope.outcome != null) "Finished" else "Running",
            modifier = Modifier.testTag("diagnose.ui-lifecycle.result"),
        )
    }
}
