package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext

/** Small local extraction fixture; no kernel or external tool behavior is implied. */
@Operation("diagnose.extractor")
class DiagnoseExtractor(private val context: PluginContext) {
    fun externalType(): Class<androidx.compose.material3.ColorScheme> = androidx.compose.material3.ColorScheme::class.java

    data class Input(val text: String)

    fun normalize(input: Input, trim: Boolean = true, map: (String) -> String = { it }): Input =
        input.copy(text = map(if (trim) input.text.trim() else input.text))

    fun extract(input: String): String {
        require(input.isNotBlank()) { "empty extraction input" }
        return "${context.plugin.release.version}|${org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlatform.myPid()}|${input.trim()}"
    }
}
