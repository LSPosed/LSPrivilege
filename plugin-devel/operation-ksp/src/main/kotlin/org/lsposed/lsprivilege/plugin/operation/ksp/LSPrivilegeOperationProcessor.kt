package org.lsposed.lsprivilege.plugin.operation.ksp

import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.ApiFeatures
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSDeclaration
import com.google.devtools.ksp.symbol.KSFile
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Nullability
import com.google.devtools.ksp.symbol.Variance
import com.google.devtools.ksp.validate

public class LSPrivilegeOperationProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        if (environment.options["lsprivilege.generation"] == "ds") {
            StandardDsProcessor(environment)
        } else {
            LSPrivilegeOperationProcessor(environment)
        }
}

private class LSPrivilegeOperationProcessor(
    environment: SymbolProcessorEnvironment,
) : SymbolProcessor {
    override val apiFeatures: ApiFeatures = object : ApiFeatures {}
    private val codeGenerator: CodeGenerator = environment.codeGenerator
    private val logger: KSPLogger = environment.logger
    private val options = environment.options
    private var completed = false

    override fun process(resolver: Resolver): List<com.google.devtools.ksp.symbol.KSAnnotated> {
        if (completed) return emptyList()
        val annotated = resolver.getSymbolsWithAnnotation(OPERATION_ANNOTATION)
            .filterNot { symbol ->
                val function = symbol as? KSFunctionDeclaration ?: return@filterNot false
                val owner = function.parentDeclaration as? KSClassDeclaration ?: return@filterNot false
                owner.hasAnnotation(OPERATION_ANNOTATION)
            }
            .toList()
        if (annotated.isEmpty()) {
            completed = true
            return emptyList()
        }
        val deferred = annotated.filterNot { it.validate(apiFeatures = apiFeatures) }
        if (deferred.isNotEmpty()) return deferred
        val groupId = requiredStableOption(GROUP_ID_OPTION)
        val pluginId = requiredStableOption(PLUGIN_ID_OPTION)
        val moduleByContract = operationModuleMapping()
        val contributions = resolver.getSymbolsWithAnnotation(CONTRIBUTION_ANNOTATION)
            .toList()
        var failed = false
        val models = mutableListOf<ProcessedSurface>()
        annotated.forEach { symbol ->
            try {
                val modeled = when (symbol) {
                    is KSClassDeclaration -> symbol.toContractModel(groupId, pluginId, moduleByContract, contributions)
                    is KSFunctionDeclaration -> symbol.toFunctionModel(groupId, pluginId, moduleByContract, contributions)
                    else -> fail("@Operation is supported on classes and functions")
                }
                models += ProcessedSurface(modeled.first, symbol, modeled.second)
            } catch (failure: ProcessingFailure) {
                logger.error(failure.message.orEmpty(), symbol)
                failed = true
            }
        }
        val merged = models.groupBy { it.model.localId }.mapNotNull { (id, entries) ->
            val first = entries.first().model
            if (entries.size == 1) return@mapNotNull entries.single()
            val sameContract = entries.all { entry ->
                val model = entry.model
                model.qualifiedInterfaceName == first.qualifiedInterfaceName &&
                    model.syntheticContract == first.syntheticContract &&
                    model.bindingKind == first.bindingKind &&
                    model.implementationExpression == first.implementationExpression &&
                    model.implementationClassName == first.implementationClassName
            }
            val callables = entries.flatMap { it.model.callables }
            if (!sameContract || callables.map(CallableModel::dispatchKey).toSet().size != callables.size) {
                logger.error("operation contract id $id has conflicting or duplicate callable shape", entries.last().declaration)
                failed = true
                null
            } else {
                ProcessedSurface(
                    model = first.copy(
                        callables = callables.sortedBy(CallableModel::dispatchKey),
                        operations = entries.flatMap { it.model.operations }.distinctBy(OperationModel::dispatchKey)
                            .sortedBy(OperationModel::dispatchKey),
                    ),
                    declaration = entries.first().declaration,
                    origins = entries.flatMapTo(linkedSetOf()) { it.origins },
                )
            }
        }
        if (!failed) {
            val renderer = OperationRenderer(codeGenerator)
            merged.forEach { renderer.generate(it.model, it.origins) }
            renderer.generateModule(merged.map { it.model to it.origins })
            completed = true
        }
        return emptyList()
    }

    private fun KSClassDeclaration.toContractModel(
        groupId: String,
        pluginId: String,
        moduleByContract: Map<String, String>,
        contributions: List<com.google.devtools.ksp.symbol.KSAnnotated>,
    ): Pair<SurfaceModel, Set<KSFile>> {
        val qualifiedName = qualifiedName?.asString()
            ?: fail("operation surface must have a qualified name")
        if (classKind !in setOf(ClassKind.INTERFACE, ClassKind.CLASS) || !isPublicApi()) {
            fail("whole-class Operation contract must be a public interface or class")
        }
        if (parentDeclaration != null) fail("operation surface $qualifiedName must be top-level")
        if (typeParameters.isNotEmpty()) fail("operation surface $qualifiedName must not be generic")
        val annotation = annotations.single { it.qualifiedName() == OPERATION_ANNOTATION }
        val moduleAndId = contractIdentity(annotation, packageName.asString(), qualifiedName, moduleByContract)
        val (moduleId, localId) = moduleAndId
        val displayNameKey = annotation.optionalStringArgument("displayNameKey").orEmpty()
            .ifBlank { "$localId.title" }
        requireStable(displayNameKey, "displayNameKey")
        val operationFunctions = declarations.filterIsInstance<KSFunctionDeclaration>()
            .filter { it.simpleName.asString() != "<init>" }
            .filter { it.functionKind() == CallableKind.INSTANCE && it.isPublicApi() }
            .toList()
        if (operationFunctions.isEmpty()) fail("operation contract $qualifiedName must declare a public callable function")
        val classDomains = annotation.optionalEnumArrayArgument("domains")
        val callables = operationFunctions.map { it.toCallable(localId, classDomains) }
        val duplicateIds = callables.groupingBy(CallableModel::dispatchKey).eachCount()
            .filterValues { it > 1 }.keys
        if (duplicateIds.isNotEmpty()) fail("duplicate operation dispatch keys: ${duplicateIds.sorted().joinToString()}")
        val contractIsClass = classKind == ClassKind.CLASS
        val implementations = contributionBindings(contributions, qualifiedName).ifEmpty {
            if (contributions.any { it === this }) listOf(this) else emptyList()
        }
        if (implementations.size != 1) fail("operation contract $qualifiedName must have exactly one @Contribution implementation or factory")
        val implementation = implementations.single()
        val binding = implementation.toContributionBinding(qualifiedName)
        val transportOperations = operationFunctions.mapNotNull { function -> function.toTransportModel(localId, classDomains, pluginId, moduleId) }
        val stem = generatedStem(localId, qualifiedName)
        return SurfaceModel(
            packageName.asString(),
            if (contractIsClass) "${simpleName.asString()}Operations" else simpleName.asString(),
            if (contractIsClass) "${packageName.asString()}.${simpleName.asString()}Operations" else qualifiedName,
            stem,
            groupId,
            pluginId,
            moduleId,
            localId,
            displayNameKey,
            transportOperations.sortedBy(OperationModel::dispatchKey),
            callables.sortedBy(CallableModel::dispatchKey),
            binding.first,
            binding.second,
            binding.third,
            binding.fourth,
            syntheticContract = false,
            contractIsClass = contractIsClass,
            implementationIsObject = implementation is KSClassDeclaration && implementation.classKind == ClassKind.OBJECT,
        ) to setOfNotNull(containingFile, (implementation as? KSDeclaration)?.containingFile)
    }

    private fun KSFunctionDeclaration.toFunctionModel(
        groupId: String,
        pluginId: String,
        moduleByContract: Map<String, String>,
        contributions: List<com.google.devtools.ksp.symbol.KSAnnotated>,
    ): Pair<SurfaceModel, Set<KSFile>> {
        val packageName = packageName.asString()
        val annotation = annotations.single { it.qualifiedName() == OPERATION_ANNOTATION }
        val identity = contractIdentity(annotation, packageName, operationContractOwnerName(), moduleByContract)
        val (moduleId, localId) = identity
        val group = listOf(this)
        val callables = group.map { it.toCallable(localId, annotation.optionalEnumArrayArgument("domains")) }
        val shapeKeys = callables.map(CallableModel::dispatchKey).toSet()
        if (shapeKeys.size != callables.size) fail("duplicate operation dispatch key in $localId")
        val kind = functionKind()
        var contributionOrigin: KSFile? = null
        val binding = when (kind) {
            CallableKind.STATIC, CallableKind.TOP_LEVEL, CallableKind.OBJECT, CallableKind.COMPANION ->
                Triple(ContributionBindingKind.STATIC_CALL, "", false) to ""
            CallableKind.INSTANCE -> {
                val owner = parentDeclaration as? KSClassDeclaration
                    ?: fail("ordinary member Operation has no owning class")
                val ownerName = owner.qualifiedName?.asString() ?: fail("ordinary member owner must have a qualified name")
                val matching = contributions.filterIsInstance<KSClassDeclaration>().filter { candidate ->
                    candidate.qualifiedName?.asString() == ownerName && candidate.hasAnnotation(CONTRIBUTION_ANNOTATION)
                }
                if (matching.size != 1) {
                    if (findFactory(contributions, ownerName) == null) {
                        fail("ordinary member Operation $ownerName.${simpleName.asString()} requires an @Contribution owner class or factory")
                    }
                }
                val factory = findFactory(contributions, ownerName)
                if (matching.isNotEmpty() && factory != null) {
                    fail("ordinary member Operation $ownerName has both @Contribution class and factory bindings")
                }
                if (factory != null) {
                    contributionOrigin = factory.declaration.containingFile
                    Triple(ContributionBindingKind.FACTORY, factory.expression, factory.takesContext) to ownerName
                } else {
                    val implementation = matching.single()
                    contributionOrigin = implementation.containingFile
                    val params = implementation.primaryConstructor?.parameters.orEmpty()
                    val takesContext = constructorTakesPluginContext(params, ownerName)
                    Triple(ContributionBindingKind.CLASS, ownerName, takesContext) to ownerName
                }
            }
        }
        val contribution = binding.first
        val transportOperations = group.mapNotNull { it.toTransportModel(localId, annotation.optionalEnumArrayArgument("domains"), pluginId, moduleId) }
        val className = binding.second
        return SurfaceModel(
            packageName = packageName,
            interfaceName = syntheticContractName(localId),
            qualifiedInterfaceName = "$packageName.${syntheticContractName(localId)}",
            generatedStem = generatedStem(localId, callableOwnerName()),
            groupId = groupId,
            pluginId = pluginId,
            moduleId = moduleId,
            localId = localId,
            displayNameKey = annotation.optionalStringArgument("displayNameKey").orEmpty().ifBlank { "$localId.title" },
            operations = transportOperations,
            callables = callables,
            bindingKind = contribution.first,
            implementationExpression = contribution.second,
            implementationUsesPluginContext = contribution.third,
            implementationClassName = className,
            syntheticContract = true,
        ) to setOfNotNull(containingFile, contributionOrigin)
    }

    private data class FactoryBinding(
        val expression: String,
        val takesContext: Boolean,
        val declaration: KSFunctionDeclaration,
    )

    private fun findFactory(
        contributions: List<com.google.devtools.ksp.symbol.KSAnnotated>,
        contractName: String,
    ): FactoryBinding? {
        val candidates = contributions.filterIsInstance<KSFunctionDeclaration>().filter { function ->
            function.returnType?.resolve()?.declaration?.qualifiedName?.asString() == contractName
        }
        if (candidates.size > 1) fail("multiple @Contribution factories return $contractName")
        return candidates.singleOrNull()?.let { function ->
            if (function.functionKind() !in setOf(CallableKind.TOP_LEVEL, CallableKind.OBJECT, CallableKind.COMPANION, CallableKind.STATIC)) {
                fail("@Contribution factory ${function.simpleName.asString()} must be top-level, object, companion, or static")
            }
            val takesContext = when (function.parameters.size) {
                0 -> false
                1 -> function.parameters.single().type.resolve().declaration.qualifiedName?.asString() == PLUGIN_CONTEXT_TYPE
                else -> fail("@Contribution factory ${function.simpleName.asString()} must take no parameters or only PluginContext")
            }
            FactoryBinding(function.callableExpression(), takesContext, function)
        }
    }

    private fun contributionBindings(
        contributions: List<com.google.devtools.ksp.symbol.KSAnnotated>,
        contractName: String,
    ): List<com.google.devtools.ksp.symbol.KSAnnotated> = contributions.filter { contribution ->
        when (contribution) {
            is KSClassDeclaration -> contribution.qualifiedName?.asString() == contractName ||
                contribution.superTypes.any { it.resolve().declaration.qualifiedName?.asString() == contractName }
            is KSFunctionDeclaration -> contribution.returnType?.resolve()?.declaration?.qualifiedName?.asString() == contractName
            else -> false
        }
    }

    private fun com.google.devtools.ksp.symbol.KSAnnotated.toContributionBinding(
        contractName: String,
    ): Quad<ContributionBindingKind, String, Boolean, String> = when (this) {
        is KSClassDeclaration -> {
            val className = qualifiedName?.asString() ?: fail("@Contribution class must have a qualified name")
            val takesContext = constructorTakesPluginContext(primaryConstructor?.parameters.orEmpty(), className)
            Quad(ContributionBindingKind.CLASS, className, takesContext, className)
        }
        is KSFunctionDeclaration -> {
            val returns = returnType?.resolve()?.declaration?.qualifiedName?.asString()
            require(returns == contractName) { "@Contribution factory must return $contractName" }
            val takesContext = when (parameters.size) {
                0 -> false
                1 -> parameters.single().type.resolve().declaration.qualifiedName?.asString() == PLUGIN_CONTEXT_TYPE
                else -> fail("@Contribution factory must take no parameters or only PluginContext")
            }
            Quad(ContributionBindingKind.FACTORY, callableExpression(), takesContext, contractName)
        }
        else -> fail("@Contribution is supported on classes and statically callable functions")
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private data class ProcessedSurface(
        val model: SurfaceModel,
        val declaration: KSDeclaration,
        val origins: Set<KSFile>,
    )

    private fun constructorTakesPluginContext(parameters: List<com.google.devtools.ksp.symbol.KSValueParameter>, owner: String): Boolean = when {
        parameters.isEmpty() -> false
        parameters.size == 1 && parameters.single().type.resolve().declaration.qualifiedName?.asString() == PLUGIN_CONTEXT_TYPE -> true
        else -> fail("@Contribution class $owner must have a no-argument constructor or only PluginContext")
    }

    private fun KSFunctionDeclaration.toCallable(contractId: String, inheritedDomains: List<String>): CallableModel {
        val name = simpleName.asString()
        if (!isPublicApi()) fail("Operation $name must be public")
        if (typeParameters.isNotEmpty()) fail("generic Operation $name is not yet supported by generated contracts")
        if (contextParameters.isNotEmpty()) fail("context receiver Operation $name is not yet supported by generated contracts")
        val receiver = extensionReceiver?.resolve()?.toString()
        val parameters = parameters.mapIndexed { index, parameter ->
            val parameterName = parameter.name?.asString() ?: "arg$index"
            OperationParameterModel(parameterName, parameter.type.resolve().toString(), parameter.isVararg)
        }
        val returnType = returnType?.resolve()?.toString() ?: "kotlin.Unit"
        val (dispatchKey, baseEntry) = canonicalDispatchKey(contractId, this)
        val kind = functionKind().name
        val canonicalSignature = buildString {
            extensionReceiver?.resolve()?.let { append("receiver:").append(it.canonicalTypeName()).append(';') }
            this@toCallable.parameters.forEach { parameter ->
                if (parameter.isVararg) append("vararg:")
                append(parameter.type.resolve().canonicalTypeName()).append(';')
            }
            append("->").append((this@toCallable.returnType?.resolve()
                ?: fail("Operation $name has no return type")).canonicalTypeName())
        }
        val shapeEntry = "$baseEntry|$kind|${if (Modifier.SUSPEND in modifiers) "suspend" else "ordinary"}|$canonicalSignature"
        val annotation = annotations.singleOrNull { it.qualifiedName() == OPERATION_ANNOTATION }
        val displayName = annotation?.optionalStringArgument("displayNameKey").orEmpty().ifBlank { "$contractId.$name" }
        val domains = annotation?.optionalEnumArrayArgument("domains")?.takeIf(List<String>::isNotEmpty)
            ?: inheritedDomains.ifEmpty { listOf("APP_UID") }
        return CallableModel(
            methodName = name,
            suspend = Modifier.SUSPEND in modifiers,
            dispatchKey = dispatchKey,
            shapeEntry = shapeEntry,
            displayNameKey = displayName,
            domains = domains.distinct().sorted(),
            parameters = parameters,
            extensionReceiverType = receiver,
            returnType = returnType,
            sourceCall = if (functionKind() == CallableKind.INSTANCE) null else callableExpression(),
            sourceInstanceMember = functionKind() == CallableKind.INSTANCE,
        )
    }

    private enum class CallableKind { INSTANCE, TOP_LEVEL, OBJECT, COMPANION, STATIC }

    private fun KSFunctionDeclaration.functionKind(): CallableKind {
        val owner = parentDeclaration as? KSClassDeclaration ?: return CallableKind.TOP_LEVEL
        if (Modifier.JAVA_STATIC in modifiers || annotations.any { it.qualifiedName() == "kotlin.jvm.JvmStatic" }) {
            return CallableKind.STATIC
        }
        if (owner.classKind == ClassKind.OBJECT && !owner.isCompanionObject) return CallableKind.OBJECT
        if (owner.isCompanionObject) return CallableKind.COMPANION
        return CallableKind.INSTANCE
    }

    private fun KSFunctionDeclaration.callableOwnerName(): String =
        (parentDeclaration?.qualifiedName?.asString() ?: packageName.asString()).ifBlank { "root" }

    private fun KSFunctionDeclaration.operationContractOwnerName(): String {
        val owner = parentDeclaration as? KSClassDeclaration
        val jvmStaticCompanion = owner?.isCompanionObject == true &&
            (Modifier.JAVA_STATIC in modifiers || annotations.any { it.qualifiedName() == "kotlin.jvm.JvmStatic" })
        val ownerName = if (jvmStaticCompanion) {
            owner.parentDeclaration?.qualifiedName?.asString() ?: fail("@JvmStatic companion Operation must have a qualified owner")
        } else callableOwnerName()
        return "${ownerName}.${simpleName.asString()}"
    }

    private fun KSFunctionDeclaration.callableExpression(): String {
        val owner = parentDeclaration as? KSClassDeclaration
        return when {
            owner == null -> "${packageName.asString()}.${simpleName.asString()}"
            owner.isCompanionObject && (Modifier.JAVA_STATIC in modifiers || annotations.any { it.qualifiedName() == "kotlin.jvm.JvmStatic" }) ->
                "${owner.parentDeclaration?.qualifiedName?.asString()}.${simpleName.asString()}"
            owner.isCompanionObject -> "${owner.parentDeclaration?.qualifiedName?.asString()}.Companion.${simpleName.asString()}"
            owner.classKind == ClassKind.OBJECT -> "${owner.qualifiedName?.asString()}.${simpleName.asString()}"
            else -> "${owner.qualifiedName?.asString()}.${simpleName.asString()}"
        }
    }

    private fun syntheticContractName(contractId: String): String = "OperationContract_" + stableSuffix(contractId)

    private fun generatedStem(contractId: String, owner: String): String =
        owner.substringAfterLast('.').substringAfterLast('$').replace(Regex("[^A-Za-z0-9_]"), "_") + "Operation_" + stableSuffix(contractId)

    private fun stableSuffix(value: String): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).take(6).joinToString("") { "%02x".format(it) }

    private fun contractIdentity(
        annotation: KSAnnotation,
        packageName: String,
        ownerName: String,
        moduleByContract: Map<String, String>,
    ): Pair<String, String> {
        val explicitId = annotation.optionalStringArgument("id").orEmpty()
        val moduleId = if (explicitId.isNotBlank()) {
            moduleByContract[explicitId] ?: options[DEFAULT_MODULE_ID_OPTION]
                ?: fail("$MODULE_MAPPING_OPTION or $DEFAULT_MODULE_ID_OPTION must declare the source module for $explicitId")
        } else {
            options[DEFAULT_MODULE_ID_OPTION]
                ?: fail("$DEFAULT_MODULE_ID_OPTION is required when @Operation.id is omitted")
        }
        requireStable(moduleId, "moduleId")
        val qualifiedOwner = if (ownerName.startsWith("$packageName.")) ownerName else "$packageName.$ownerName"
        val identity = explicitId.ifBlank { "$moduleId.$qualifiedOwner".replace("$", ".") }
        requireStable(identity, "operation contract id")
        return moduleId to identity
    }

    private fun KSFunctionDeclaration.toTransportModel(
        contractId: String,
        inheritedDomains: List<String>,
        pluginId: String,
        moduleId: String,
    ): OperationModel? {
        return try {
            if (parameters.size != 1 || extensionReceiver != null) return null
            val typeResolver = OperationTypeResolver(
                requiredStableOption(GROUP_ID_OPTION), pluginId, moduleId, options,
            )
            val outcome = returnType?.resolve() ?: return null
            if (outcome.declaration.qualifiedName?.asString() != OUTCOME_TYPE || outcome.arguments.size != 1) return null
            val resultArgument = outcome.arguments.single().type ?: return null
            val requestType = typeResolver.resolve(parameters.single().type.resolve())
            val resultType = typeResolver.resolve(resultArgument.resolve())
            val callable = toCallable(contractId, inheritedDomains)
            OperationModel(
                methodName = simpleName.asString(),
                suspend = Modifier.SUSPEND in modifiers,
                dispatchKey = callable.dispatchKey,
                shapeEntry = callable.shapeEntry,
                displayNameKey = callable.displayNameKey,
                domains = callable.domains,
                request = requestType,
                result = resultType,
            )
        } catch (_: ProcessingFailure) {
            null
        }
    }

    private fun canonicalDispatchKey(contractId: String, function: KSFunctionDeclaration): Pair<String, String> {
        val kotlinName = function.simpleName.asString()
        val jvmName = function.annotations.singleOrNull {
            it.annotationType.resolve().declaration.qualifiedName?.asString() == "kotlin.jvm.JvmName"
        }?.arguments?.singleOrNull { it.name?.asString() == "name" }?.value as? String ?: kotlinName
        val parameterDescriptors = buildString {
            function.extensionReceiver?.resolve()?.let { append(erasedJvmDescriptor(it, returnPosition = false)) }
            function.parameters.forEach { parameter ->
                append(erasedJvmDescriptor(parameter.type.resolve(), returnPosition = false))
            }
        }
        val suspend = Modifier.SUSPEND in function.modifiers
        val returnDescriptor = if (suspend) "Ljava/lang/Object;" else {
            erasedJvmDescriptor(function.returnType?.resolve() ?: fail("operation return type is missing"), returnPosition = true)
        }
        val continuation = if (suspend) "Lkotlin/coroutines/Continuation;" else ""
        val jvmDescriptor = "($parameterDescriptors$continuation)$returnDescriptor"
        val shapeEntry = "$contractId|$kotlinName|$jvmName|$jvmDescriptor"
        val canonical = shapeEntry
        val encoded = java.util.Base64.getUrlEncoder().withoutPadding()
            .encodeToString(canonical.toByteArray(Charsets.UTF_8))
        return "op.$encoded" to shapeEntry
    }

    private fun erasedJvmDescriptor(type: com.google.devtools.ksp.symbol.KSType, returnPosition: Boolean): String {
        val name = type.declaration.qualifiedName?.asString() ?: "kotlin.Any"
        return when (name) {
            "kotlin.Unit" -> if (returnPosition) "V" else "Lkotlin/Unit;"
            "kotlin.Boolean" -> "Z"
            "kotlin.Byte" -> "B"
            "kotlin.Char" -> "C"
            "kotlin.Short" -> "S"
            "kotlin.Int" -> "I"
            "kotlin.Long" -> "J"
            "kotlin.Float" -> "F"
            "kotlin.Double" -> "D"
            "kotlin.String" -> "Ljava/lang/String;"
            "kotlin.Any" -> if (returnPosition) "Ljava/lang/Object;" else "Ljava/lang/Object;"
            "kotlin.CharSequence" -> "Ljava/lang/CharSequence;"
            "kotlin.collections.List", "kotlin.collections.MutableList" -> "Ljava/util/List;"
            "kotlin.collections.Set", "kotlin.collections.MutableSet" -> "Ljava/util/Set;"
            "kotlin.collections.Map", "kotlin.collections.MutableMap" -> "Ljava/util/Map;"
            "kotlin.BooleanArray" -> "[Z"
            "kotlin.ByteArray" -> "[B"
            "kotlin.CharArray" -> "[C"
            "kotlin.ShortArray" -> "[S"
            "kotlin.IntArray" -> "[I"
            "kotlin.LongArray" -> "[J"
            "kotlin.FloatArray" -> "[F"
            "kotlin.DoubleArray" -> "[D"
            "kotlin.Array" -> "[Ljava/lang/Object;"
            else -> "L${name.replace('.', '/')};"
        }
    }

    private fun com.google.devtools.ksp.symbol.KSType.canonicalTypeName(): String {
        val declarationName = declaration.qualifiedName?.asString() ?: declaration.simpleName.asString()
        val arguments = arguments.takeIf { it.isNotEmpty() }
            ?.joinToString(prefix = "<", postfix = ">") { argument ->
                val argumentType = argument.type?.resolve() ?: return@joinToString "*"
                val variance = when (argument.variance) {
                    Variance.COVARIANT -> "out "
                    Variance.CONTRAVARIANT -> "in "
                    Variance.INVARIANT -> ""
                    Variance.STAR -> ""
                }
                variance + argumentType.canonicalTypeName()
            }.orEmpty()
        val nullable = if (nullability == Nullability.NULLABLE) "?" else ""
        return "$declarationName$arguments$nullable"
    }

    private fun requiredStableOption(name: String): String {
        val value = options[name] ?: throw ProcessingFailure("missing KSP option $name")
        requireStable(value, name)
        return value
    }

    private fun requireStable(value: String, name: String) {
        if (!STABLE_CODE.matches(value)) fail("$name must be a stable code")
    }

    private fun KSAnnotation.stringArgument(name: String): String = arguments
        .singleOrNull { it.name?.asString() == name }?.value as? String
        ?: fail("annotation argument $name must be a String")

    private fun KSAnnotation.optionalStringArgument(name: String): String? = arguments
        .singleOrNull { it.name?.asString() == name }?.value as? String

    private fun KSAnnotation.enumArrayArgument(name: String): List<String> {
        val value = arguments.singleOrNull { it.name?.asString() == name }?.value as? List<*>
            ?: fail("annotation argument $name must be an enum array")
        return value.map { enumValue -> enumValue.toString().substringAfterLast('.') }
    }

    private fun KSAnnotation.optionalEnumArrayArgument(name: String): List<String> =
        arguments.singleOrNull { it.name?.asString() == name }?.value?.let { value ->
            (value as? List<*>)?.map { it.toString().substringAfterLast('.') }
                ?: fail("annotation argument $name must be an enum array")
        }.orEmpty()

    private fun KSAnnotation.qualifiedName(): String? =
        annotationType.resolve().declaration.qualifiedName?.asString()

    private fun com.google.devtools.ksp.symbol.KSDeclaration.isPublicApi(): Boolean =
        Modifier.PRIVATE !in modifiers && Modifier.PROTECTED !in modifiers && Modifier.INTERNAL !in modifiers

    private fun com.google.devtools.ksp.symbol.KSAnnotated.hasAnnotation(name: String): Boolean =
        annotations.any { it.qualifiedName() == name }

    private fun fail(message: String): Nothing = throw ProcessingFailure(message)

    private fun operationModuleMapping(): Map<String, String> {
        val serialized = options[MODULE_MAPPING_OPTION].orEmpty()
        val mapping = linkedMapOf<String, String>()
        serialized.lineSequence().filter(String::isNotBlank).forEach { entry ->
            val parts = entry.split('=', limit = 2)
            if (parts.size != 2 || parts.any(String::isBlank)) {
                fail("$MODULE_MAPPING_OPTION must contain contractId=moduleId entries")
            }
            if (mapping.put(parts[0], parts[1]) != null) {
                fail("$MODULE_MAPPING_OPTION contains duplicate contract id ${parts[0]}")
            }
        }
        return mapping
    }

    private companion object {
        const val OPERATION_ANNOTATION = "org.lsposed.lsprivilege.plugin.api.Operation"
        const val CONTRIBUTION_ANNOTATION = "org.lsposed.lsprivilege.plugin.api.Contribution"
        const val PLUGIN_CONTEXT_TYPE = "org.lsposed.lsprivilege.plugin.api.PluginContext"
        const val OUTCOME_TYPE = "org.lsposed.lsprivilege.plugin.api.OperationOutcome"
        const val PLUGIN_ID_OPTION = "lsprivilege.pluginId"
        const val GROUP_ID_OPTION = "lsprivilege.groupId"
        const val MODULE_MAPPING_OPTION = "lsprivilege.operationModuleByContract"
        const val DEFAULT_MODULE_ID_OPTION = "lsprivilege.moduleId"
        // Canonical manifest identifier grammar: plugin-package.schema.json#/$defs/id.
        val STABLE_CODE = Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")
    }
}
