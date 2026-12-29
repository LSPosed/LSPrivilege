package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.Operation

@Operation("diagnose.entry.constructor")
class DiagnoseEntryConstructor(private val operation: DiagnoseVersionOperation) {
    fun selectedVersion(): String = operation.identity()
}
