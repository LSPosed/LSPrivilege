package org.lsposed.lsprivilege.firstparty.diagnose

import java.io.ByteArrayOutputStream
import androidx.compose.runtime.collectAsState
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.lsposed.lsprivilege.plugin.api.PluginBundleOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginInfo

object DiagnoseInfo : PluginInfo {
    override fun displayName(context: PluginContext): String? = text(context, "manifestName")

    override fun description(context: PluginContext): String? = text(context, "manifestDescription")

    @androidx.compose.runtime.Composable
    internal fun localizedText(context: PluginContext, key: String): String? {
        val locale = context.localization.locale.collectAsState().value
        return androidx.compose.runtime.remember(context, locale, key) { text(context, key) }
    }

    internal fun text(context: PluginContext, key: String): String? {
        val bundle = context.localization.openBundle("diagnose") as? PluginBundleOpenResult.Found ?: return null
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
