package org.lsposed.lsprivilege.firstparty.diagnose

internal object DiagnosePlatform {
    fun pid() = android.os.Process.myPid()
    fun uid() = android.os.Process.myUid()
}
