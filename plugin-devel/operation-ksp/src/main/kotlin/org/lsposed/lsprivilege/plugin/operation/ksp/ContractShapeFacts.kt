package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.*

internal data class ContractShapeFacts(val value: String?, val gaps: List<String>, val functions: List<KSFunctionDeclaration>)

@OptIn(KspExperimental::class)
internal fun contractShapeFacts(contract: KSClassDeclaration, id: String, type: String, resolver: Resolver): ContractShapeFacts {
    fun KSDeclaration.isPublic(): Boolean = getVisibility() == Visibility.PUBLIC && (parentDeclaration?.isPublic() ?: true)
    fun KSType.unmapped(): Boolean = isError || declaration is KSTypeParameter ||
        declaration.annotations.any { it.annotationType.resolve().declaration.qualifiedName?.asString() == "kotlin.jvm.JvmInline" } ||
        arguments.any { it.type?.resolve()?.unmapped() == true }
    val gaps = mutableListOf<String>()
    if (contract.typeParameters.isNotEmpty()) gaps += "contract type parameters: $type"
    contract.getAllProperties().filter { it.isPublic() }.forEach { gaps += "public property accessors: $type.${it.simpleName.asString()}" }
    val functions = contract.getAllFunctions().filter {
        it.simpleName.asString() != "<init>" && it.isPublic() && Modifier.JAVA_STATIC !in it.modifiers &&
            (it.parentDeclaration as? KSClassDeclaration)?.qualifiedName?.asString() !in setOf("kotlin.Any", "java.lang.Object")
    }.toList()
    functions.filter { it.typeParameters.isNotEmpty() || it.contextParameters.isNotEmpty() || it.extensionReceiver != null }.forEach {
        gaps += "generic/context/extension callable: $type.${it.simpleName.asString()}"
    }
    val entries = if (gaps.isNotEmpty()) emptyList() else functions.mapNotNull { function ->
        val subject = "$type.${function.simpleName.asString()}"
        val member = function.asMemberOf(contract.asStarProjectedType())
        val types = member.parameterTypes.filterNotNull()
        val result = member.returnType
        if (member.isError || types.size != function.parameters.size || result == null || (types + listOfNotNull(result)).any { it.unmapped() }) {
            gaps += "unresolved/value-class/member type mapping: $subject"
            null
        } else {
            val mapped = CanonicalOperationSignatures.jvmDescriptor(resolver, function)
            val name = resolver.getJvmName(function)
            if (mapped == null || !mapped.startsWith('(') || ')' !in mapped || "<ERROR>" in mapped || name == null) {
                gaps += "KSP JVM signature mapping: $subject"
                null
            } else CanonicalOperationSignatures.entry(id, function, "INSTANCE", mapped, types, result, name) {
                error("DS shape return type is unresolved: $subject")
            }
        }
    }
    return ContractShapeFacts(if (gaps.isEmpty()) CanonicalOperationSignatures.shape(entries.distinct()) else null, gaps.distinct().sorted(), functions)
}
