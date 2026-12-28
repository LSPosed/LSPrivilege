package org.lsposed.lsprivilege.firstparty.diagnose.planprovider

import org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseExtractor
import org.lsposed.lsprivilege.plugin.api.Operation

/** A custom consumer uses the same injected local Operation as any other plugin. */
@Operation("diagnose.custom-local")
class DiagnoseCustomCaller(private val extractor: DiagnoseExtractor) {
    fun run(input: String): String = "${android.os.Process.myPid()}|${extractor.extract(input)}"
}
