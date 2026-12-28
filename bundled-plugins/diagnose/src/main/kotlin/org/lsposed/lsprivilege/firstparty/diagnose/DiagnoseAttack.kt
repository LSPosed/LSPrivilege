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
import org.lsposed.lsprivilege.plugin.api.ResourceReadResult
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.resolve
import org.lsposed.lsprivilege.plugin.ui.AttackUiProfile
import org.lsposed.lsprivilege.plugin.ui.AttackUiScope
import kotlinx.serialization.json.Json
import kotlinx.coroutines.launch

internal val planType = ResourceType.of("org.lsposed.lsprivilege.firstparty.diagnose.plan", DiagnosePlanCodec)

@Contribution
class DiagnoseAttackDefinition(@Suppress("unused") private val pluginContext: PluginContext) :
    AttackDefinition<OperationOutcome<DiagnoseReport>> {
    override val id: String = "org.lsposed.lsprivilege.firstparty.diagnose"
    @Suppress("UNCHECKED_CAST")
    override val providerPoints = listOf(
        ExtensionPointName("diagnose.planProviders", org.lsposed.lsprivilege.plugin.api.ProviderDefinition::class.java)
            as ExtensionPointName<org.lsposed.lsprivilege.plugin.api.ProviderDefinition<*>>,
    )
    override fun open(context: PluginContext): AttackSession<OperationOutcome<DiagnoseReport>> {
        nextOpenFailure.getAndSet(null)?.let { throw it }
        return DiagnoseSession(context)
    }

    companion object {
        @JvmField val nextOpenFailure = java.util.concurrent.atomic.AtomicReference<RuntimeException>()
    }
}

class DiagnoseSession(
    private val context: PluginContext,
) : AttackSession<OperationOutcome<DiagnoseReport>>, AutoCloseable {
    var nextCloseFailure: RuntimeException? = null
    var closeCalls: Int = 0
        private set
    private var selected: ResourceRef<DiagnosePlanDocument>? = null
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
    }

    suspend fun refreshPlan(): DiagnosePlanDocument = readPlan(
        selected ?: throw AttackInputException("Create a plan before running Diagnose"),
    ).also { plan.value = it }

    private suspend fun readPlan(ref: ResourceRef<DiagnosePlanDocument>): DiagnosePlanDocument =
        when (val result = context.resourceLibrary.read(planType, ref, ref.revision)) {
            is ResourceReadResult.Value -> result.value
            is ResourceReadResult.Missing -> throw AttackInputException("The selected Diagnose plan is unavailable")
            is ResourceReadResult.UnsupportedContract -> throw AttackInputException("The selected Diagnose plan has an unsupported format")
            is ResourceReadResult.DecodeFailed -> throw AttackInputException("The selected Diagnose plan could not be decoded")
            else -> throw AttackInputException("The selected Diagnose plan could not be read: $result")
        }

    private suspend fun buildRequest(): DiagnoseRequest {
        val ref = selected ?: throw AttackInputException("Create a plan before running Diagnose")
        return DiagnoseRequest(
            ref,
            readPlan(ref),
            label.value.trim(),
            java.util.UUID.randomUUID().toString(),
        )
            .also { if (it.label.isBlank()) throw AttackInputException("Enter a report label") }
    }

    override suspend fun execute(container: Container): OperationOutcome<DiagnoseReport> {
        DiagnoseContextServices.prepareApp(context)
        val request = buildRequest()
        return container.execute { context.operations.resolve<DiagnoseOperation>().run(request) }
    }

    override fun onResult(outcome: OperationOutcome<DiagnoseReport>) {
        report.value = (outcome as? OperationOutcome.Completed)?.value
    }

    override fun close() {
        closeCalls++
        val failure = nextCloseFailure
        nextCloseFailure = null
        failure?.let { throw it }
    }
}

@Contribution
class DiagnoseUiProfile(@Suppress("unused") private val pluginContext: PluginContext) :
    AttackUiProfile<OperationOutcome<DiagnoseReport>> {
    override val attackId: String get() = attackIdOverride ?: "org.lsposed.lsprivilege.firstparty.diagnose"

    companion object {
        @JvmField var attackIdOverride: String? = null
    }
    @Composable override fun Preparation(scope: AttackUiScope<OperationOutcome<DiagnoseReport>>) {
        val session = scope.session as DiagnoseSession
        val coroutineScope = androidx.compose.runtime.rememberCoroutineScope()
        androidx.compose.material3.OutlinedTextField(
            modifier = androidx.compose.ui.Modifier.testTag("diagnose.label"),
            value = session.label.value,
            onValueChange = { session.label.value = it },
            label = { androidx.compose.material3.Text("Report label") },
        )
        androidx.compose.material3.Button(modifier = androidx.compose.ui.Modifier.testTag("diagnose.create-plan"), onClick = {
            coroutineScope.launch {
                scope.prepareProvider(session.providerPointId)
                session.refreshPlan()
            }
        }) {
            androidx.compose.material3.Text("Create default plan")
        }
        androidx.compose.material3.Text(session.plan.value.displayName, modifier = androidx.compose.ui.Modifier.testTag("diagnose.plan-name"))
    }

    @Composable override fun Runtime(scope: AttackUiScope<OperationOutcome<DiagnoseReport>>) {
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
@Contribution
object DiagnosePlanCodec : DiagnosePlanCodecContract {
    var decodingAllowed = true
    val decodeCalls = java.util.concurrent.atomic.AtomicInteger()
    val codecInvocations = java.util.concurrent.atomic.AtomicInteger()
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }
    val currentContract = org.lsposed.lsprivilege.plugin.api.ResourceContractId("org.lsposed.lsprivilege.firstparty.diagnose.plan")
    val legacyContract = org.lsposed.lsprivilege.plugin.api.ResourceContractId("org.lsposed.lsprivilege.firstparty.diagnose.plan.legacy")
    override val supportedContracts = setOf(currentContract, legacyContract)
    @JvmField val pauseNextEncoding = java.util.concurrent.atomic.AtomicBoolean()
    @JvmField val encodingEntered = java.util.concurrent.CountDownLatch(1)
    @JvmField val releaseEncoding = java.util.concurrent.CountDownLatch(1)
    override fun encode(value: DiagnosePlanDocument): ByteArray {
        codecInvocations.incrementAndGet()
        if (pauseNextEncoding.compareAndSet(true, false)) {
            encodingEntered.countDown()
            check(releaseEncoding.await(30, java.util.concurrent.TimeUnit.SECONDS)) { "Diagnose encoding was not released" }
        }
        return json.encodeToString(DiagnosePlanDocument.serializer(), value).encodeToByteArray()
    }
    override fun encode(contract: org.lsposed.lsprivilege.plugin.api.ResourceContractId, value: DiagnosePlanDocument): ByteArray {
        codecInvocations.incrementAndGet()
        require(contract in supportedContracts)
        val bytes = encode(value)
        return if (contract == currentContract) bytes else "legacy:".encodeToByteArray() + bytes
    }
    override fun decode(bytes: ByteArray): DiagnosePlanDocument {
        codecInvocations.incrementAndGet()
        decodeCalls.incrementAndGet()
        check(decodingAllowed) { "Diagnose intentional codec rejection" }
        return json.decodeFromString(DiagnosePlanDocument.serializer(), bytes.decodeToString())
    }
    override fun decode(contract: org.lsposed.lsprivilege.plugin.api.ResourceContractId, bytes: ByteArray): DiagnosePlanDocument {
        codecInvocations.incrementAndGet()
        require(contract in supportedContracts)
        if (contract == currentContract) return decode(bytes)
        val text = bytes.decodeToString()
        require(text.startsWith("legacy:"))
        return decode(text.removePrefix("legacy:").encodeToByteArray()).also { bytes.fill(0) }
    }
}

@Contribution
class DiagnoseLegacyPlanConverter : DiagnosePlanConverter {
    override val sourceContract = DiagnosePlanCodec.legacyContract
    override val targetContract = DiagnosePlanCodec.currentContract
    override fun convert(bytes: ByteArray): ByteArray {
        val text = bytes.decodeToString()
        require(text.startsWith("legacy:"))
        bytes.fill(0)
        return DiagnosePlanCodec.encode(DiagnosePlanCodec.decode(text.removePrefix("legacy:").encodeToByteArray()))
    }
}
