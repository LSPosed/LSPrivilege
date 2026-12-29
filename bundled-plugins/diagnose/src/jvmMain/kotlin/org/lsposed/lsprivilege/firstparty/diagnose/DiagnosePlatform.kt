package org.lsposed.lsprivilege.firstparty.diagnose

object DiagnosePlatform {
    const val isAndroid = false
    fun myPid(): Int = ProcessHandle.current().pid().toInt()
}
