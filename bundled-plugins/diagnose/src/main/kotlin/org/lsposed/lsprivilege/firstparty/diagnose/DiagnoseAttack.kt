package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import org.lsposed.lsprivilege.plugin.api.Container
import androidx.compose.ui.platform.testTag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackDefinition
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackInputException
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackStatus
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import org.lsposed.lsprivilege.plugin.api.ResourceType
import org.lsposed.lsprivilege.plugin.api.ResourceReadResult
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.resolve

internal val planType = ResourceType.of<DiagnosePlanDocument>(
    "org.lsposed.lsprivilege.firstparty.diagnose.plan", DiagnosePlanFormat.currentContract,
)

@Contribution(name = "Diagnostics", description = "Check the plugin runtime and services.")
class DiagnoseAttackDefinition :
    AttackDefinition<DiagnoseRequest, DiagnoseReport> {
    init {
        System.getProperties().computeIfPresent("lsprivilege.diagnose.backend.constructed") { _, value ->
            (value.toString().toInt() + 1).toString()
        }
    }
    override val id = "org.lsposed.lsprivilege.firstparty.diagnose"
    override val name: String
        @Composable get() = DiagnoseInfo.localizedText("backendName") ?: "Diagnostics"
    override val description: String
        @Composable get() = DiagnoseInfo.localizedText("backendDescription") ?: "Check the plugin runtime and services."
    @field:Container.Ignore override val status = MutableStateFlow(AttackStatus())
    private var selected: ResourceRef<DiagnosePlanDocument>? = null
    @field:Container.Ignore val label = mutableStateOf("Diagnose")
    @field:Container.Ignore val plan = mutableStateOf(DiagnosePlanDocument.defaultPlan())
    @field:Container.Ignore val report = mutableStateOf<DiagnoseReport?>(null)
    @field:Container.Ignore val preparationFailure = mutableStateOf<String?>(null)
    @field:Container.Ignore private val preparationLock = Mutex()
    var parameterReads = 0
        private set
    var parameterThread = ""
        private set
    var callbackThread = ""
        private set
    var workerPid = 0
        private set
    var callbackPid = 0
        private set
    val appPid = diagnoseProcessId()

    override val executeParam: DiagnoseRequest
        get() {
            parameterReads++
            parameterThread = Thread.currentThread().name
            val reference = selected ?: throw AttackInputException("Create a plan before running Diagnose")
            val text = label.value.trim()
            if (text.isBlank()) throw AttackInputException("Enter a report label")
            return DiagnoseRequest(reference, plan.value, text, java.util.UUID.randomUUID().toString())
        }

    suspend fun createPlan() = preparationLock.withLock {
        val point = ExtensionPointName("diagnose.planProviders", DiagnosePlanProviderContract::class.java)
        val reference = PluginEnv.context.extensions.references(point).single()
        val definition = PluginEnv.context.extensions.extensions(point).single()
        val provider = definition.open()
        val value = try {
            var published: DiagnosePlanDocument? = null
            provider.prepare(object : org.lsposed.lsprivilege.plugin.api.host.extensionpoint.ResourceProviderScope<DiagnosePlanDocument> {
                override fun publish(value: DiagnosePlanDocument) {
                    check(published == null) { "Provider published more than one Diagnose plan" }
                    published = value
                }
            })
            requireNotNull(published) { "Provider completed without a Diagnose plan" }
        } finally {
            (provider as? AutoCloseable)?.close()
        }
        val saved = PluginEnv.context.resourceLibrary.create(planType,
            org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(value, provider = reference))
        check(saved is org.lsposed.lsprivilege.plugin.api.ResourceMutationResult.Committed) { "Diagnose plan save failed: $saved" }
        withContext(Dispatchers.Main.immediate) {
            selected = saved.record.ref
            plan.value = value
            preparationFailure.value = null
        }
    }

    suspend fun refreshPlan(): DiagnosePlanDocument {
        val reference = withContext(Dispatchers.Main.immediate) {
            selected ?: throw AttackInputException("Create a plan before running Diagnose")
        }
        val value = when (val result = PluginEnv.context.resourceLibrary.read(planType, reference, reference.revision)) {
            is ResourceReadResult.Value -> result.value
            else -> throw AttackInputException("The selected Diagnose plan could not be read: $result")
        }
        withContext(Dispatchers.Main.immediate) {
            if (selected == reference) plan.value = value
        }
        return value
    }

    @Composable override fun ConfigurationContent() {
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        androidx.compose.material3.OutlinedTextField(
            modifier = androidx.compose.ui.Modifier.testTag("diagnose.label"),
            value = label.value,
            onValueChange = { label.value = it },
            label = { androidx.compose.material3.Text("Report label") },
        )
        androidx.compose.material3.Button(modifier = androidx.compose.ui.Modifier.testTag("diagnose.create-plan"), onClick = {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) { createPlan() }
                } catch (cancelled: kotlinx.coroutines.CancellationException) {
                    throw cancelled
                } catch (failure: Throwable) {
                    preparationFailure.value = failure.message ?: failure.javaClass.simpleName
                }
            }
        }) { androidx.compose.material3.Text("Create default plan") }
        androidx.compose.material3.Text(plan.value.displayName, modifier = androidx.compose.ui.Modifier.testTag("diagnose.plan-name"))
        preparationFailure.value?.let { androidx.compose.material3.Text(it) }
    }

    @Composable override fun Content() {
        val value = report.value
        androidx.compose.material3.Text(value?.toString() ?: "Waiting",
            modifier = androidx.compose.ui.Modifier.testTag("diagnose.runtime-result"))
        value?.checks?.forEach { check ->
            androidx.compose.material3.Text(
                "${check.id}: ${if (check.passed) "PASS" else "FAIL"} (${check.detail})",
                modifier = androidx.compose.ui.Modifier.testTag("diagnose.check.${check.id}"),
            )
        }
    }

    override suspend fun execute(param: DiagnoseRequest): DiagnoseReport {
        val pid = diagnoseProcessId()
        check(pid != appPid) { "Attack must execute in the Container worker" }
        check(javaClass.getDeclaredField("report").get(this) == null) { "Container.Ignore UI state reached the worker" }
        prepareApp()
        val result = PluginEnv.context.operations.resolve<DiagnoseOperation>().run(param)
        publishReport(result, pid)
        return result
    }

    @Container.Callback
    suspend fun prepareApp() {
        withContext(Dispatchers.IO) { DiagnoseContextServices.prepareApp(PluginEnv.context) }
    }

    @Container.Callback
    suspend fun publishReport(value: DiagnoseReport, pid: Int) {
        callbackThread = Thread.currentThread().name
        callbackPid = diagnoseProcessId()
        workerPid = pid
        report.value = value
    }
}

/** Plugin-owned legacy format conversion used when importing the older Diagnose plan contract. */
internal object DiagnosePlanFormat {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = false }
    val currentContract = org.lsposed.lsprivilege.plugin.api.ResourceContractId("org.lsposed.lsprivilege.firstparty.diagnose.plan")
    val legacyContract = org.lsposed.lsprivilege.plugin.api.ResourceContractId("org.lsposed.lsprivilege.firstparty.diagnose.plan.legacy")
    fun encode(value: DiagnosePlanDocument): ByteArray =
        json.encodeToString(DiagnosePlanDocument.serializer(), value).encodeToByteArray()

    fun decode(bytes: ByteArray): DiagnosePlanDocument =
        json.decodeFromString(DiagnosePlanDocument.serializer(), bytes.decodeToString())

    fun encodeLegacy(value: DiagnosePlanDocument): ByteArray = "legacy:".encodeToByteArray() + encode(value)

    fun convertLegacy(bytes: ByteArray): ByteArray {
        val text = bytes.decodeToString()
        require(text.startsWith("legacy:")) { "Missing legacy plan prefix" }
        return encode(decode(text.removePrefix("legacy:").encodeToByteArray()))
    }
}

@Contribution
class DiagnoseLegacyPlanConverter : DiagnosePlanConverter {
    override val sourceContract = DiagnosePlanFormat.legacyContract
    override val targetContract = DiagnosePlanFormat.currentContract
    override fun convert(bytes: ByteArray): ByteArray = DiagnosePlanFormat.convertLegacy(bytes)
}
