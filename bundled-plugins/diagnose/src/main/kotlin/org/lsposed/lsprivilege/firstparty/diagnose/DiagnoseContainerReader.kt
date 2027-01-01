package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlatform
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader.ResourceReader

@Contribution
class DiagnoseContainerReader : ResourceReader<Int, DiagnoseContainerDocument> {
    override suspend fun read(key: Int) = DiagnoseContainerDocument("reader:$key", DiagnosePlatform.myPid())
}
