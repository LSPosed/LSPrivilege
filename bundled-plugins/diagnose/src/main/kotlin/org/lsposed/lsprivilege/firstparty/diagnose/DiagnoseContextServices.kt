package org.lsposed.lsprivilege.firstparty.diagnose

import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import kotlinx.coroutines.flow.first
import org.lsposed.lsprivilege.plugin.api.PluginBundleOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginReadableSource

internal object DiagnoseContextServices {
    private val appMarkerKey = stringPreferencesKey("diagnose.app.marker")

    suspend fun prepareApp(context: PluginContext) {
        Files.writeString(
            context.storage.resolveData("app-context.marker"),
            APP_MARKER,
            StandardCharsets.UTF_8,
        )
        context.settings.edit { preferences -> preferences[appMarkerKey] = APP_MARKER }
        context.logger("diagnose.context.app").info("Diagnose App context services prepared")
    }

    suspend fun workerChecks(context: PluginContext): List<DiagnoseCheckResult> {
        val packageFile = (context.files.open("diagnose.fixture") as? PluginFileOpenResult.Found)
            ?.source?.use(::readUtf8)?.trim()
        val bundle = context.localization.openBundle("diagnose")
        val bundleText = (bundle as? PluginBundleOpenResult.Found)?.source?.use(::readUtf8)
        val marker = runCatching {
            Files.readString(context.storage.resolveData("app-context.marker"), StandardCharsets.UTF_8)
        }.getOrNull()
        val settingsMarker = context.settings.data.first()[appMarkerKey]
        val cache = context.storage.resolveCache("worker-context.marker")
        val temporary = context.storage.resolveTemporary("worker-context.marker")
        Files.writeString(cache, WORKER_MARKER, StandardCharsets.UTF_8)
        Files.writeString(temporary, WORKER_MARKER, StandardCharsets.UTF_8)
        context.logger("diagnose.context.worker").info(
            "Diagnose worker context services verified for locale {}",
            context.localization.locale.value,
        )
        return listOf(
            DiagnoseCheckResult(
                "plugin-file",
                packageFile == "diagnose-context-services",
                packageFile ?: "Plugin package resource was unavailable",
            ),
            DiagnoseCheckResult(
                "plugin-localization",
                bundleText?.contains("contextServices") == true,
                (bundle as? PluginBundleOpenResult.Found)?.actualLocale
                    ?: "Plugin localization bundle was unavailable",
            ),
            DiagnoseCheckResult(
                "plugin-storage",
                marker == APP_MARKER && Files.readString(cache) == WORKER_MARKER && Files.readString(temporary) == WORKER_MARKER,
                "App persistent data and worker cache/temporary roots were isolated and readable",
            ),
            DiagnoseCheckResult(
                "plugin-settings",
                settingsMarker == APP_MARKER,
                settingsMarker ?: "Plugin settings marker was unavailable",
            ),
        )
    }

    private fun readUtf8(source: PluginReadableSource): String {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(4096)
        while (true) {
            val count = source.read(buffer, 0, buffer.size)
            if (count < 0) break
            if (count == 0) continue
            output.write(buffer, 0, count)
        }
        return output.toString(StandardCharsets.UTF_8)
    }

    private const val APP_MARKER = "app-context-ready"
    private const val WORKER_MARKER = "worker-context-ready"
}
