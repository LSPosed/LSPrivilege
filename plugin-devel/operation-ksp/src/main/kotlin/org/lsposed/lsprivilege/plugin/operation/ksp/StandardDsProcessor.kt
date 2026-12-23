package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.getAllSuperTypes
import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.getVisibility
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Visibility
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeParameter
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.validate

/** Explicit standard-bundle mode: no legacy package identity or Operation registry is generated. */
internal class StandardDsProcessor(private val environment: SymbolProcessorEnvironment) : SymbolProcessor {
    override val apiFeatures = object : com.google.devtools.ksp.ApiFeatures {
        override val enableContextParameters: Boolean = true
    }
    private val emitted = hashSetOf<String>()

    @OptIn(KspExperimental::class)
    override fun process(resolver: com.google.devtools.ksp.processing.Resolver): List<KSAnnotated> {
        val symbols = (resolver.getSymbolsWithAnnotation(CONTRIBUTION) +
            resolver.getSymbolsWithAnnotation(OPERATION).filter { it !is KSClassDeclaration || it.classKind != ClassKind.INTERFACE })
            .distinct().toList()
        val deferred = symbols.filterNot { it.validate(apiFeatures = apiFeatures) }
        val operationFunctions = symbols.filterIsInstance<KSFunctionDeclaration>().filter {
            it.annotation(OPERATION) != null && (it.parentDeclaration as? KSClassDeclaration)?.annotation(OPERATION) == null
        }
        val receiverNames = operationFunctions.mapNotNull { function ->
            (function.parentDeclaration as? KSClassDeclaration)?.takeIf {
                it.classKind == ClassKind.CLASS && Modifier.JAVA_STATIC !in function.modifiers && function.annotation("kotlin.jvm.JvmStatic") == null
            }?.qualifiedName?.asString()
        }.toSet()
        val factories = symbols.filterIsInstance<KSFunctionDeclaration>().filter { it.annotation(CONTRIBUTION) != null && it.annotation(OPERATION) == null }
        fun receiverOnly(symbol: KSAnnotated): Boolean {
            val type = (symbol as? KSClassDeclaration) ?: (symbol as? KSFunctionDeclaration)?.returnType?.resolve()?.declaration as? KSClassDeclaration
                ?: return false
            return type.qualifiedName?.asString() in receiverNames && type.annotation(OPERATION) == null &&
                type.getAllSuperTypes().none { it.declaration.annotation(POINT) != null || it.declaration.annotation(OPERATION) != null }
        }
        operationFunctions.groupBy { function ->
            function.annotation(OPERATION)!!.string("id").ifEmpty {
                val owner = function.parentDeclaration as? KSClassDeclaration
                if (owner?.isCompanionObject == true && function.annotation("kotlin.jvm.JvmStatic") != null)
                    owner.parentDeclaration!!.qualifiedName!!.asString() + "." + function.simpleName.asString()
                else function.qualifiedName!!.asString()
            }
        }.forEach { (id, functions) ->
            if (functions.any { it in deferred } || factories.any { it in deferred }) return@forEach
            val identity = "function:$id"
            if (identity !in emitted) try {
                FunctionOperationRenderer(environment.codeGenerator).generate(functions, factories, resolver, id)
                emitted += identity
            } catch (failure: IllegalArgumentException) {
                environment.logger.error(failure.message.orEmpty(), functions.first())
            } catch (failure: IllegalStateException) {
                environment.logger.error(failure.message.orEmpty(), functions.first())
            }
        }
        symbols.filterNot { it in deferred || (it is KSFunctionDeclaration && it.annotation(OPERATION) != null) || receiverOnly(it) }.forEach { symbol ->
            try {
                val source = symbol as? KSDeclaration ?: error("Unsupported business declaration: ${symbol.location}")
                val factory = source as? KSFunctionDeclaration
                val declaration = (source as? KSClassDeclaration) ?: factory?.returnType?.resolve()?.declaration as? KSClassDeclaration
                    ?: error("Contribution factory needs a declared business return type: ${source.qualifiedName}")
                val className = factory?.factoryIdentity(resolver) ?: declaration.binaryName()
                if (className in emitted) return@forEach
                require(factory != null || (declaration.classKind in setOf(ClassKind.CLASS, ClassKind.OBJECT) && Modifier.ABSTRACT !in declaration.modifiers &&
                    Modifier.INNER !in declaration.modifiers && declaration.typeParameters.isEmpty())) {
                    "standard DS class adapter is not implemented for $className (${declaration.classKind})"
                }
                require(declaration.isPublic()) { "standard DS implementation must be publicly accessible: $className" }
                require(source.isPublic()) { "Definition source must be publicly accessible: ${source.qualifiedName}" }
                if (factory != null) {
                    val owner = factory.parentDeclaration as? KSClassDeclaration
                    require(owner == null || owner.classKind == ClassKind.OBJECT || Modifier.JAVA_STATIC in factory.modifiers) {
                        "Contribution factory requires a top-level, object, companion or static callable: ${factory.qualifiedName}"
                    }
                    require(Modifier.SUSPEND !in factory.modifiers && factory.extensionReceiver == null && factory.contextParameters.isEmpty() && factory.typeParameters.isEmpty()) {
                        "Suspend/extension/context/generic factory adapter is not implemented: ${factory.qualifiedName}"
                    }
                    require(factory.returnType!!.resolve().nullability != com.google.devtools.ksp.symbol.Nullability.NULLABLE) {
                        "Contribution factory has a nullable business return type: ${factory.qualifiedName}"
                    }
                }
                val contribution = source.annotation(CONTRIBUTION)
                val point = contribution?.string("point").orEmpty()
                val directOperation = factory == null && declaration.annotation(OPERATION) != null
                val contracts = (sequenceOf(declaration).filter { factory != null } + declaration.getAllSuperTypes().mapNotNull { it.declaration as? KSClassDeclaration })
                    .distinctBy { it.qualifiedName?.asString() }.filter {
                        (factory != null || it.classKind == ClassKind.INTERFACE) && (it.annotation(POINT) != null || it.annotation(OPERATION) != null)
                    }.toList()
                val selected = contracts.filter { contract ->
                    point.isEmpty() || contract.contractId() == point
                }
                require(directOperation || selected.size == 1) {
                    "standard DS contribution $className needs one unambiguous declared contract; specify point (found ${selected.size})"
                }
                val contract = if (directOperation) declaration else selected.single()
                if (factory != null) require(contract.asStarProjectedType().isAssignableFrom(factory.returnType!!.resolve())) {
                    "Contribution factory return type is not assignable to ${contract.binaryName()}: ${factory.qualifiedName}"
                }
                require(point.isEmpty() || contract.contractId() == point) { "explicit point does not match published Operation: $className" }
                require(contract.isPublic()) { "standard DS service contract must be publicly accessible: ${contract.binaryName()}" }
                val extension = contract.annotation(POINT)
                val operation = contract.annotation(OPERATION)
                require(extension == null || operation == null) { "contract cannot be both ExtensionPoint and Operation: ${contract.binaryName()}" }
                val contractId = contract.contractId()
                require(contractId.isNotBlank()) { "extension point id must not be blank: ${contract.binaryName()}" }
                val shapeGaps = mutableListOf<String>()
                if (contract.typeParameters.isNotEmpty()) shapeGaps += "contract type parameters: ${contract.binaryName()}"
                contract.getAllProperties().filter { it.isPublic() }.forEach {
                    shapeGaps += "public property accessors: ${contract.binaryName()}.${it.simpleName.asString()}"
                }
                val functions = contract.getAllFunctions().filter { function ->
                    function.simpleName.asString() != "<init>" && function.isPublic() &&
                        (function.parentDeclaration as? KSClassDeclaration)?.qualifiedName?.asString() !in setOf("kotlin.Any", "java.lang.Object") &&
                        Modifier.JAVA_STATIC !in function.modifiers
                }.toList()
                functions.filter { it.typeParameters.isNotEmpty() || it.contextParameters.isNotEmpty() || it.extensionReceiver != null }.forEach {
                    shapeGaps += "generic/context/extension callable: ${contract.binaryName()}.${it.simpleName.asString()}"
                }
                val entries = if (shapeGaps.isNotEmpty()) emptyList() else functions.mapNotNull { function ->
                    val subject = "${contract.binaryName()}.${function.simpleName.asString()}"
                    val member = function.asMemberOf(contract.asStarProjectedType())
                    val types = member.parameterTypes.filterNotNull()
                    val resultType = member.returnType
                    if (member.isError || types.size != function.parameters.size || resultType == null ||
                        (types + listOfNotNull(resultType)).any { it.hasUnmappedShapeType() }) {
                        shapeGaps += "unresolved/value-class/member type mapping: $subject"
                        null
                    } else {
                        val mapped = CanonicalOperationSignatures.jvmDescriptor(resolver, function)
                        val jvmName = resolver.getJvmName(function)
                        if (mapped == null || !mapped.startsWith('(') || ')' !in mapped || "<ERROR>" in mapped || jvmName == null) {
                            shapeGaps += "KSP JVM signature mapping: $subject"
                            null
                        } else {
                            CanonicalOperationSignatures.entry(contractId, function, "INSTANCE", mapped,
                                types, resultType, jvmName) { error("DS shape return type is unresolved: $subject") }
                        }
                    }
                }
                val shape = if (shapeGaps.isNotEmpty()) null else CanonicalOperationSignatures.shape(entries.distinct())
                val constructor = if (factory != null || declaration.classKind == ClassKind.OBJECT) null else {
                    val constructors = declaration.getConstructors().filter { it.isPublic() }.toList()
                    declaration.primaryConstructor?.takeIf { it.isPublic() } ?: constructors.singleOrNull()
                        ?: error("Definition adapter needs an unambiguous public constructor: $className")
                }
                val cardinality = extension?.arguments?.singleOrNull { it.name?.asString() == "cardinality" }?.value?.let { value ->
                    when (value) {
                        is com.google.devtools.ksp.symbol.KSType -> value.declaration.simpleName.asString()
                        is com.google.devtools.ksp.symbol.KSName -> value.asString().substringAfterLast('.')
                        else -> value.toString().substringAfterLast('.')
                    }
                }
                val origins = (listOfNotNull(source.containingFile, declaration.containingFile, contract.containingFile)).distinct()
                val dependencies = Dependencies(aggregating = false, *origins.toTypedArray())
                val provider = DefinitionProviderRenderer(environment.codeGenerator).generate(declaration, contract, constructor, dependencies, className, factory)
                StandardDsRenderer(environment.codeGenerator).generate(
                    StandardDsComponent(className, contract.binaryName(), contractId,
                        contribution?.string("id").orEmpty().ifEmpty { className }, extension != null, cardinality, shape, shapeGaps.sorted(), provider,
                        declaration.binaryName(), factory != null),
                    dependencies,
                )
                emitted += className
            } catch (failure: IllegalArgumentException) {
                environment.logger.error(failure.message.orEmpty(), symbol)
            } catch (failure: IllegalStateException) {
                environment.logger.error(failure.message.orEmpty(), symbol)
            }
        }
        return deferred
    }

    private fun KSAnnotated.annotation(name: String): KSAnnotation? = annotations.singleOrNull {
        it.annotationType.resolve().declaration.qualifiedName?.asString() == name
    }

    private fun KSAnnotation.string(name: String): String = arguments.singleOrNull { it.name?.asString() == name }?.value as? String ?: ""

    private fun com.google.devtools.ksp.symbol.KSDeclaration.isPublic(): Boolean =
        getVisibility() == Visibility.PUBLIC &&
            (parentDeclaration?.isPublic() ?: true)

    private fun KSClassDeclaration.contractId(): String = annotation(POINT)?.string("id")
        ?: annotation(OPERATION)!!.string("id").ifEmpty { binaryName() }

    private fun KSType.hasUnmappedShapeType(): Boolean = isError || declaration is KSTypeParameter ||
        declaration.annotation("kotlin.jvm.JvmInline") != null ||
        arguments.any { it.type?.resolve()?.hasUnmappedShapeType() == true }

    private fun KSClassDeclaration.binaryName(): String = (parentDeclaration as? KSClassDeclaration)?.let {
        it.binaryName() + "$" + simpleName.asString()
    } ?: requireNotNull(qualifiedName?.asString()) { "local contribution classes have no stable DS implementation name" }

    @OptIn(KspExperimental::class)
    private fun KSFunctionDeclaration.factoryIdentity(resolver: com.google.devtools.ksp.processing.Resolver): String {
        val signature = requireNotNull(resolver.mapToJvmSignature(this)) { "Factory JVM signature is unresolved: $qualifiedName" }
        val identity = "${qualifiedName!!.asString()}|${resolver.getJvmName(this)}|$signature"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(Charsets.UTF_8))
        return qualifiedName!!.asString() + "__Factory_" + java.util.HexFormat.of().formatHex(digest).take(16)
    }

    private companion object {
        const val API = "org.lsposed.lsprivilege.plugin.api."
        const val CONTRIBUTION = API + "Contribution"
        const val POINT = API + "ExtensionPoint"
        const val OPERATION = API + "Operation"
    }
}
