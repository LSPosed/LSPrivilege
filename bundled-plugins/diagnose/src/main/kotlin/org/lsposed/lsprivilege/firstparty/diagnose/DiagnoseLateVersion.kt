package org.lsposed.lsprivilege.firstparty.diagnose

internal object DiagnoseLateVersion {
    fun read(): String = requireNotNull(javaClass.classLoader.getResourceAsStream("diagnose-version.txt")) {
        "The frozen Diagnose version resource is missing"
    }.bufferedReader().use { it.readText().trim() }
}
