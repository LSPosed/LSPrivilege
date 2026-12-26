package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.compareVersions", domains = [ExecutionDomain.APP_UID])
class DiagnoseVersionComparison(private val first: DiagnoseCallerA, private val second: DiagnoseCallerB) {
    suspend fun resourceCount(): Int = first.resourceCount()
    suspend fun compare(): List<String> = listOf(first.read(), second.read())
    fun identities(): List<String> = listOf(first.identity(), second.identity())
    fun sameContract(): Boolean = first.contractType() === second.contractType()
    fun separateImplementations(): Boolean = first.implementationType() !== second.implementationType()
}
