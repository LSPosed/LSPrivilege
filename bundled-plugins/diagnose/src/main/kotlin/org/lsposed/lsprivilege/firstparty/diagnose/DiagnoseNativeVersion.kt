package org.lsposed.lsprivilege.firstparty.diagnose

internal object DiagnoseNativeVersion {
    init {
        System.loadLibrary("diagnose_counter")
    }

    private external fun next(): Int

    fun read(): String = "${DiagnoseLateVersion.read()}:${next()}"
}
