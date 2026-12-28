package org.lsposed.lsprivilege.firstparty.diagnose

import android.os.Process
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.ResourceReader

@Contribution
class DiagnoseContainerReader : ResourceReader<Int, DiagnoseContainerDocument> {
    override suspend fun read(key: Int) = DiagnoseContainerDocument("reader:$key", Process.myPid())
}
