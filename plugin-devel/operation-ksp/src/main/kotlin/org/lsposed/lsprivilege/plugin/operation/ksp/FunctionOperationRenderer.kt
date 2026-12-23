package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Nullability
import com.google.devtools.ksp.symbol.Visibility
import java.security.MessageDigest
import java.util.HexFormat

/** A typed language entrance; invocation never passes through a method-key dispatcher. */
internal class FunctionOperationRenderer(private val generator: CodeGenerator) {
    @OptIn(KspExperimental::class)
    fun generate(functions: List<KSFunctionDeclaration>, factories: List<KSFunctionDeclaration>,
        resolver: Resolver, contractId: String) {
        val ordered = functions.distinctBy { function ->
            val owner = function.parentDeclaration as? KSClassDeclaration
            val logicalOwner = if (owner?.isCompanionObject == true && function.annotations.any {
                it.annotationType.resolve().declaration.qualifiedName?.asString() == "kotlin.jvm.JvmStatic"
            }) owner.parentDeclaration else owner
            "${logicalOwner?.qualifiedName?.asString() ?: function.packageName.asString()}|${function.simpleName.asString()}|${resolver.mapToJvmSignature(function)}"
        }.sortedBy { it.qualifiedName!!.asString() + resolver.mapToJvmSignature(it) }
        val packageName = ordered.first().packageName.asString()
        val suffix = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(contractId.toByteArray(Charsets.UTF_8))).take(16)
        val stem = "FunctionOperation_$suffix"
        val contractName = "${stem}Contract"
        val adapterName = "${stem}Adapter"
        val providerName = "${stem}Definitions"
        val contracts = mutableSetOf<String>()
        ordered.forEach { function ->
            require(function.publiclyAccessible()) { "Operation function is not publicly accessible: ${function.qualifiedName}" }
            require(function.typeParameters.isEmpty() && function.contextParameters.isEmpty() && function.extensionReceiver == null &&
                function.parameters.none { it.hasDefault }) {
                "Generic/context/extension/default-argument Operation function entrance is not implemented: ${function.qualifiedName}"
            }
            val signature = requireNotNull(CanonicalOperationSignatures.jvmDescriptor(resolver, function)) {
                "Operation function JVM signature mapping is unavailable: ${function.qualifiedName}"
            }
            requireNotNull(resolver.getJvmName(function)) { "Operation function JVM name mapping is unavailable: ${function.qualifiedName}" }
            require(contracts.add(function.simpleName.asString() + signature)) {
                "Operation function contract has duplicate callable signatures: $contractId"
            }
        }
        val owners = ordered.filter { it.instanceMember() }.map { it.parentDeclaration as KSClassDeclaration }
            .distinctBy { it.qualifiedName!!.asString() }
        require(owners.size <= 1) { "Multiple instance receiver types in one function contract are not implemented: $contractId" }
        val owner = owners.singleOrNull()
        val factory = owner?.let { type ->
            val candidates = factories.filter { it.returnType?.resolve()?.declaration?.qualifiedName == type.qualifiedName }
            require(candidates.size <= 1) { "Function receiver factory selection needs an explicit binding adapter: ${type.qualifiedName}" }
            candidates.singleOrNull()
        }
        if (factory != null) {
            val factoryOwner = factory.parentDeclaration as? KSClassDeclaration
            require(factory.publiclyAccessible() && (factoryOwner == null || factoryOwner.classKind == ClassKind.OBJECT || Modifier.JAVA_STATIC in factory.modifiers) &&
                Modifier.SUSPEND !in factory.modifiers && factory.contextParameters.isEmpty() && factory.extensionReceiver == null && factory.typeParameters.isEmpty()) {
                "Function receiver factory adapter is not implemented: ${factory.qualifiedName}"
            }
            require(factory.returnType!!.resolve().nullability != Nullability.NULLABLE) {
                "Function receiver factory returns a nullable owner: ${factory.qualifiedName}"
            }
        }
        val constructor = owner?.takeIf { factory == null }?.let { type ->
            require(type.publiclyAccessible() && type.classKind == ClassKind.CLASS && Modifier.ABSTRACT !in type.modifiers &&
                Modifier.INNER !in type.modifiers && type.typeParameters.isEmpty()) {
                "Function receiver construction adapter is not implemented: ${type.qualifiedName}"
            }
            type.primaryConstructor?.takeIf { it.publiclyAccessible() }
                ?: type.getConstructors().filter { it.publiclyAccessible() }.singleOrNull()
                ?: error("Function receiver needs an unambiguous public constructor: ${type.qualifiedName}")
        }
        val definitions = DefinitionProviderRenderer(generator)
        val construction = owner?.let { definitions.construction(it, constructor, factory) }
        val imports = ordered.mapIndexedNotNull { index, function ->
            if (function.parentDeclaration == null) "import ${function.qualifiedName!!.asString()} as __function$index" else null
        }
        fun parameters(function: KSFunctionDeclaration): String = function.parameters.joinToString(", ") {
            "${if (it.isVararg) "vararg " else ""}`${it.name!!.asString()}`: ${definitions.renderType(it.type.resolve())}"
        }
        fun arguments(function: KSFunctionDeclaration): String = function.parameters.joinToString(", ") {
            (if (it.isVararg) "*" else "") + "`${it.name!!.asString()}`"
        }
        fun signature(function: KSFunctionDeclaration): String =
            "${if (Modifier.SUSPEND in function.modifiers) "suspend " else ""}fun `${function.simpleName.asString()}`(${parameters(function)}): ${definitions.renderType(function.returnType!!.resolve())}"
        val declarations = ordered.joinToString("\n") { signature(it) }
        val methods = ordered.mapIndexed { index, function ->
            val receiver = function.parentDeclaration as? KSClassDeclaration
            val callable = when {
                function.instanceMember() -> "receiver.`${function.simpleName.asString()}`"
                receiver == null -> "__function$index"
                else -> "${receiver.qualifiedName!!.asString()}.`${function.simpleName.asString()}`"
            }
            "override ${signature(function)} = $callable(${arguments(function)})"
        }.joinToString("\n")
        val entrances = ordered.joinToString("\n") { function ->
            "public ${signature(function).replaceFirst("fun `", "fun Operations.`")} = resolve($contractName::class.java).`${function.simpleName.asString()}`(${arguments(function)})"
        }
        val receiverParameter = owner?.let { "private val receiver: ${it.qualifiedName!!.asString()}" }.orEmpty()
        val creation = if (construction == null) "$adapterName()" else """
            val receiver = run { ${construction.expression} }
            $adapterName(receiver)
        """.trimIndent()
        val source = """
            package $packageName
            ${imports.joinToString("\n")}
            ${construction?.imports.orEmpty()}
            import org.lsposed.lsprivilege.plugin.api.Operations
            import org.lsposed.lsprivilege.plugin.api.internal.*
            import org.koin.core.qualifier.StringQualifier

            public interface $contractName {
                $declarations
            }
            public class $adapterName($receiverParameter) : $contractName {
                $methods
            }
            public class $providerName : PluginDefinitionProvider {
                override val declaredProductType: Class<*> get() = $adapterName::class.java
                override val serviceType: Class<*> get() = $contractName::class.java
                override val dependencies: List<ConstructorDependency> get() = listOf(${construction?.metadata.orEmpty().joinToString(", ")})
                override fun definition(input: DefinitionInput): CallerDefinition = CallerDefinition(input.exactKey) {
                    $creation
                }
            }
            $entrances
        """.trimIndent()
        val origins = (ordered.mapNotNull { it.containingFile } + listOfNotNull(owner?.containingFile, factory?.containingFile)).distinct()
        val dependencies = Dependencies(aggregating = true, *origins.toTypedArray())
        generator.createNewFile(dependencies, packageName, stem).use { it.write(source.toByteArray(Charsets.UTF_8)) }
        val entries = ordered.map { function ->
            CanonicalOperationSignatures.entry(contractId, function, function.kind(),
                CanonicalOperationSignatures.jvmDescriptor(resolver, function), mappedJvmName = resolver.getJvmName(function)) {
                error("Operation function return type is unresolved: ${function.qualifiedName}")
            }
        }
        StandardDsRenderer(generator).generate(StandardDsComponent(
            "$packageName.$adapterName", "$packageName.$contractName", contractId, contractId, false, null,
            CanonicalOperationSignatures.shape(entries), emptyList(), "$packageName.$providerName", "$packageName.$adapterName", false,
        ), dependencies)
    }

    private fun KSFunctionDeclaration.instanceMember(): Boolean = parentDeclaration is KSClassDeclaration &&
        (parentDeclaration as KSClassDeclaration).classKind != ClassKind.OBJECT && Modifier.JAVA_STATIC !in modifiers &&
        annotations.none { it.annotationType.resolve().declaration.qualifiedName?.asString() == "kotlin.jvm.JvmStatic" }

    private fun KSFunctionDeclaration.kind(): String = when {
        instanceMember() -> "INSTANCE"
        parentDeclaration == null -> "TOP_LEVEL"
        Modifier.JAVA_STATIC in modifiers || annotations.any { it.annotationType.resolve().declaration.qualifiedName?.asString() == "kotlin.jvm.JvmStatic" } -> "STATIC"
        (parentDeclaration as KSClassDeclaration).isCompanionObject -> "COMPANION"
        else -> "OBJECT"
    }

    private fun KSDeclaration.publiclyAccessible(): Boolean = getVisibility() == Visibility.PUBLIC &&
        (parentDeclaration?.publiclyAccessible() ?: true)
}
