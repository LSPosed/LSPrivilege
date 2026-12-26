package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.caller.a", domains = [ExecutionDomain.APP_UID])
class DiagnoseCallerA(private val operation: DiagnoseVersionOperation) {
    suspend fun resourceCount(): Int = operation.resourceCount()
    suspend fun read(): String = operation.snapshot()
    fun identity(): String = operation.identity()
    fun contractType(): Class<*> = DiagnoseVersionOperation::class.java
    fun implementationType(): Class<*> = operation.javaClass
}
