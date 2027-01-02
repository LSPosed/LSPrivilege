package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import java.io.ByteArrayOutputStream
import androidx.compose.runtime.collectAsState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.lsposed.lsprivilege.plugin.api.PluginBundleOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginInfo

object DiagnoseInfo : PluginInfo {
    override fun displayName(): String? = text("manifestName")

    override fun description(): String? = text("manifestDescription")

    @androidx.compose.runtime.Composable
    internal fun localizedText(key: String): String? {
        val locale = PluginEnv.context.localization.locale.collectAsState().value
        return androidx.compose.runtime.remember(PluginEnv.module, locale, key) { text(key) }
    }

    internal fun text(key: String): String? {
        val bundle = PluginEnv.context.localization.openBundle("diagnose") as? PluginBundleOpenResult.Found ?: return null
        return bundle.source.use { source ->
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(4096)
            while (true) {
                val count = source.read(buffer, 0, buffer.size)
                if (count < 0) break
                if (count > 0) output.write(buffer, 0, count)
            }
            Json.parseToJsonElement(output.toString("UTF-8")).jsonObject[key]?.jsonPrimitive?.content
        }
    }
}
