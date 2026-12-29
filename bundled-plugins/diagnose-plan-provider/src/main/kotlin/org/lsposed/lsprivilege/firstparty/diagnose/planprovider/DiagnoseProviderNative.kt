package org.lsposed.lsprivilege.firstparty.diagnose.planprovider

internal object DiagnoseProviderNative {
    init {
        System.loadLibrary("diagnose_provider")
    }

    external fun next(): Int

    private val state by lazy {
        val loader = javaClass.classLoader
        if (org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlatform.isAndroid) {
        check(com.sun.jna.Native::class.java.classLoader === loader) { "Private JNA Native escaped the provider loader" }
        check(com.sun.jna.NativeLibrary::class.java.classLoader === loader) { "Private JNA NativeLibrary escaped the provider loader" }
        }
        val file = java.io.File(requireNotNull(loader.getResource(System.mapLibraryName("diagnose_state"))).toURI()).canonicalFile
        com.sun.jna.NativeLibrary.getInstance(file.absolutePath,
            mapOf(com.sun.jna.Library.OPTION_CLASSLOADER to loader)).also {
            check(it.file.canonicalFile == file) { "Private JNA did not load the frozen native file" }
        }
    }

    fun privateJnaRead(): Int = state.getFunction("diagnose_next_value").invokeInt(emptyArray())
}
