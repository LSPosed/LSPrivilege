package org.lsposed.lsprivilege.firstparty.diagnose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import org.lsposed.lsprivilege.plugin.ui.component.InputField
import org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.plugin.ui.kit.Spacing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import java.nio.file.Files
import java.util.Comparator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv
import org.lsposed.lsprivilege.plugin.api.Container
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.*
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.script.*

data class DiagnoseRequest(val label: String, val nonce: Long, val appPid: Int)
data class DiagnoseStage(val id: String, val state: String, val detail: String)
data class DiagnoseReport(val label: String, val appPid: Int, val workerPid: Int, val workerUid: Int,
    val echoedNonce: Long?, val stages: List<DiagnoseStage>, val scripts: RootScriptResult?)

@Contribution(name = "Diagnose", description = "Check the native identity, logs and script handoff.")
class DiagnoseAttackDefinition : AttackDefinition<DiagnoseRequest, DiagnoseReport> {
    override val id = "org.lsposed.lsprivilege.firstparty.diagnose"
    override val name: String @Composable get() = text("诊断", "Diagnose")
    override val description: String @Composable get() = text("检查 native 身份、日志及脚本交接。", "Check native identity, logs and script handoff.")
    @field:Container.Ignore override val status = MutableStateFlow(AttackStatus(AttackStatusKind.Available))
    @field:Container.Ignore private val label = mutableStateOf("Diagnose")
    @field:Container.Ignore private val logs = mutableStateOf<List<String>>(emptyList())
    @field:Container.Ignore private val progress = mutableStateOf("Waiting")
    @field:Container.Ignore private val report = mutableStateOf<DiagnoseReport?>(null)
    @field:Container.Ignore private var callbackPid = 0

    override val executeParam: DiagnoseRequest get() {
        val value = label.value.trim()
        if (value.isEmpty()) throw AttackInputException("Enter a report label")
        return DiagnoseRequest(value, System.nanoTime(), DiagnosePlatform.pid())
    }

    @Composable override fun ConfigurationContent() {
        InputField(
            label = text("报告名称", "Report label"),
            value = label.value,
            onValueChange = { label.value = it },
            singleLine = true,
            modifier = Modifier.testTag("diagnose.label"),
        )
    }

    @Composable override fun Content() {
        val kit = LocalUiKit.current
        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm),
        ) {
            val heading = when (progress.value) {
                "Waiting" -> text("等待执行", "Ready to run")
                "Running native diagnostic" -> text("正在检查 native 调用", "Checking native execution")
                "PASS" -> text("检查通过", "Checks passed")
                "FAIL" -> text("检查发现问题", "Checks found a problem")
                else -> progress.value
            }
            kit.Body(heading, Modifier.testTag("diagnose.progress"))
            report.value?.let { result ->
                kit.Body("${result.label} · PID ${result.workerPid} · UID ${result.workerUid} · nonce ${result.echoedNonce}",
                    Modifier.testTag("diagnose.identity"))
                kit.Body(text("App 回调进程：", "App callback PID: ") + callbackPid,
                    Modifier.testTag("diagnose.callback"))
                result.stages.forEach { stage ->
                    kit.Body("${stage.id}: ${stage.state}\n${stage.detail}",
                        Modifier.testTag("diagnose.stage.${stage.id}"))
                }
            }
            logs.value.forEach { kit.Body(it, Modifier) }
        }
    }

    override suspend fun execute(param: DiagnoseRequest, scripts: AttackScripts): DiagnoseReport = withContext(Dispatchers.IO) {
        val workerPid = DiagnosePlatform.pid()
        val workerUid = DiagnosePlatform.uid()
        val stages = arrayListOf<DiagnoseStage>()
        var chain: DiagnoseChainResult? = null
        var decoded: RootScriptResult? = null
        var binding: DiagnoseNativeBinding? = null
        try {
            currentCoroutineContext().ensureActive()
            update("Running native diagnostic", null)
            val handoff = Files.createDirectory(scripts.directory.resolve("root-script")).resolve("root-script.sh")
            // Each phase opens its own result fd and restores state from GLR1, so direct concatenation works.
            Files.writeString(handoff, "#!/system/bin/sh\n# LSPRIVILEGE_HANDOFF_V1\n" +
                "printf '[I/0] (diagnose) shell handoff\\n'\n" + scripts.payload + "\n" + scripts.finish)
            binding = DiagnoseNativeBinding()
            chain = binding.run(scripts.directory.toString(), param.nonce) { origin, line ->
                PluginEnv.module.logger("diagnose.$origin").info(line)
                appendLog("$origin: $line")
            }
            val identityValid = chain.status == 0 && chain.uid == workerUid && chain.pid == workerPid && chain.nonce == param.nonce
            stages += DiagnoseStage("native", if (identityValid && chain.nativeLogValid) "PASS" else "FAIL",
                "status=${chain.status} uid=${chain.uid} pid=${chain.pid} nonce=${chain.nonce} log=${chain.nativeLogValid}")
            stages += DiagnoseStage("handoff", if (chain.handoffStatus == 0 && chain.shellLogValid) "PASS" else "FAIL",
                "exit=${chain.handoffStatus} shellLog=${chain.shellLogValid}")
            decoded = try {
                RootScriptResultCodec.decode(Files.readAllBytes(scripts.directory.resolve("result.glr1")), scripts.plan)
            } catch (failure: Exception) {
                stages += DiagnoseStage("payload", "UNKNOWN", failure.message.orEmpty())
                stages += DiagnoseStage("finish", "UNKNOWN", "No complete GLR1 result")
                null
            }
            decoded?.let { value ->
                stages += DiagnoseStage("payload", if (value.payloadItems.all { it.state == RootScriptItemState.Success }) "PASS" else "FAIL",
                    value.payloadItems.joinToString { "${it.itemId}=${it.state}:${it.exitValue}" })
                stages += DiagnoseStage("finish", if (value.finishItems.all { it.state == RootScriptItemState.Success }) "PASS" else "FAIL",
                    value.finishItems.joinToString { "${it.itemId}=${it.state}:${it.exitValue}" }.ifEmpty { "No Finish actions" })
            }
            currentCoroutineContext().ensureActive()
        } catch (cancelled: CancellationException) {
            runCatching { withContext(NonCancellable) { update("Cancelled", null) } }
                .exceptionOrNull()?.let { if (it !== cancelled) cancelled.addSuppressed(it) }
            throw cancelled
        } catch (failure: Throwable) {
            stages += DiagnoseStage("native", "FAIL", failure.message ?: failure.javaClass.simpleName)
        } finally {
            val cleanup = runCatching {
                binding?.close()
                Files.walk(scripts.directory).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
            }
            stages += DiagnoseStage("cleanup", if (cleanup.isSuccess) "PASS" else "FAIL", cleanup.exceptionOrNull()?.message ?: "Worker resources released")
        }
        val result = DiagnoseReport(param.label, param.appPid, workerPid, workerUid, chain?.nonce, stages, decoded)
        update(if (stages.all { it.state == "PASS" }) "PASS" else "FAIL", result)
        result
    }

    @Container.Callback
    suspend fun appendLog(line: String) = withContext(Dispatchers.Main.immediate) { logs.value = logs.value + line }

    @Container.Callback
    suspend fun update(value: String, result: DiagnoseReport?) = withContext(Dispatchers.Main.immediate) {
        callbackPid = DiagnosePlatform.pid()
        progress.value = value
        if (result != null) report.value = result
    }

    @Composable private fun text(chinese: String, english: String): String =
        if (PluginEnv.context.localization.locale.collectAsState().value.startsWith("zh")) chinese else english
}
