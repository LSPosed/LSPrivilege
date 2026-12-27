package org.lsposed.lsprivilege.firstparty.diagnose.planprovider

internal object DiagnoseProviderNative {
    init {
        System.loadLibrary("diagnose_provider")
    }

    external fun next(): Int
}
