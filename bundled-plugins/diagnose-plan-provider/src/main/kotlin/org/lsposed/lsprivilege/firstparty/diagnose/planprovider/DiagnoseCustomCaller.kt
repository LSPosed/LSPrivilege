package org.lsposed.lsprivilege.firstparty.diagnose.planprovider

import org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseExtractor
import org.lsposed.lsprivilege.plugin.api.Operation

/** A custom consumer uses the same injected local Operation as any other plugin. */
@Operation("diagnose.custom-local")
class DiagnoseCustomCaller(private val extractor: DiagnoseExtractor) {
    fun contractRoundTrip(input: String): String {
        val value = extractor.normalize(input = DiagnoseExtractor.Input(input), map = { it.uppercase() })
        check(extractor.externalType() === androidx.compose.material3.ColorScheme::class.java)
        check(value.javaClass === DiagnoseExtractor.Input::class.java)
        return value.copy().text
    }

    fun run(input: String): String = "${org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlatform.myPid()}|${extractor.extract(input)}"
}
