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
import com.google.devtools.ksp.KspExperimental
import com.google.devtools.ksp.validate

/** Explicit standard-bundle mode: no legacy package identity or Operation registry is generated. */
internal class StandardDsProcessor(private val environment: SymbolProcessorEnvironment) : SymbolProcessor {
    override val apiFeatures = object : com.google.devtools.ksp.ApiFeatures {}
    private val emitted = hashSetOf<String>()

    @OptIn(KspExperimental::class)
    override fun process(resolver: com.google.devtools.ksp.processing.Resolver): List<KSAnnotated> {
        val symbols = (resolver.getSymbolsWithAnnotation(CONTRIBUTION) +
            resolver.getSymbolsWithAnnotation(OPERATION).filter { it is KSClassDeclaration && it.classKind != ClassKind.INTERFACE })
            .distinct().toList()
        val deferred = symbols.filterNot { it.validate(apiFeatures = apiFeatures) }
        symbols.filterNot { it in deferred }.forEach { symbol ->
            try {
                val declaration = symbol as? KSClassDeclaration
                    ?: error("standard DS generation has no factory-function adapter yet; contribution ${symbol.location}")
                val className = declaration.binaryName()
                if (className in emitted) return@forEach
                require(declaration.classKind == ClassKind.CLASS && Modifier.ABSTRACT !in declaration.modifiers &&
                    Modifier.INNER !in declaration.modifiers && declaration.typeParameters.isEmpty()) {
                    "standard DS class adapter is not implemented for $className (${declaration.classKind})"
                }
                require(declaration.isPublic()) { "standard DS implementation must be publicly accessible: $className" }
                val contribution = declaration.annotation(CONTRIBUTION)
                val point = contribution?.string("point").orEmpty()
                val directOperation = declaration.annotation(OPERATION) != null
                val contracts = declaration.getAllSuperTypes().mapNotNull { it.declaration as? KSClassDeclaration }
                    .distinctBy { it.qualifiedName?.asString() }.filter {
                        it.classKind == ClassKind.INTERFACE && (it.annotation(POINT) != null || it.annotation(OPERATION) != null)
                    }.toList()
                val selected = contracts.filter { contract ->
                    point.isEmpty() || contract.contractId() == point
                }
                require(directOperation || selected.size == 1) {
                    "standard DS contribution $className needs one unambiguous declared contract; specify point (found ${selected.size})"
                }
                val contract = if (directOperation) declaration else selected.single()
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
                val constructors = declaration.getConstructors().filter { it.isPublic() }.filter { constructor ->
                    constructor.parameters.isEmpty() ||
                        (constructor.parameters.size == 1 && constructor.parameters.single().type.resolve().declaration.qualifiedName?.asString() == CONTEXT) ||
                        (constructor.parameters.all { it.hasDefault } &&
                            (constructor == declaration.primaryConstructor || constructor.annotation("kotlin.jvm.JvmOverloads") != null))
                }.toList()
                require(constructors.size == 1) {
                    "standard DS constructor adapter needs one public no-argument or PluginContext constructor: $className; other constructor injection adapters are not implemented yet"
                }
                val usesContext = constructors.single().parameters.singleOrNull()?.type?.resolve()?.declaration?.qualifiedName?.asString() == CONTEXT
                val cardinality = extension?.arguments?.singleOrNull { it.name?.asString() == "cardinality" }?.value?.let { value ->
                    when (value) {
                        is com.google.devtools.ksp.symbol.KSType -> value.declaration.simpleName.asString()
                        is com.google.devtools.ksp.symbol.KSName -> value.asString().substringAfterLast('.')
                        else -> value.toString().substringAfterLast('.')
                    }
                }
                val origins = (listOfNotNull(declaration.containingFile, contract.containingFile)).distinct()
                StandardDsRenderer(environment.codeGenerator).generate(
                    StandardDsComponent(className, contract.binaryName(), contractId,
                        contribution?.string("id").orEmpty().ifEmpty { className }, extension != null, usesContext, cardinality, shape, shapeGaps.sorted()),
                    Dependencies(aggregating = false, *origins.toTypedArray()),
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

    private companion object {
        const val API = "org.lsposed.lsprivilege.plugin.api."
        const val CONTRIBUTION = API + "Contribution"
        const val POINT = API + "ExtensionPoint"
        const val OPERATION = API + "Operation"
        const val CONTEXT = API + "PluginContext"
    }
}
