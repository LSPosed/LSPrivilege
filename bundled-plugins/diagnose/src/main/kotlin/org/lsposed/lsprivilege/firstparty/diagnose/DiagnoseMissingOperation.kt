package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.optional.missing")
interface DiagnoseMissingOperation {
    fun read(): String
}
