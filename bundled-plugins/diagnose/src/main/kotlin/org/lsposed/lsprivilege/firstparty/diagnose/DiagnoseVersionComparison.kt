package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.compareVersions", domains = [ExecutionDomain.APP_UID])
class DiagnoseVersionComparison(private val first: DiagnoseCallerA, private val second: DiagnoseCallerB, private val context: PluginContext) {
    fun optionalAmbiguity(): String? = runCatching {
        context.operations.resolveOrNull<DiagnoseVersionOperation>()
    }.exceptionOrNull()?.message

    suspend fun resourceVersions(): List<String> {
        val library = context.resourceLibrary
        val result = library.read<DiagnosePlanHeading>(key = "version")
        check(result is ResourceReadResult.Ambiguous && result.candidates.size == 2) { "$result" }
        return result.candidates.map { source ->
            val read = library.read<DiagnosePlanHeading>(key = "version", source = source)
            check(read is ResourceReadResult.Value) { "$read" }
            check(read.source === source)
            read.value.displayName
        }.sorted()
    }

    fun jnaSnapshots(): List<String> = listOf(first.jnaSnapshot(), second.jnaSnapshot())

    fun nativeSnapshots(): List<String> = listOf(first.nativeSnapshot(), second.nativeSnapshot())

    fun selfReturns(): List<String> = listOf(first.selfReturns(), second.selfReturns())

    fun peerIdentities(): List<String> {
        val a = first.operationInstance()
        val b = second.operationInstance()
        check(a.peerIdentity() == first.identity())
        check(b.peerIdentity() == second.identity())
        return listOf(a.peerIdentity(b), b.peerIdentity(a))
    }

    fun nestedValues(): List<String> {
        val a = first.operationInstance()
        val b = second.operationInstance()
        val firstValue = a.publicValue()
        val secondValue = b.publicValue()
        check(firstValue.javaClass === secondValue.javaClass)
        check(firstValue.javaClass === DiagnoseVersionOperation.PublicValue::class.java)
        check(DiagnoseVersionOperation::class.java.declaredClasses.contains(firstValue.javaClass))
        check(a.publicIdentity() == first.identity())
        check(b.publicIdentity() == second.identity())
        return listOf(a.publicIdentity(secondValue), b.publicIdentity(firstValue))
    }

    fun resourceContracts(): List<String> = listOf(first.resourceContract(), second.resourceContract())

    fun fieldValues(): List<String> = listOf(first.fieldValue(), second.fieldValue())

    fun singletons(): List<Any> = listOf(first.singletonIdentity(), second.singletonIdentity())
    suspend fun singletonSnapshots(): List<String> = listOf(first.singletonSnapshot(), second.singletonSnapshot())

    suspend fun classDefaults(): List<List<String>> = listOf(first.classDefaults(), second.classDefaults())

    suspend fun boundFunctions(): List<List<String>> = listOf(first.boundFunctions(), second.boundFunctions())

    suspend fun resourceCount(): Int = first.resourceCount()
    suspend fun compare(): List<String> = listOf(first.read(), second.read())
    fun identities(): List<String> = listOf(first.identity(), second.identity())
    fun sameContract(): Boolean = first.contractType() === second.contractType()
    fun separateImplementations(): Boolean = first.implementationType() !== second.implementationType()
}
