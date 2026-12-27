package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.optional.failing", domains = [ExecutionDomain.APP_UID])
class DiagnoseFailingOperation {
    init {
        error("Diagnose optional constructor failure")
    }

    fun read(): String = "unreachable"
}
