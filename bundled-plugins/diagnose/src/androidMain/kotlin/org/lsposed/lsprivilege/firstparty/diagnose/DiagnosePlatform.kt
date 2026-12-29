package org.lsposed.lsprivilege.firstparty.diagnose

object DiagnosePlatform {
    const val isAndroid = true
    fun myPid(): Int = android.os.Process.myPid()
}
