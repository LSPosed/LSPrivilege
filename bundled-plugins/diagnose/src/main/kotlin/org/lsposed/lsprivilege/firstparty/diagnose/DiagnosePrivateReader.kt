package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import java.nio.file.Files
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader.ResourceReader

@Contribution
class DiagnosePrivateReader : ResourceReader<String?, DiagnosePrivateGroup<DiagnosePrivateDocument>> {
    init { Files.write(PluginEnv.module.storage.resolveData("reader-created.txt"), "created".encodeToByteArray()) }

    override suspend fun read(key: String?): DiagnosePrivateGroup<DiagnosePrivateDocument>? {
        if (key == "version") return DiagnosePrivateGroup(PluginEnv.context.plugin.release.versionCode.toString(),
            listOf(DiagnosePrivateDocument(PluginEnv.context.plugin.release.versionCode.toString())))
        if (key != "daily") return null
        val path = PluginEnv.module.storage.resolveData("daily-plan-name.txt")
        return if (Files.exists(path)) DiagnosePrivateGroup(Files.readAllBytes(path).decodeToString(), emptyList()) else null
    }
}
