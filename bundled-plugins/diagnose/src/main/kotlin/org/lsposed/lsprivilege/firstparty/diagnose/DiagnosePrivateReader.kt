package org.lsposed.lsprivilege.firstparty.diagnose

import java.nio.file.Files
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader.ResourceReader

@Contribution
class DiagnosePrivateReader(private val context: PluginContext) : ResourceReader<String?, DiagnosePrivateGroup<DiagnosePrivateDocument>> {
    init { Files.write(context.storage.resolveData("reader-created.txt"), "created".encodeToByteArray()) }

    override suspend fun read(key: String?): DiagnosePrivateGroup<DiagnosePrivateDocument>? {
        if (key == "version") return DiagnosePrivateGroup(context.plugin.release.version,
            listOf(DiagnosePrivateDocument(context.plugin.release.version)))
        if (key != "daily") return null
        val path = context.storage.resolveData("daily-plan-name.txt")
        return if (Files.exists(path)) DiagnosePrivateGroup(Files.readAllBytes(path).decodeToString(), emptyList()) else null
    }
}
