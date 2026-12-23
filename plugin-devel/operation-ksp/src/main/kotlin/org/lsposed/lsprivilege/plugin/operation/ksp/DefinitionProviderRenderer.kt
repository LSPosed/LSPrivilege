package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.Nullability
import com.google.devtools.ksp.symbol.Origin
import com.google.devtools.ksp.symbol.Variance

internal class DefinitionProviderRenderer(private val generator: CodeGenerator) {
    fun generate(type: KSClassDeclaration, service: KSClassDeclaration, constructor: KSFunctionDeclaration,
        dependencies: Dependencies): String {
        val packageName = type.packageName.asString()
        val name = requireNotNull(type.qualifiedName).asString().removePrefix("$packageName.").replace('.', '_') + "__Definitions"
        val metadata = mutableListOf<String>()
        val arguments = constructor.parameters.mapNotNull { parameter ->
            val parameterName = requireNotNull(parameter.name).asString()
            val resolved = parameter.type.resolve()
            require(!resolved.isError && resolved.declaration !is KSTypeParameter) { "Unresolved constructor dependency ${type.qualifiedName?.asString()}.$parameterName" }
            val declaredName = resolved.declaration.qualifiedName?.asString()
            // The previous single-Context adapter explicitly injected even a defaulted
            // Context. Other optional arguments retain their Kotlin default expressions.
            val legacyContext = constructor.parameters.size == 1 && declaredName == "org.lsposed.lsprivilege.plugin.api.PluginContext"
            if (parameter.hasDefault && !legacyContext) return@mapNotNull null
            val scalar = declaredName in setOf("kotlin.String", "kotlin.Int", "kotlin.Long", "kotlin.Boolean", "kotlin.Double", "kotlin.Float", "kotlin.Short", "kotlin.Byte", "kotlin.Char")
            val value = when {
                declaredName == "org.lsposed.lsprivilege.plugin.api.PluginContext" -> "input.pluginContext"
                declaredName == "kotlin.collections.List" -> {
                    val element = requireNotNull(resolved.arguments.singleOrNull()?.type?.resolve()) { "Unresolved collection dependency $parameterName" }
                    val point = element.declaration.annotations.singleOrNull {
                        it.annotationType.resolve().declaration.qualifiedName?.asString() == "org.lsposed.lsprivilege.plugin.api.ExtensionPoint"
                    }?.arguments?.singleOrNull { it.name?.asString() == "id" }?.value as? String
                    require(point != null) { "Collection dependency $parameterName needs a declared ExtensionPoint; other collection adapters are not implemented" }
                    metadata += "ConstructorDependency(${literal(parameterName)}, ${classLiteral(element)}, ${literal(point)})"
                    "input.collection(${literal(parameterName)}).map { key -> get<Any>(StringQualifier(key)) as ${renderType(element)} }"
                }
                else -> {
                    require(!scalar) {
                        "Constructor value ${type.qualifiedName?.asString()}.$parameterName needs an explicit configuration adapter; it cannot be selected by type"
                    }
                    metadata += "ConstructorDependency(${literal(parameterName)}, ${classLiteral(resolved)})"
                    "get<Any>(StringQualifier(input.dependency(${literal(parameterName)}))) as ${renderType(resolved)}"
                }
            }
            if (type.origin == Origin.JAVA) value else "`$parameterName` = $value"
        }
        val source = """
            package $packageName
            import org.lsposed.lsprivilege.plugin.api.internal.*
            import org.koin.core.qualifier.StringQualifier
            public class $name : PluginDefinitionProvider {
                override val implementationType: Class<*> get() = ${type.qualifiedName!!.asString()}::class.java
                override val serviceType: Class<*> get() = ${service.qualifiedName!!.asString()}::class.java
                override val dependencies: List<ConstructorDependency> get() = listOf(${metadata.joinToString(", ")})
                override fun definition(input: DefinitionInput): CallerDefinition = CallerDefinition(input.exactKey) {
                    ${type.qualifiedName!!.asString()}(${arguments.joinToString(", ")})
                }
            }
        """.trimIndent()
        generator.createNewFile(dependencies, packageName, name).use { it.write(source.toByteArray(Charsets.UTF_8)) }
        return "$packageName.$name"
    }

    private fun classLiteral(type: KSType): String = requireNotNull(type.declaration.qualifiedName).asString() + "::class.java"
    private fun literal(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""
    private fun renderType(type: KSType): String {
        val name = requireNotNull(type.declaration.qualifiedName).asString()
        val arguments = type.arguments.joinToString(", ") { argument ->
            argument.type?.resolve()?.let { nested ->
                (when (argument.variance) { Variance.COVARIANT -> "out "; Variance.CONTRAVARIANT -> "in "; else -> "" }) + renderType(nested)
            } ?: "*"
        }
        return name + (if (type.arguments.isEmpty()) "" else "<$arguments>") + (if (type.nullability == Nullability.NULLABLE) "?" else "")
    }
}
