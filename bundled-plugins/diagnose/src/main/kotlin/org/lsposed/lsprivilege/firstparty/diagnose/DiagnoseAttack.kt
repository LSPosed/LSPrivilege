package org.lsposed.lsprivilege.firstparty.diagnose

import androidx.compose.ui.platform.testTag

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import org.lsposed.lsprivilege.plugin.api.AttackDefinition
import org.lsposed.lsprivilege.plugin.api.AttackSession
import org.lsposed.lsprivilege.plugin.api.AttackInputException
import org.lsposed.lsprivilege.plugin.api.Container
import org.lsposed.lsprivilege.plugin.api.OperationOutcome
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import org.lsposed.lsprivilege.plugin.api.ResourceType
import org.lsposed.lsprivilege.plugin.api.OperationRef
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName
import org.lsposed.lsprivilege.plugin.ui.AttackUiProfile
import org.lsposed.lsprivilege.plugin.ui.AttackUiScope
import org.lsposed.lsprivilege.generated.LSPrivilegeGeneratedOperationRefs
import kotlinx.serialization.json.Json
import kotlinx.coroutines.launch

private val planType = ResourceType("org.lsposed.lsprivilege.firstparty.diagnose.plan", DiagnosePlanCodec)

class DiagnoseAttackDefinition(@Suppress("unused") private val pluginContext: PluginContext) : AttackDefinition<DiagnoseRequest, DiagnoseReport> {
    override val id: String = "org.lsposed.lsprivilege.firstparty.diagnose"
    @Suppress("UNCHECKED_CAST")
    override val providerPoints = listOf(
        ExtensionPointName("diagnose.planProviders", org.lsposed.lsprivilege.plugin.api.ProviderDefinition::class.java)
            as ExtensionPointName<org.lsposed.lsprivilege.plugin.api.ProviderDefinition<*>>,
    )
    @Suppress("UNCHECKED_CAST")
    override val operation: OperationRef<DiagnoseRequest, DiagnoseReport> =
        LSPrivilegeGeneratedOperationRefs.byContractId.getValue("diagnose.run.v1").single()
            as OperationRef<DiagnoseRequest, DiagnoseReport>

    override fun open(context: PluginContext): AttackSession<DiagnoseRequest, DiagnoseReport> =
        DiagnoseSession(context, operation)
}

class DiagnoseSession(
    private val context: PluginContext,
    private val operation: org.lsposed.lsprivilege.plugin.api.OperationRef<DiagnoseRequest, DiagnoseReport>,
) : AttackSession<DiagnoseRequest, DiagnoseReport> {
    private var selected: ResourceRef<DiagnosePlanDocument>? = null
    private var revision: Long = 0
    var label = mutableStateOf("Diagnose")
    var plan = mutableStateOf(DiagnosePlanDocument.defaultPlan())
        private set
    var report = mutableStateOf<DiagnoseReport?>(null)
        private set

    override fun onResourceSelected(ref: ResourceRef<*>) {
        require(ref.typeId == planType.id) { "selected resource has the wrong Diagnose plan type" }
        @Suppress("UNCHECKED_CAST")
        val typed = ref as ResourceRef<DiagnosePlanDocument>
        selected = typed
        revision = typed.revision
    }

    override fun getQ(): DiagnoseRequest {
        val ref = selected ?: throw AttackInputException("Create a plan before running Diagnose")
        return DiagnoseRequest(
            ref.copy(revision = revision),
            null,
            label.value.trim(),
            java.util.UUID.randomUUID().toString(),
        )
            .also { if (it.label.isBlank()) throw AttackInputException("Enter a report label") }
    }

    override suspend fun execute(container: Container): OperationOutcome<DiagnoseReport> =
        DiagnoseContextServices.prepareApp(context).let { container.execute(operation, getQ()) }

    override fun onResult(outcome: OperationOutcome<DiagnoseReport>) {
        report.value = (outcome as? OperationOutcome.Completed)?.value
    }
}

class DiagnoseUiProfile(@Suppress("unused") private val pluginContext: PluginContext) : AttackUiProfile<DiagnoseRequest, DiagnoseReport> {
    override val attackId: String = "org.lsposed.lsprivilege.firstparty.diagnose"
    @Composable override fun Preparation(scope: AttackUiScope<DiagnoseRequest, DiagnoseReport>) {
        val session = scope.session as DiagnoseSession
        val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
        androidx.compose.material3.OutlinedTextField(
            modifier = androidx.compose.ui.Modifier.testTag("diagnose.label"),
            value = session.label.value,
            onValueChange = { session.label.value = it },
            label = { androidx.compose.material3.Text("Report label") },
        )
        androidx.compose.material3.Button(modifier = androidx.compose.ui.Modifier.testTag("diagnose.create-plan"), onClick = {
            coroutineScope.launch { scope.prepareProvider(session.providerPointId) }
        }) {
            androidx.compose.material3.Text("Create default plan")
        }
        androidx.compose.material3.Text(session.plan.value.displayName, modifier = androidx.compose.ui.Modifier.testTag("diagnose.plan-name"))
    }

    @Composable override fun Runtime(scope: AttackUiScope<DiagnoseRequest, DiagnoseReport>) {
        val outcome = scope.outcomeState.value
        val failure = scope.infrastructureFailureState.value
        val inputFailure = scope.inputFailureState.value
        val report = (outcome as? OperationOutcome.Completed)?.value
        androidx.compose.material3.Text(
            outcome?.toString() ?: failure?.message ?: inputFailure?.message ?: "Waiting",
            modifier = androidx.compose.ui.Modifier.testTag("diagnose.runtime-result"),
        )
        report?.checks?.forEach { check ->
            androidx.compose.material3.Text(
                "${check.id}: ${if (check.passed) "PASS" else "FAIL"} (${check.detail})",
                modifier = androidx.compose.ui.Modifier.testTag("diagnose.check.${check.id}"),
            )
        }
    }
}

private val DiagnoseSession.providerPointId: String
    get() = "diagnose.planProviders"

/** Generated/default JSON document codec used by the first resource-library route. */
object DiagnosePlanCodec : org.lsposed.lsprivilege.plugin.api.ResourceCodec<DiagnosePlanDocument> {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }
    override fun encode(value: DiagnosePlanDocument): ByteArray = json.encodeToString(DiagnosePlanDocument.serializer(), value).encodeToByteArray()
    override fun decode(bytes: ByteArray): DiagnosePlanDocument = json.decodeFromString(DiagnosePlanDocument.serializer(), bytes.decodeToString())
}
