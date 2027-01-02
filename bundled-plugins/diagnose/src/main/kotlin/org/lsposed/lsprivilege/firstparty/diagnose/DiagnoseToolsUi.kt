package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.pluginui.PluginUi

@Contribution(id = "diagnose.tools")
class DiagnoseToolsUi(
    private val operation: DiagnoseVersionOperation,
) : PluginUi {
    private var reads by mutableIntStateOf(0)
    private var result by mutableStateOf<String?>(null)

    override val title: String
        get() = if (PluginEnv.context.localization.locale.value.startsWith("zh")) "工具" else "Tools"

    @Composable
    override fun Content() {
        val locale by PluginEnv.context.localization.locale.collectAsState()
        val chinese = locale.startsWith("zh")
        val scope = rememberCoroutineScope()
        var reading by remember { mutableStateOf(false) }

        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).testTag("diagnose.tools.page"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (chinese) "捕获的插件版本" else "Captured plugin version", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${PluginEnv.context.plugin.release.groupPackage}:${PluginEnv.context.plugin.release.id}:${PluginEnv.context.plugin.release.versionCode.toString()}",
                        modifier = Modifier.testTag("diagnose.tools.release"),
                    )
                    Text(PluginEnv.context.plugin.release.toString(), modifier = Modifier.testTag("diagnose.tools.digest"))
                }
            }
            Button(
                modifier = Modifier.fillMaxWidth().testTag("diagnose.tools.read"),
                enabled = !reading,
                onClick = {
                    scope.launch {
                        reading = true
                        try {
                            result = readCapturedPackage()
                            reads++
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (failure: Exception) {
                            result = failure.message ?: failure.javaClass.simpleName
                        } finally {
                            reading = false
                        }
                    }
                },
            ) {
                Text(if (chinese) "读取捕获的包内容" else "Read captured package")
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (chinese) "读取结果" else "Read result", style = MaterialTheme.typography.titleMedium)
                    Text(
                        result ?: if (chinese) "尚未读取" else "Not read yet",
                        modifier = Modifier.testTag("diagnose.tools.result"),
                    )
                    Text(reads.toString(), modifier = Modifier.testTag("diagnose.tools.read-count"))
                }
            }
        }
    }

    private suspend fun readCapturedPackage(): String = withContext(Dispatchers.IO) {
        val version = DiagnoseLateVersion.read()
        val operationSnapshot = operation.defaultSnapshot()
        val file = PluginEnv.context.files.open("diagnose.fixture")
        check(file is PluginFileOpenResult.Found) { "Captured Diagnose fixture is unavailable: $file" }
        val content = file.source.use { source ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(1024)
            while (true) {
                val count = source.read(buffer, 0, buffer.size)
                if (count < 0) break
                output.write(buffer, 0, count)
            }
            output.toString("UTF-8").trim()
        }
        "package=$version|operation=$operationSnapshot|content=$content"
    }
}
