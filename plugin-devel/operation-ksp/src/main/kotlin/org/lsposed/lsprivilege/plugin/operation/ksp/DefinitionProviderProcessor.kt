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

/** Projects business declarations to direct caller-owned definition providers. */
internal class DefinitionProviderProcessor(private val environment: SymbolProcessorEnvironment) : SymbolProcessor {
    override val apiFeatures = object : com.google.devtools.ksp.ApiFeatures {
        override val enableContextParameters: Boolean = true
    }
    private val emitted = hashSetOf<String>()
    private val projection = DeclarationProjectionWriter(environment.codeGenerator)
    private var failed = false
    private var pending = false

    @OptIn(KspExperimental::class)
    override fun process(resolver: com.google.devtools.ksp.processing.Resolver): List<KSAnnotated> {
        projection.sources(resolver.getAllFiles())
        val allSymbols = (resolver.getSymbolsWithAnnotation(CONTRIBUTION) + resolver.getSymbolsWithAnnotation(OPERATION) + resolver.getSymbolsWithAnnotation(POINT))
            .distinct().toList()
        val deferred = allSymbols.filterNot { it.validate(apiFeatures = apiFeatures) }
        pending = deferred.isNotEmpty()
        allSymbols.filterIsInstance<KSClassDeclaration>().filter { it !in deferred && it.containingFile != null &&
            (it.annotation(POINT) != null || (it.classKind == ClassKind.INTERFACE && it.annotation(OPERATION) != null)) }.forEach { contract ->
            try {
                val id = contract.contractId()
                require(id.isNotBlank()) { "Business contract id must not be blank: ${contract.qualifiedName}" }
                projection.contract(contract, id, contract.binaryName(), contractShapeFacts(contract, id, contract.binaryName(), resolver))
            } catch (failure: IllegalArgumentException) { failed = true; environment.logger.error(failure.message.orEmpty(), contract) }
              catch (failure: IllegalStateException) { failed = true; environment.logger.error(failure.message.orEmpty(), contract) }
        }
        val symbols = allSymbols.filter { it.annotation(CONTRIBUTION) != null ||
            (it.annotation(OPERATION) != null && (it !is KSClassDeclaration || it.classKind != ClassKind.INTERFACE)) }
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
        val functionGroups = operationFunctions.groupBy { function ->
            function.annotation(OPERATION)!!.string("id").ifEmpty {
                val owner = function.parentDeclaration as? KSClassDeclaration
                if (owner?.isCompanionObject == true && function.annotation("kotlin.jvm.JvmStatic") != null)
                    owner.parentDeclaration!!.qualifiedName!!.asString() + "." + function.simpleName.asString()
                else function.qualifiedName!!.asString()
            }
        }
        val bindingNames = functionGroups.flatMap { (id, functions) ->
            functions.map { Triple(id, it.packageName.asString(), it.simpleName.asString()) }.distinct()
        }.associateWith { (_, _, name) -> "bind" + name.replaceFirstChar { it.uppercaseChar() } }
        val bindingNameCounts = bindingNames.flatMap { (identity, name) ->
            listOf(identity.second to name, identity.second to "${name}OrNull")
        }.groupingBy { it }.eachCount()
        functionGroups.forEach { (id, functions) ->
            if (functions.any { it in deferred } || factories.any { it in deferred }) return@forEach
            val identity = "function:$id"
            if (identity !in emitted) try {
                val names = bindingNames.filterKeys { it.first == id }.map { (identity, name) ->
                    val collision = bindingNameCounts.getValue(identity.second to name) > 1 ||
                        bindingNameCounts.getValue(identity.second to "${name}OrNull") > 1
                    val suffix = if (collision) "_" + java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                        .digest(identity.toString().toByteArray(Charsets.UTF_8))) else ""
                    identity.third to name + suffix
                }.toMap()
                FunctionOperationRenderer(environment.codeGenerator).generate(functions, factories, resolver, id, projection, names)
                emitted += identity
            } catch (failure: IllegalArgumentException) {
                failed = true
                environment.logger.error(failure.message.orEmpty(), functions.first())
            } catch (failure: IllegalStateException) {
                failed = true
                environment.logger.error(failure.message.orEmpty(), functions.first())
            }
        }
        symbols.filterNot { it in deferred || (it is KSFunctionDeclaration && it.annotation(OPERATION) != null) || receiverOnly(it) }.forEach { symbol ->
            try {
                val source = symbol as? KSDeclaration ?: error("Unsupported business declaration: ${symbol.location}")
                val factory = source as? KSFunctionDeclaration
                val declaration = (source as? KSClassDeclaration) ?: factory?.returnType?.resolve()?.let {
                    ResourceReaderFactsBuilder(resolver).productType(it).declaration as? KSClassDeclaration
                }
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
                val shape = contractShapeFacts(contract, contractId, contract.binaryName(), resolver)
                // Dependency contracts are absent from getSymbolsWithAnnotation; publish their
                // declaration alongside the contribution so the captured catalog is complete.
                if (!directOperation && contract.containingFile == null)
                    projection.contract(contract, contractId, contract.binaryName(), shape)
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
                val reader = if (contract.qualifiedName?.asString() == API + "ResourceReader")
                    ResourceReaderFactsBuilder(resolver).reader(factory?.returnType?.resolve() ?: declaration.asStarProjectedType()) else null
                val codec = if ((sequenceOf(declaration) + declaration.getAllSuperTypes().mapNotNull { it.declaration as? KSClassDeclaration })
                    .any { it.qualifiedName?.asString() == API + "ResourceCodec" })
                    try { ResourceReaderFactsBuilder(resolver).codec(factory?.returnType?.resolve() ?: declaration.asStarProjectedType()) }
                    catch (_: IllegalArgumentException) { null }
                    catch (_: IllegalStateException) { null }
                else null
                val publishedServiceTypes = sequenceOf(contract) + contract.getAllSuperTypes().mapNotNull { it.declaration as? KSClassDeclaration }
                val migration = publishedServiceTypes
                    .any { it.qualifiedName?.asString() == API + "PluginDataMigration" }
                val settingsMigration = publishedServiceTypes
                    .any { it.qualifiedName?.asString() == API + "PluginSettingsMigration" }
                val origins = (listOfNotNull(source.containingFile, declaration.containingFile, contract.containingFile) +
                    reader?.origins.orEmpty() + codec?.origins.orEmpty()).distinct()
                val dependencies = Dependencies(aggregating = false, *origins.toTypedArray())
                val provider = DefinitionProviderRenderer(environment.codeGenerator).generate(declaration, contract, constructor,
                    dependencies, className, factory, reader, codec)
                val component = DefinitionProviderPublication(className, contract.binaryName(), contractId,
                    contribution?.string("id").orEmpty().ifEmpty { className }, extension != null, cardinality, shape.value, shape.gaps, provider,
                    declaration.binaryName(), factory != null, reader?.projection(), codec?.schema, migration, settingsMigration)
                projection.publication(component, source, contract, shape.functions)
                emitted += className
            } catch (failure: IllegalArgumentException) {
                failed = true
                environment.logger.error(failure.message.orEmpty(), symbol)
            } catch (failure: IllegalStateException) {
                failed = true
                environment.logger.error(failure.message.orEmpty(), symbol)
            }
        }
        return deferred
    }

    override fun finish() { if (!failed && !pending) projection.finish() }
    override fun onError() { failed = true }

    private fun KSAnnotated.annotation(name: String): KSAnnotation? = annotations.singleOrNull {
        it.annotationType.resolve().declaration.qualifiedName?.asString() == name
    }

    private fun KSAnnotation.string(name: String): String = arguments.singleOrNull { it.name?.asString() == name }?.value as? String ?: ""

    private fun com.google.devtools.ksp.symbol.KSDeclaration.isPublic(): Boolean =
        getVisibility() == Visibility.PUBLIC &&
            (parentDeclaration?.isPublic() ?: true)

    private fun KSClassDeclaration.contractId(): String = annotation(POINT)?.string("id")
        ?: annotation(OPERATION)!!.string("id").ifEmpty { binaryName() }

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
