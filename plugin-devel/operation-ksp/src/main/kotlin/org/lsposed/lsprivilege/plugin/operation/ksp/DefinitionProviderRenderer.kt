package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.Nullability
import com.google.devtools.ksp.symbol.Origin
import com.google.devtools.ksp.symbol.Variance

internal class DefinitionProviderRenderer(private val generator: CodeGenerator) {
    fun generate(type: KSClassDeclaration, service: KSClassDeclaration, constructor: KSFunctionDeclaration?,
        dependencies: Dependencies, identity: String, factory: KSFunctionDeclaration? = null,
        resourceReader: ResourceReaderFacts? = null, resourceCodec: ResourceCodecFacts? = null): String {
        val declarationSource = factory ?: type
        val packageName = declarationSource.packageName.asString()
        val stableSuffix = java.security.MessageDigest.getInstance("SHA-256")
            .digest(identity.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it.toInt() and 0xff) }
        val name = identity.removePrefix("$packageName.")
            .replace(Regex("[^A-Za-z0-9_]"), "_") + "__Definitions_$stableSuffix"
        val construction = construction(type, constructor, factory)
        val source = """
            package $packageName
            ${construction.imports}
            import org.lsposed.lsprivilege.plugin.api.internal.*
            public class $name : PluginDefinitionProvider {
                override val publicationId: String get() = ${literal(identity)}
                override val declaredProductType: Class<*> get() = ${type.qualifiedName!!.asString()}::class.java
                override val serviceType: Class<*> get() = ${service.qualifiedName!!.asString()}::class.java
                override val dependencies: List<ConstructorDependency> get() = listOf(${construction.metadata.joinToString(", ")})
                ${resourceReader?.let { "override fun resourceReaderTypes(): ResourceReaderTypes = ResourceReaderTypes(kotlin.reflect.typeOf<${renderType(it.keyType)}>(), kotlin.reflect.typeOf<${renderType(it.valueType)}>())" }.orEmpty()}
                ${resourceCodec?.let { "override fun resourceCodecType(): kotlin.reflect.KType = kotlin.reflect.typeOf<${renderType(it.valueType)}>()" }.orEmpty()}
                override fun definition(input: DefinitionInput): CallerDefinition = CallerDefinition(input.exactKey) { lookup ->
                    ${construction.expression}
                }
            }
        """.trimIndent()
        generator.createNewFile(dependencies, packageName, name).use { it.write(source.toByteArray(Charsets.UTF_8)) }
        return "$packageName.$name"
    }

    internal data class Construction(val metadata: List<String>, val imports: String, val expression: String)

    internal fun construction(type: KSClassDeclaration, constructor: KSFunctionDeclaration?,
        factory: KSFunctionDeclaration? = null): Construction {
        val declarationSource = factory ?: type
        val metadata = mutableListOf<String>()
        val parameters = factory?.parameters ?: constructor?.parameters.orEmpty()
        val values = parameters.map { parameter ->
            val parameterName = requireNotNull(parameter.name).asString()
            val resolved = parameter.type.resolve()
            require(!resolved.isError && resolved.declaration !is KSTypeParameter) { "Unresolved constructor dependency ${type.qualifiedName?.asString()}.$parameterName" }
            val declaredName = resolved.declaration.qualifiedName?.asString()
            // The previous single-Context adapter explicitly injected even a defaulted
            // Context. Other optional arguments retain their Kotlin default expressions.
            val legacyContext = parameters.size == 1 && declaredName == "org.lsposed.lsprivilege.plugin.api.PluginContext"
            if (parameter.hasDefault && !legacyContext) return@map null
            val scalar = declaredName in setOf("kotlin.String", "kotlin.Int", "kotlin.Long", "kotlin.Boolean", "kotlin.Double", "kotlin.Float", "kotlin.Short", "kotlin.Byte", "kotlin.Char")
            when {
                declaredName == "org.lsposed.lsprivilege.plugin.api.PluginContext" -> "input.pluginContext"
                declaredName == "kotlin.collections.List" -> {
                    val element = requireNotNull(resolved.arguments.singleOrNull()?.type?.resolve()) { "Unresolved collection dependency $parameterName" }
                    val point = element.declaration.annotations.singleOrNull {
                        it.annotationType.resolve().declaration.qualifiedName?.asString() == "org.lsposed.lsprivilege.plugin.api.ExtensionPoint"
                    }?.arguments?.singleOrNull { it.name?.asString() == "id" }?.value as? String
                    require(point != null) { "Collection dependency $parameterName needs a declared ExtensionPoint; other collection adapters are not implemented" }
                    metadata += "ConstructorDependency(${literal(parameterName)}, ${classLiteral(element)}, ${literal(point)})"
                    "input.collection(${literal(parameterName)}).map { key -> lookup.get(key) as ${renderType(element)} }"
                }
                else -> {
                    require(!scalar) {
                        "Constructor value ${type.qualifiedName?.asString()}.$parameterName needs an explicit configuration adapter; it cannot be selected by type"
                    }
                    metadata += "ConstructorDependency(${literal(parameterName)}, ${classLiteral(resolved)})"
                    "lookup.get(input.dependency(${literal(parameterName)})) as ${renderType(resolved)}"
                }
            }
        }
        val arguments = parameters.zip(values).mapNotNull { (parameter, value) ->
            value?.let { if (declarationSource.origin == Origin.JAVA) it else "`${parameter.name!!.asString()}` = $it" }
        }
        val expression = factory?.callableExpression() ?: type.qualifiedName!!.asString()
        val needsDefaultBridge = factory != null && parameters.any { it.hasDefault }
        val factoryImport = if (needsDefaultBridge && factory!!.parentDeclaration == null)
            "import ${factory.qualifiedName!!.asString()} as __selectedFactory" else ""
        val creation = when {
            needsDefaultBridge -> {
                val resultType = renderType(factory!!.returnType!!.resolve())
                val reference = (factory.parentDeclaration as? KSClassDeclaration)?.let {
                    "${it.qualifiedName!!.asString()}::`${factory.simpleName.asString()}`"
                } ?: "::__selectedFactory"
                val supplied = values.filterNotNull()
                val callableType = parameters.joinToString(", ", "(", ") -> $resultType") {
                    renderType(it.type.resolve())
                }
                val indexes = values.mapIndexedNotNull { index, value -> index.takeIf { value != null } }.joinToString(",")
                """
                    val callable: $callableType = $reference
                    invokeDefaultFactory<$resultType>(callable, "$indexes"${supplied.joinToString("") { ", ($it)" }})
                """.trimIndent()
            }
            factory == null && type.classKind == ClassKind.OBJECT -> expression
            else -> "$expression(${arguments.joinToString(", ")})"
        }
        return Construction(metadata, factoryImport, creation)
    }

    private fun KSFunctionDeclaration.callableExpression(): String {
        val owner = parentDeclaration as? KSClassDeclaration
        val jvmStatic = annotations.any { it.annotationType.resolve().declaration.qualifiedName?.asString() == "kotlin.jvm.JvmStatic" }
        val prefix = when {
            owner == null -> packageName.asString()
            owner.isCompanionObject && jvmStatic -> requireNotNull(owner.parentDeclaration?.qualifiedName).asString()
            else -> requireNotNull(owner.qualifiedName).asString()
        }
        return (if (prefix.isEmpty()) "" else "$prefix.") + "`${simpleName.asString()}`"
    }

    private fun classLiteral(type: KSType): String = requireNotNull(type.declaration.qualifiedName).asString() + "::class.java"
    private fun literal(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""
    internal fun renderType(type: KSType): String {
        val name = if (type.declaration is KSTypeParameter) "`${type.declaration.simpleName.asString()}`"
            else requireNotNull(type.declaration.qualifiedName).asString()
        val arguments = type.arguments.joinToString(", ") { argument ->
            argument.type?.resolve()?.let { nested ->
                (when (argument.variance) { Variance.COVARIANT -> "out "; Variance.CONTRAVARIANT -> "in "; else -> "" }) + renderType(nested)
            } ?: "*"
        }
        // An unconstrained T can hold null without being spelled T? in the declaration.
        val nullable = if (type.declaration is KSTypeParameter) type.isMarkedNullable else type.nullability == Nullability.NULLABLE
        return name + (if (type.arguments.isEmpty()) "" else "<$arguments>") + (if (nullable) "?" else "")
    }
}
