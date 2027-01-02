package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import java.nio.file.Files
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader.ResourceReader

@Contribution
class DiagnoseNumericReader : ResourceReader<Int?, DiagnosePrivateDocument> {
    init { Files.write(PluginEnv.module.storage.resolveData("numeric-reader-created.txt"), "created".encodeToByteArray()) }
    override suspend fun read(key: Int?): DiagnosePrivateDocument? = key?.let { DiagnosePrivateDocument("number:$it") }
}
