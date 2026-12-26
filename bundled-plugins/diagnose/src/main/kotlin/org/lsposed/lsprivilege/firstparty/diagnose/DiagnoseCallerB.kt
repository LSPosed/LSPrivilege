package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.caller.b", domains = [ExecutionDomain.APP_UID])
class DiagnoseCallerB(private val operation: DiagnoseVersionOperation) {
    suspend fun read(): String = operation.snapshot()
    fun identity(): String = operation.identity()
    fun contractType(): Class<*> = DiagnoseVersionOperation::class.java
    fun implementationType(): Class<*> = operation.javaClass
}
