package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.pluginui.PluginUi

@Contribution(id = "diagnose.settings")
class DiagnoseSettingsUi : PluginUi {
    private val enabledKey = booleanPreferencesKey("diagnose.plugin-ui.enabled")

    override val title: String
        get() = if (PluginEnv.context.localization.locale.value.startsWith("zh")) "设置" else "Settings"

    @Composable
    override fun Content() {
        val locale by PluginEnv.context.localization.locale.collectAsState()
        val chinese = locale.startsWith("zh")
        val scope = rememberCoroutineScope()
        var enabled by remember { mutableStateOf<Boolean?>(null) }
        var saving by remember { mutableStateOf(false) }
        var saved by remember { mutableStateOf(false) }
        var failure by remember { mutableStateOf<String?>(null) }

        LaunchedEffect(PluginEnv.context) {
            try {
                PluginEnv.module.settings.data.collect { enabled = it[enabledKey] ?: false }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = error.message ?: error.javaClass.simpleName
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(16.dp).testTag("diagnose.settings.page"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(if (chinese) "诊断页面设置" else "Diagnostic page setting", style = MaterialTheme.typography.titleMedium)
                        Text(if (chinese) "保存在此插件的设置中" else "Stored in this plugin’s settings", style = MaterialTheme.typography.bodyMedium)
                    }
                    Switch(
                        modifier = Modifier.testTag("diagnose.settings.enabled").semantics {
                            contentDescription = if (chinese) "诊断页面设置" else "Diagnostic page setting"
                        },
                        checked = enabled ?: false,
                        enabled = enabled != null && !saving,
                        onCheckedChange = { value ->
                            scope.launch {
                                saving = true
                                saved = false
                                failure = null
                                try {
                                    PluginEnv.module.settings.edit { it[enabledKey] = value }
                                    saved = true
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (error: Exception) {
                                    failure = error.message ?: error.javaClass.simpleName
                                } finally {
                                    saving = false
                                }
                            }
                        },
                    )
                }
            }
            Text(
                failure ?: when {
                    saving -> if (chinese) "保存中" else "Saving"
                    saved -> if (chinese) "已保存" else "Saved"
                    enabled == null -> if (chinese) "加载中" else "Loading"
                    else -> if (chinese) "就绪" else "Ready"
                },
                modifier = Modifier.testTag("diagnose.settings.result"),
            )
        }
    }
}
