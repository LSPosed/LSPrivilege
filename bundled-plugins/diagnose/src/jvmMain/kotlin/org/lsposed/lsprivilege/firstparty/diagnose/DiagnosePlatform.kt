package org.lsposed.lsprivilege.firstparty.diagnose

internal object DiagnosePlatform {
    fun pid() = ProcessHandle.current().pid().toInt()
    fun uid() = com.sun.jna.Native.load("c", DiagnoseLibC::class.java).getuid()
}
