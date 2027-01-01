package org.lsposed.lsprivilege.firstparty.diagnose

import java.nio.file.Files
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader.ResourceReader

@Contribution
class DiagnoseNumericReader(context: PluginContext) : ResourceReader<Int?, DiagnosePrivateDocument> {
    init { Files.write(context.storage.resolveData("numeric-reader-created.txt"), "created".encodeToByteArray()) }
    override suspend fun read(key: Int?): DiagnosePrivateDocument? = key?.let { DiagnosePrivateDocument("number:$it") }
}
