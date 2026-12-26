package org.lsposed.lsprivilege.firstparty.diagnose

import java.nio.file.Files
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.ResourceReader

@Contribution
class DiagnosePrivateReader(private val context: PluginContext) : ResourceReader<String?, DiagnosePrivateDocument> {
    init { Files.write(context.storage.resolveData("reader-created.txt"), "created".encodeToByteArray()) }

    override suspend fun read(key: String?): DiagnosePrivateDocument? {
        if (key == "version") return DiagnosePrivateDocument(context.plugin.feature.version)
        if (key != "daily") return null
        val path = context.storage.resolveData("daily-plan-name.txt")
        return if (Files.exists(path)) DiagnosePrivateDocument(Files.readAllBytes(path).decodeToString()) else null
    }
}
