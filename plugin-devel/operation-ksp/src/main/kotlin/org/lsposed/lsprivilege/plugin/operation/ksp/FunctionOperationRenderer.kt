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
        resolver: Resolver, contractId: String, projection: DeclarationProjectionWriter, bindingNames: Map<String, String>) {
        val definitions = DefinitionProviderRenderer(generator)
        fun sourceSignature(function: KSFunctionDeclaration): String = buildString {
            append(function.simpleName.asString())
            append("|extension:").append(function.extensionReceiver?.resolve()?.let(definitions::renderType))
            append("|context:").append(function.contextParameters.joinToString { definitions.renderType(it.type.resolve()) })
            append("|types:").append(function.typeParameters.joinToString { parameter ->
                parameter.name.asString() + ":" + parameter.bounds.joinToString { definitions.renderType(it.resolve()) }
            })
            append("|parameters:").append(function.parameters.joinToString {
                "${it.isVararg}:" + definitions.renderType(it.type.resolve())
            })
        }
        fun declarationKey(function: KSFunctionDeclaration): String {
            val owner = function.parentDeclaration as? KSClassDeclaration
            val logicalOwner = if (owner?.isCompanionObject == true && function.annotations.any {
                it.annotationType.resolve().declaration.qualifiedName?.asString() == "kotlin.jvm.JvmStatic"
            }) owner.parentDeclaration else owner
            return "${logicalOwner?.qualifiedName?.asString() ?: function.packageName.asString()}|${sourceSignature(function)}"
        }
        val ordered = functions.distinctBy(::declarationKey).sortedBy(::declarationKey)
        val packageName = ordered.first().packageName.asString()
        val suffix = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
            .digest(contractId.toByteArray(Charsets.UTF_8)))
        val stem = "FunctionOperation_$suffix"
        val contractName = "${stem}Contract"
        val adapterName = "${stem}Adapter"
        val providerName = "${stem}Definitions"
        val contracts = mutableSetOf<String>()
        ordered.forEach { function ->
            require(function.publiclyAccessible()) { "Operation function is not publicly accessible: ${function.qualifiedName}" }
            require(function.typeParameters.none { it.isReified } && Modifier.INLINE !in function.modifiers) {
                "Inline/reified Operation function entrance is not implemented: ${function.qualifiedName}"
            }
            require(function.contextParameters.all { it.name != null && it.name!!.asString() != "_" }) {
                "Anonymous context parameter forwarding is not implemented: ${function.qualifiedName}"
            }
            require(contracts.add(sourceSignature(function))) {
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
        val construction = owner?.let { definitions.construction(it, constructor, factory) }
        val reservedNames = ordered.flatMap { function ->
            function.parameters.mapNotNull { it.name?.asString() } +
                function.contextParameters.mapNotNull { it.name?.asString() } + function.typeParameters.map { it.name.asString() }
        }.toMutableSet()
        fun allocateName(base: String): String {
            var candidate = base
            var index = 0
            while (!reservedNames.add(candidate)) candidate = "${base}_${++index}"
            return candidate
        }
        val dispatchField = allocateName("__operationReceiver")
        val extensionNames = ordered.associateWith { function ->
            function.extensionReceiver?.let { allocateName("receiver") }
        }
        val sourceNames = ordered.indices.associateWith { allocateName("__function$it") }
        val imports = ordered.mapIndexedNotNull { index, function ->
            if (function.parentDeclaration == null) "import ${function.qualifiedName!!.asString()} as ${sourceNames.getValue(index)}" else null
        }
        fun defaultName(function: KSFunctionDeclaration): String = "__default_" +
            HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                .digest(sourceSignature(function).toByteArray(Charsets.UTF_8)))
        fun maskCount(function: KSFunctionDeclaration): Int =
            (function.parameters.size + (if (function.extensionReceiver == null) 0 else 1) + 31) / 32
        fun parameters(function: KSFunctionDeclaration, defaults: Boolean = false): String = buildList {
            function.extensionReceiver?.let { add("`${extensionNames.getValue(function)}`: ${definitions.renderType(it.resolve())}") }
            function.parameters.forEach { parameter ->
                val default = if (defaults && parameter.hasDefault)
                    " = error(\"Operation default bridge requires the SDK compiler plugin\")" else ""
                add("${if (parameter.isVararg) "vararg " else ""}`${parameter.name!!.asString()}`: ${definitions.renderType(parameter.type.resolve())}$default")
            }
        }.joinToString(", ")
        fun arguments(function: KSFunctionDeclaration, includeReceiver: Boolean, named: Boolean = true): String = buildList {
            function.contextParameters.forEach { add("`${it.name!!.asString()}` = `${it.name!!.asString()}`") }
            if (includeReceiver) extensionNames[function]?.let { add("`$it` = `$it`") }
            function.parameters.forEach {
                val name = it.name!!.asString()
                add(if (named) "`$name` = `$name`" else (if (it.isVararg) "*" else "") + "`$name`")
            }
        }.joinToString(", ")
        fun typeArguments(function: KSFunctionDeclaration): String = if (function.typeParameters.isEmpty()) "" else
            function.typeParameters.joinToString(", ", "<", ">") { "`${it.name.asString()}`" }
        fun bounds(function: KSFunctionDeclaration): String {
            val clauses = function.typeParameters.flatMap { parameter -> parameter.bounds.map {
                "`${parameter.name.asString()}` : ${definitions.renderType(it.resolve())}"
            }.toList() }
            return if (clauses.isEmpty()) "" else clauses.joinToString(", ", " where ")
        }
        fun signature(function: KSFunctionDeclaration, overriding: Boolean = false, invoking: Boolean = false): String = buildString {
            if (function.contextParameters.isNotEmpty()) append(function.contextParameters.joinToString(", ", "context(", ")\n") {
                "`${it.name!!.asString()}`: ${definitions.renderType(it.type.resolve())}"
            })
            append(if (overriding) "override " else if (invoking) "public operator " else "")
            if (Modifier.SUSPEND in function.modifiers) append("suspend ")
            append("fun ").append(typeArguments(function).let { if (it.isEmpty()) "" else "$it " })
            val name = if (invoking) "invoke" else function.simpleName.asString()
            append("`$name`(${parameters(function, defaults = invoking)}): ${definitions.renderType(function.returnType!!.resolve())}")
            append(bounds(function))
        }
        val defaults = ordered.filter { function -> function.parameters.any { it.hasDefault } }
        val maskNames = defaults.associateWith { function ->
            (0 until maskCount(function)).map { allocateName("__defaultMask$it") }
        }
        fun bridgeSignature(function: KSFunctionDeclaration, overriding: Boolean = false): String {
            val masks = maskNames.getValue(function).joinToString(", ") { "`$it`: kotlin.Int" }
            return signature(function, overriding).replace(
                "`${function.simpleName.asString()}`(${parameters(function)})",
                "`${defaultName(function)}`(${parameters(function)}, $masks)",
            )
        }
        val declarations = (ordered.map { signature(it) } + defaults.map { bridgeSignature(it) }).joinToString("\n")
        val defaultMethods = defaults.joinToString("\n") { function ->
            """
                @GeneratedOperationDefault("provider", "${function.simpleName.asString()}", ${function.parameters.size}, ${if (function.extensionReceiver == null) 0 else 1}, ${Modifier.SUSPEND in function.modifiers})
                ${bridgeSignature(function, overriding = true)} = error("Operation default bridge requires the SDK compiler plugin")
            """.trimIndent()
        }
        val methods = ordered.mapIndexed { index, function ->
            val receiver = function.parentDeclaration as? KSClassDeclaration
            val extensionName = extensionNames[function]
            val callable = when {
                extensionName != null && receiver == null -> "`$extensionName`.${sourceNames.getValue(index)}"
                extensionName != null -> "`$extensionName`.`${function.simpleName.asString()}`"
                function.instanceMember() -> "this.`$dispatchField`.`${function.simpleName.asString()}`"
                receiver == null -> sourceNames.getValue(index)
                else -> "${receiver.qualifiedName!!.asString()}.`${function.simpleName.asString()}`"
            }
            val call = "$callable${typeArguments(function)}(${arguments(function, includeReceiver = false, named = function.origin != com.google.devtools.ksp.symbol.Origin.JAVA)})"
            val body = if (extensionName != null && receiver != null) {
                val dispatch = if (function.instanceMember()) "this.`$dispatchField`" else receiver.qualifiedName!!.asString()
                "with($dispatch) { $call }"
            } else call
            "${signature(function, overriding = true)} = $body"
        }.joinToString("\n")
        val callableTypes = mutableListOf<String>()
        val entrances = ordered.groupBy { it.simpleName.asString() }.entries.joinToString("\n") { (name, overloads) ->
            val entrance = bindingNames.getValue(name)
            val single = overloads.singleOrNull()
            val functionValue = single != null && single.typeParameters.isEmpty() && single.contextParameters.isEmpty() &&
                single.parameters.none { it.isVararg || it.hasDefault }
            val target = allocateName("__boundOperation")
            val returnType: String
            val bound: String
            if (functionValue) {
                val function = requireNotNull(single)
                val inputs = buildList {
                    function.extensionReceiver?.let { add(definitions.renderType(it.resolve())) }
                    function.parameters.forEach { add(definitions.renderType(it.type.resolve())) }
                }
                returnType = (if (Modifier.SUSPEND in function.modifiers) "suspend " else "") +
                    inputs.joinToString(", ", "(", ") -> ") + definitions.renderType(function.returnType!!.resolve())
                bound = "`$target`::`$name`"
            } else {
                val callableName = "${stem}Bound_" + HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(name.toByteArray(Charsets.UTF_8)))
                val invocations = overloads.joinToString("\n") { function ->
                    val annotation = if (function in defaults) "@GeneratedOperationDefault(\"caller\", \"${defaultName(function)}\", ${function.parameters.size}, ${if (function.extensionReceiver == null) 0 else 1}, ${Modifier.SUSPEND in function.modifiers})\n" else ""
                    "$annotation${signature(function, invoking = true)} = this.`$target`.`$name`${typeArguments(function)}(${arguments(function, includeReceiver = true)})"
                }
                callableTypes += "public class $callableName internal constructor(private val `$target`: $contractName) {\n$invocations\n}"
                returnType = callableName
                bound = "$callableName(`$target`)"
            }
            """
                public fun Operations.`$entrance`(): $returnType {
                    val `$target` = this.resolve($contractName::class.java)
                    return $bound
                }
                public fun Operations.`${entrance}OrNull`(): ($returnType)? {
                    val `$target` = this.resolveOrNull($contractName::class.java) ?: return null
                    return $bound
                }
            """.trimIndent()
        }
        val receiverParameter = owner?.let { "private val `$dispatchField`: ${it.qualifiedName!!.asString()}" }.orEmpty()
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

            public interface $contractName {
                $declarations
            }
            public class $adapterName($receiverParameter) : $contractName {
                $methods
                $defaultMethods
            }
            public class $providerName : PluginDefinitionProvider {
                override val publicationId: String get() = "$packageName.$adapterName"
                override val declaredProductType: Class<*> get() = $adapterName::class.java
                override val serviceType: Class<*> get() = $contractName::class.java
                override val dependencies: List<ConstructorDependency> get() = listOf(${construction?.metadata.orEmpty().joinToString(", ")})
                override fun definition(input: DefinitionInput): CallerDefinition = CallerDefinition(input.exactKey) { lookup ->
                    $creation
                }
            }
            ${callableTypes.joinToString("\n")}
            $entrances
        """.trimIndent()
        val origins = (ordered.mapNotNull { it.containingFile } + listOfNotNull(owner?.containingFile, factory?.containingFile)).distinct()
        val dependencies = Dependencies(aggregating = true, *origins.toTypedArray())
        generator.createNewFile(dependencies, packageName, stem).use { it.write(source.toByteArray(Charsets.UTF_8)) }
        val shapeGaps = mutableListOf<String>()
        val entries = ordered.mapNotNull { function ->
            val subject = function.qualifiedName!!.asString()
            if (function.typeParameters.isNotEmpty()) shapeGaps += "generic parameters/bounds not projected: $subject"
            if (function.extensionReceiver != null) shapeGaps += "extension receiver JVM mapping: $subject"
            if (function.contextParameters.isNotEmpty()) shapeGaps += "context parameter JVM mapping: $subject"
            val descriptor = CanonicalOperationSignatures.jvmDescriptor(resolver, function)
            val jvmName = resolver.getJvmName(function)
            if (descriptor == null || jvmName == null) {
                if (function.typeParameters.isEmpty() && function.extensionReceiver == null && function.contextParameters.isEmpty())
                    shapeGaps += "KSP JVM signature mapping: $subject"
                null
            } else CanonicalOperationSignatures.entry(contractId, function, function.kind(), descriptor,
                mappedJvmName = jvmName) { error("Operation function return type is unresolved: $subject") }
        }
        val component = DefinitionProviderPublication(
            "$packageName.$adapterName", "$packageName.$contractName", contractId, contractId, false, null,
            if (shapeGaps.isEmpty()) CanonicalOperationSignatures.shape(entries) else null, shapeGaps.distinct().sorted(),
            "$packageName.$providerName", "$packageName.$adapterName", false,
            defaultArguments = defaults.map { function ->
                sourceSignature(function) + "|defaults:" + function.parameters.mapIndexedNotNull { index, parameter ->
                    index.takeIf { parameter.hasDefault }
                }.joinToString(",")
            }.sorted(),
        )
        projection.publication(component, ordered.first(), null, ordered)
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
