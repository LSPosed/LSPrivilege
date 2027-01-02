package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import org.lsposed.lsprivilege.plugin.api.Container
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

/** A harmless second definition for checking Host selection and page ownership. */
@Contribution(id = "diagnose.ui-lifecycle", name = "UI lifecycle", description = "Check backend selection and page lifecycle.")
class DiagnoseUiLifecycleDefinition : AttackDefinition<Unit, Unit> {
    init {
        System.getProperties().computeIfPresent("lsprivilege.diagnose.backend.constructed") { _, value ->
            (value.toString().toInt() + 1).toString()
        }
    }
    override val id = "diagnose.ui-lifecycle"
    override val name: String
        @Composable get() = when (System.getProperty("lsprivilege.diagnose.backend.nameFailure")) {
            "blank" -> ""
            else -> DiagnoseInfo.localizedText("lifecycleBackendName") ?: "UI lifecycle"
        }
    override val description: String
        @Composable get() = DiagnoseInfo.localizedText("lifecycleBackendDescription") ?: "Check backend selection and page lifecycle."
    @field:Container.Ignore override val status = MutableStateFlow(AttackStatus(
        AttackStatusKind.Unavailable,
        title = DiagnoseInfo.text("lifecycleNeedsConfiguration") ?: "Configure the lifecycle check",
    ))
    @field:Container.Ignore val finished = mutableStateOf(false)
    private val dialogScenario = System.getProperty("lsprivilege.diagnose.dialogScenario").orEmpty()
    @field:Container.Ignore private val confirmation = kotlinx.coroutines.CompletableDeferred<Unit>()
    @field:Container.Ignore private val waiting = mutableStateOf(false)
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
            title = DiagnoseInfo.text("lifecycleReady") ?: "Lifecycle check ready",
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
        if (dialogScenario.isEmpty()) {
            Text(if (finished.value) "Finished" else "Running", modifier = Modifier.testTag("diagnose.ui-lifecycle.result"))
        } else {
            androidx.compose.foundation.layout.Column {
                Text(if (finished.value) "Finished" else if (waiting.value) "Waiting for confirmation" else "Running",
                    modifier = Modifier.testTag("diagnose.ui-lifecycle.result"))
                androidx.compose.foundation.lazy.LazyColumn(Modifier.weight(1f, fill = false).testTag("diagnose.dialog.logs")) {
                    items(40) { Text("Diagnostic log $it") }
                }
                if (waiting.value && !confirmation.isCompleted) Button(
                    modifier = Modifier.testTag("diagnose.dialog.continue"),
                    onClick = { waiting.value = false; confirmation.complete(Unit) },
                ) { Text("Continue") }
            }
        }
    }

    override suspend fun execute(param: Unit) {
        val pid = diagnoseProcessId()
        check(pid != appPid) { "Attack must execute in the Container worker" }
        check(javaClass.getDeclaredField("finished").get(this) == null) { "Container.Ignore UI state reached the worker" }
        if (dialogScenario.isNotEmpty()) {
            awaitConfirmation()
            check(dialogScenario != "failure") { "Diagnose dialog failure" }
        } else delay(3_000)
        complete(pid)
    }

    @Container.Callback
    suspend fun awaitConfirmation() {
        waiting.value = true
        confirmation.await()
    }

    @Container.Callback
    suspend fun complete(pid: Int) {
        workerPid = pid
        callbackPid = diagnoseProcessId()
        callbackThread = Thread.currentThread().name
        finished.value = true
    }
}
