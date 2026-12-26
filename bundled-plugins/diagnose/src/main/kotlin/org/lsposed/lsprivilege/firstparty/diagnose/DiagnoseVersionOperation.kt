package org.lsposed.lsprivilege.firstparty.diagnose

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.version", domains = [ExecutionDomain.APP_UID])
class DiagnoseVersionOperation(private val context: org.lsposed.lsprivilege.plugin.api.PluginContext) {
    private val calls = AtomicInteger()

    fun identity(): String = listOf(context.plugin.feature.toString(), context.plugin.archiveSha256,
        context.module.artifact.toString(), context.module.contentSha256).joinToString("|")

    suspend fun resourceCount(): Int = DiagnoseContextServices.resourceCount(context)

    suspend fun snapshot(): String {
        delay(1)
        val version = DiagnoseLateVersion.read()
        check(context.configuration["version"] == kotlinx.serialization.json.JsonPrimitive(version))
        check(context.module.plugin == context.plugin)
        val file = context.files.open("diagnose.fixture", null) as org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult.Found
        check(read(file.source) == "diagnose-context-services")
        val bundle = context.localization.openBundle("diagnose", "fr") as org.lsposed.lsprivilege.plugin.api.PluginBundleOpenResult.Found
        check(bundle.actualLocale == "en")
        check(read(bundle.source) == "{\"contextServices\":\"ready\"}")
        val setting = stringPreferencesKey("diagnose.frozen.$version")
        context.settings.edit { it[setting] = identity() }
        check(context.settings.data.first()[setting] == identity())
        check(DiagnoseContextServices.artifactRoundTrip(context, identity()))
        DiagnoseContextServices.resourceRoundTrip(context, identity())
        context.logger("diagnose.frozen").debug("Frozen caller services remain available for {}", version)
        return "$version:${calls.incrementAndGet()}"
    }
    private fun read(source: org.lsposed.lsprivilege.plugin.api.PluginReadableSource): String = source.use {
        val output = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(1024)
        while (true) {
            val count = it.read(buffer, 0, buffer.size)
            if (count < 0) break
            output.write(buffer, 0, count)
        }
        output.toString("UTF-8").trim()
    }
}
