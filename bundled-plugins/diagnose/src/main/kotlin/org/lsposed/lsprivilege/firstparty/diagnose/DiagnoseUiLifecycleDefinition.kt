package org.lsposed.lsprivilege.firstparty.diagnose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackInputException
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackStatus
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackStatusKind
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackDefinition
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.Transfer
import org.lsposed.lsprivilege.plugin.api.NoTransfer

/** A harmless second definition for checking Host selection and page ownership. */
@Contribution(id = "diagnose.ui-lifecycle", name = "UI lifecycle", description = "Check backend selection and page lifecycle.")
class DiagnoseUiLifecycleDefinition(private val pluginContext: PluginContext) : AttackDefinition<Unit, Unit> {
    init {
        System.getProperties().computeIfPresent("lsprivilege.diagnose.backend.constructed") { _, value ->
            (value.toString().toInt() + 1).toString()
        }
    }
    override val id = "diagnose.ui-lifecycle"
    override val name: String
        @Composable get() = when (System.getProperty("lsprivilege.diagnose.backend.nameFailure")) {
            "blank" -> ""
            else -> DiagnoseInfo.localizedText(pluginContext, "lifecycleBackendName") ?: "UI lifecycle"
        }
    override val description: String
        @Composable get() = DiagnoseInfo.localizedText(pluginContext, "lifecycleBackendDescription") ?: "Check backend selection and page lifecycle."
    @field:NoTransfer override val status = MutableStateFlow(AttackStatus(
        AttackStatusKind.Unavailable,
        title = DiagnoseInfo.text(pluginContext, "lifecycleNeedsConfiguration") ?: "Configure the lifecycle check",
    ))
    @field:NoTransfer val finished = mutableStateOf(false)
    var parameterReads = 0
        private set
    var parameterThread = ""
        private set
    var workerPid = 0
        private set
    var callbackPid = 0
        private set
    var callbackThread = ""
        private set
    val appPid = diagnoseProcessId()

    fun configure() {
        status.value = AttackStatus(
            AttackStatusKind.Available,
            title = DiagnoseInfo.text(pluginContext, "lifecycleReady") ?: "Lifecycle check ready",
        )
    }

    override val executeParam: Unit
        get() {
            parameterReads++
            parameterThread = Thread.currentThread().name
            if (status.value.kind != AttackStatusKind.Available) throw AttackInputException("Configure the UI lifecycle check first")
            return Unit
        }

    @Composable override fun ConfigurationContent() {
        Button(modifier = Modifier.testTag("diagnose.ui-lifecycle.configure"), onClick = ::configure) {
            Text("Prepare UI lifecycle check")
        }
    }

    @Composable override fun Content() {
        Text(if (finished.value) "Finished" else "Running", modifier = Modifier.testTag("diagnose.ui-lifecycle.result"))
    }

    override suspend fun execute(param: Unit) {
        val pid = diagnoseProcessId()
        check(pid != appPid) { "Attack must execute in the Container worker" }
        check(javaClass.getDeclaredField("finished").get(this) == null) { "NoTransfer UI state reached the worker" }
        delay(3_000)
        complete(pid)
    }

    @Transfer
    suspend fun complete(pid: Int) {
        workerPid = pid
        callbackPid = diagnoseProcessId()
        callbackThread = Thread.currentThread().name
        finished.value = true
    }
}
