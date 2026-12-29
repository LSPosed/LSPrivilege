package org.lsposed.lsprivilege.firstparty.diagnose

internal object DiagnoseNativeVersion {
    init {
        System.loadLibrary("diagnose_counter")
    }

    private val state by lazy {
        val loader = javaClass.classLoader
        val expected = java.io.File(requireNotNull(loader.getResource(System.mapLibraryName("diagnose_state"))).toURI()).canonicalFile
        // JNA tries process-wide name lookup before consulting the supplied classloader.
        val library = com.sun.jna.NativeLibrary.getInstance(expected.absolutePath,
            mapOf(com.sun.jna.Library.OPTION_CLASSLOADER to loader))
        check(library.file.canonicalFile == expected) { "JNA did not retain the exact frozen library path" }
        library
    }

    fun jnaRead(): String = "${DiagnoseLateVersion.read()}:${state.getFunction("diagnose_next_value").invokeInt(emptyArray())}"

    private external fun next(): Int

    fun read(): String = "${DiagnoseLateVersion.read()}:${next()}"
}
