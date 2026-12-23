package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExtensionArea
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName
import org.lsposed.lsprivilege.plugin.host.PackageExtensionRef as ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.host.PluginPackageIdentity as PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginFailure
import org.lsposed.lsprivilege.plugin.api.PluginFailurePhase
import org.lsposed.lsprivilege.plugin.core.ExtensionModel
import org.lsposed.lsprivilege.plugin.core.CoreExtensionPropertiesModel
import org.lsposed.lsprivilege.plugin.core.ExtensionPointCardinalityModel
import org.lsposed.lsprivilege.plugin.core.ExtensionPointModel
import org.lsposed.lsprivilege.plugin.core.ModuleLoadingModel
import org.lsposed.lsprivilege.plugin.core.OperationSurfaceBeanModel
import org.lsposed.lsprivilege.plugin.core.ArtifactResourceBeanModel
import org.lsposed.lsprivilege.plugin.core.ExtractionCatalogBeanModel
import java.lang.reflect.Constructor
import java.lang.reflect.Modifier
import java.util.Collections
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.serializer
import kotlin.reflect.full.createType

class PluginExtensionRuntime internal constructor(
    pluginSet: PluginSet,
    private val modules: PluginModuleRuntime,
    private val contexts: ProviderContexts,
) : AutoCloseable {
    private val json = Json { ignoreUnknownKeys = false }
    private val points: Map<String, List<RuntimePoint>>
    private val contributions: Map<String, List<RuntimeContribution>>
    private val core: MutableMap<String, MutableList<CoreRuntimeContribution>>
    private val constructed = ArrayList<ConstructedExtension>()
    private val failures = ArrayList<PluginFailure>()
    private var closed = false

    init {
        val pointMap = linkedMapOf<String, MutableList<RuntimePoint>>()
        pluginSet.moduleOrder.forEach { loaded ->
            val ownerId = loaded.runtimeId()
            loaded.module.extensionPoints.forEach { model ->
                val admitted = admitPoint(ownerId, model)
                val definitions = pointMap.getOrPut(model.id, ::arrayListOf)
                mergeRuntimePointOwner(definitions, admitted)
            }
        }
        points = Collections.unmodifiableMap(pointMap.mapValues { (_, definitions) ->
            Collections.unmodifiableList(definitions.toList())
        })

        val custom = linkedMapOf<String, MutableList<RuntimeContribution>>()
        val coreMap = linkedMapOf<String, MutableList<CoreRuntimeContribution>>()
        pluginSet.moduleOrder.forEachIndexed { moduleIndex, loaded ->
            val contributorId = loaded.runtimeId()
            loaded.module.extensions.forEachIndexed { declarationIndex, model ->
                if (model.point in DIRECT_HOST_EXTENSION_POINTS) {
                    // Direct Host services resolve these exact contributions themselves. They are
                    // not public ExtensionArea points and must not be admitted as custom extensions.
                    return@forEachIndexed
                } else if (model.point in CORE_EXTENSION_POINTS) {
                    try {
                        coreMap.getOrPut(model.point, ::arrayListOf) += admitCoreContribution(
                            loaded,
                            model,
                            moduleIndex,
                            declarationIndex,
                        )
                    } catch (error: Throwable) {
                        val failure = contexts.failure(
                            contributorId,
                            "${model.point}/${model.id}",
                            PluginFailurePhase.VALIDATE,
                            error,
                        )
                        if (loaded.module.loading == ModuleLoadingModel.OPTIONAL) failures += failure else throw failure
                    }
                } else {
                    val pointDefinitions = requireNotNull(points[model.point]) {
                        "loaded extension ${model.id} references unavailable point ${model.point}"
                    }
                    try {
                        val contributorLoader = modules.loader(contributorId)
                        val point = pointDefinitions.singleOrNull { candidate ->
                            runCatching { contributorLoader.loadClass(candidate.type.name) === candidate.type }
                                .getOrDefault(false)
                        } ?: error("contribution does not resolve one exact extension point class")
                        val admitted = admitContribution(
                            point,
                            contributorId,
                            loaded.plugin.toPackageReferenceIdentity(),
                            loaded.module.loading,
                            model,
                            moduleIndex,
                            declarationIndex,
                        )
                        custom.getOrPut(model.point, ::arrayListOf) += admitted
                    } catch (error: Throwable) {
                        val failure = contexts.failure(
                            contributorId,
                            "${model.point}/${model.id}",
                            PluginFailurePhase.VALIDATE,
                            error,
                        )
                        if (loaded.module.loading == ModuleLoadingModel.OPTIONAL) failures += failure else throw failure
                    }
                }
            }
        }
        contributions = Collections.unmodifiableMap(
            custom.mapValues { (_, values) ->
                Collections.unmodifiableList(values.sortedWith(CONTRIBUTION_ORDER))
            },
        )
        core = coreMap.mapValuesTo(linkedMapOf()) { (_, values) ->
            values.sortedWith(CORE_CONTRIBUTION_ORDER).toMutableList()
        }
    }

    internal fun view(moduleId: RuntimeModuleId, activation: OperationActivationScope): ExtensionArea =
        ExtensionView(moduleId, activation)

    internal fun activate(activation: OperationActivationScope) {
        check(!closed) { "extension runtime is closed" }
        val callerLoader = modules.loader(
            RuntimeModuleId(activation.caller.plugin.toPackageIdentity(), activation.caller.moduleId),
        )
        val visiblePoints = linkedSetOf<String>()
        points.forEach { (pointId, definitions) ->
            val enabledDefinitions = definitions.filter { point ->
                point.isEnabledIn(activation.bindingPlan, activation.caller)
            }
            if (enabledDefinitions.map { it.shape }.distinct().size > 1) {
                error("extension activation conflict for $pointId: enabled definitions have different shapes")
            }
            val visible = enabledDefinitions.filter { point ->
                runCatching { callerLoader.loadClass(point.type.name) === point.type }.getOrDefault(false)
            }.distinctBy { it.type }
            if (visible.isEmpty()) return@forEach
            require(visible.size == 1) { "caller sees ambiguous extension point class identity: $pointId" }
            val point = visible.single()
            visiblePoints += pointId
            val eligible = contributions[pointId].orEmpty().filter { contribution ->
                contribution.pointType === point.type &&
                    activation.bindingPlan.isEnabled(contribution.moduleId.plugin, activation.caller)
            }
            val selected = activation.bindingPlan.selectedExtensions(activation.caller, pointId)
            val resolved = when {
                selected != null -> {
                    val byIdentity = eligible.associateBy(RuntimeContribution::exactRef)
                    require(selected.all { it in byIdentity }) {
                        "extension binding selects a contribution outside this domain: $pointId"
                    }
                    selected.map(byIdentity::getValue)
                }
                point.model.cardinality != ExtensionPointCardinalityModel.MANY && eligible.size > 1 ->
                    error("extension activation conflict for $pointId: multiple contributions for one caller")
                else -> eligible
            }
            validateCardinality(point, resolved.size)
        }
        activation.bindingPlan.extensionSelections.filter { it.caller == activation.caller }.forEach { selection ->
            require(selection.extensionPointId in visiblePoints) {
                "extension binding references an unavailable point for this caller: ${selection.extensionPointId}"
            }
        }
    }

    fun failures(): List<PluginFailure> = Collections.unmodifiableList(failures.toList())

    internal fun coreContributions(point: String): List<CoreRuntimeContribution> =
        Collections.unmodifiableList(core[point].orEmpty().toList())

    internal fun coreExtensionRefs(point: String): List<ExactExtensionRef> =
        Collections.unmodifiableList(core[point].orEmpty().map(CoreRuntimeContribution::exactRef))

    internal fun requireCoreContribution(ref: ExactExtensionRef): CoreRuntimeContribution {
        val matches = core[ref.extensionPointId].orEmpty().filter { contribution ->
            contribution.model.id == ref.extensionId &&
                contribution.owner.module.id == ref.moduleId &&
                contribution.owner.plugin.toPackageReferenceIdentity() == ref.plugin
        }
        check(matches.size == 1) {
            "exact extension reference does not identify one admitted core contribution"
        }
        return matches.single()
    }

    internal fun removeCoreContribution(contribution: CoreRuntimeContribution) {
        core[contribution.model.point]?.remove(contribution)
    }

    internal fun registeredCorePoints(): Set<String> = CORE_EXTENSION_POINTS.keys

    private fun admitCoreContribution(
        owner: LoadedPluginModule,
        model: ExtensionModel,
        moduleIndex: Int,
        declarationIndex: Int,
    ): CoreRuntimeContribution {
        val schema = requireNotNull(CORE_EXTENSION_POINTS[model.point]) { "unknown core point ${model.point}" }
        val properties = requireNotNull(model.coreProperties) { "core contribution has no decoded properties" }
        require(schema.propertiesType.isInstance(properties)) {
            "core contribution properties do not match ${schema.propertiesType.name}"
        }
        val moduleId = owner.runtimeId()
        coreOwnedClassNames(model, properties).forEach { className ->
            modules.requireOwnedClass(moduleId, className)
        }
        return CoreRuntimeContribution(
            owner = owner,
            model = model,
            properties = properties,
            order = model.order ?: 0,
            moduleIndex = moduleIndex,
            declarationIndex = declarationIndex,
        )
    }

    private fun <T : Any> resolve(
        requester: RuntimeModuleId,
        activation: OperationActivationScope,
        requested: ExtensionPointName<T>,
    ): List<T> = resolveWithRefs(requester, activation, requested).map { it.second }

    @Synchronized
    internal fun <T : Any> resolveWithRefs(
        requester: RuntimeModuleId,
        activation: OperationActivationScope,
        requested: ExtensionPointName<T>,
    ): List<Pair<ExactExtensionRef, T>> {
        check(!closed) { "extension runtime is closed" }
        val enabledDefinitions = points[requested.name].orEmpty().filter { candidate ->
            candidate.isEnabledIn(activation.bindingPlan, activation.caller)
        }
        require(enabledDefinitions.map { it.shape }.distinct().size <= 1) {
            "extension activation conflict for ${requested.name}: enabled definitions have different shapes"
        }
        val point = enabledDefinitions.singleOrNull { it.type === requested.type }
            ?: error("extension point class identity is not loaded for ${requested.name}")
        val requesterLoader = modules.loader(requester)
        require(requesterLoader.loadClass(point.type.name) === point.type) {
            "extension point ${requested.name} is not visible to $requester"
        }
        val eligible = contributions[requested.name].orEmpty().filter { contribution ->
            contribution.pointType === point.type &&
                activation.bindingPlan.isEnabled(contribution.moduleId.plugin, activation.caller)
        }
        val selected = activation.bindingPlan.selectedExtensions(activation.caller, requested.name)
        val scoped = when {
            selected != null -> {
                val byIdentity = eligible.associateBy(RuntimeContribution::exactRef)
                require(selected.all { it in byIdentity }) {
                    "extension binding selects a contribution outside this domain: ${requested.name}"
                }
                selected.map(byIdentity::getValue)
            }
            point.model.cardinality != ExtensionPointCardinalityModel.MANY && eligible.size > 1 ->
                error("extension activation conflict for ${requested.name}: multiple contributions for one caller")
            else -> eligible
        }
        val values = scoped.mapNotNull { contribution ->
            contribution.failure?.let { failure ->
                if (contribution.loading == ModuleLoadingModel.OPTIONAL) return@mapNotNull null
                throw failure
            }
            try {
                val constructed = contribution.instancesByDomain[activation.domain] ?: construct(contribution, activation).also {
                    contribution.instancesByDomain[activation.domain] = it
                    constructed += it
                }
                contribution to constructed.instance
            } catch (error: Throwable) {
                val failure = contexts.failure(
                    contribution.moduleId,
                    "${contribution.model.point}/${contribution.model.id}",
                    PluginFailurePhase.CONSTRUCT,
                    error.unwrapInvocation(),
                )
                contribution.failure = failure
                if (contribution.loading == ModuleLoadingModel.OPTIONAL) {
                    failures += failure
                    null
                } else {
                    throw failure
                }
            }
        }
        validateCardinality(point, values.size)
        return Collections.unmodifiableList(values.map { (contribution, instance) ->
            contribution.exactRef() to requireNotNull(requested.type.cast(instance))
        })
    }

    private fun construct(
        contribution: RuntimeContribution,
        activation: OperationActivationScope,
    ): ConstructedExtension = when (val factory = contribution.factory) {
        is ExtensionFactory.Interface -> {
            val context = contexts.context(
                contribution.moduleId,
                activation.copy(caller = contribution.exactRef()),
            )
            try {
                ConstructedExtension(
                    factory.constructor.newInstance(context),
                    context,
                    contribution.moduleId,
                    activation.copy(caller = contribution.exactRef()),
                    "${contribution.model.point}/${contribution.model.id}",
                )
            } catch (error: Throwable) {
                try {
                    context.close()
                } catch (cleanup: Throwable) {
                    contexts.suppressCloseFailure(
                        error,
                        context,
                        "${contribution.model.point}/${contribution.model.id}/construct-context",
                        cleanup,
                    )
                }
                throw error
            }
        }
        is ExtensionFactory.Bean -> ConstructedExtension(
            json.decodeFromJsonElement(factory.serializer, contribution.model.properties),
            null,
            null,
            null,
            "${contribution.model.point}/${contribution.model.id}",
        )
    }

    @Synchronized
    internal fun openSiblingContext(instance: Any): ExecutionContext {
        check(!closed) { "extension runtime is closed" }
        val owned = constructed.singleOrNull { it.instance === instance }
            ?: error("extension instance is not owned by this runtime")
        return contexts.context(requireNotNull(owned.moduleId), requireNotNull(owned.activation))
    }

    private fun admitPoint(owner: RuntimeModuleId, model: ExtensionPointModel): RuntimePoint {
        val className = model.interfaceClass ?: requireNotNull(model.beanClass)
        val type = modules.requireManifestContractClass(owner, className)
        val shape = "${model.cardinality.name}:$className:${model.interfaceClass != null}"
        return RuntimePoint(listOf(owner), model, type, shape)
    }

    @Suppress("UNCHECKED_CAST")
    private fun admitContribution(
        point: RuntimePoint,
        contributor: RuntimeModuleId,
        contributorIdentity: PluginIdentity,
        loading: ModuleLoadingModel,
        model: ExtensionModel,
        moduleIndex: Int,
        declarationIndex: Int,
    ): RuntimeContribution {
        val contributorLoader = modules.loader(contributor)
        require(contributorLoader.loadClass(point.type.name) === point.type) {
            "contribution does not see the extension point owner class"
        }
        val factory = if (point.model.interfaceClass != null) {
            val implementationName = requireNotNull(model.implementationClass) {
                "interface extension must declare implementationClass"
            }
            val implementation = modules.requireOwnedClass(contributor, implementationName)
            require(point.type.isAssignableFrom(implementation)) {
                "extension implementation does not implement the exact point interface"
            }
            val constructors = implementation.constructors.filter { constructor ->
                Modifier.isPublic(constructor.modifiers) &&
                    constructor.parameterTypes.contentEquals(arrayOf(PluginContext::class.java))
            }
            require(constructors.size == 1 && implementation.constructors.size == 1) {
                "extension implementation must have exactly one public (PluginContext) constructor"
            }
            ExtensionFactory.Interface(constructors.single())
        } else {
            require(model.implementationClass == null) { "bean extension cannot declare implementationClass" }
            val serializer = serializer(point.type.kotlin.createType()) as KSerializer<Any>
            json.decodeFromJsonElement(serializer, model.properties)
            ExtensionFactory.Bean(serializer)
        }
        return RuntimeContribution(
            contributor,
            point.type,
            contributorIdentity,
            loading,
            model,
            factory,
            model.order ?: 0,
            moduleIndex,
            declarationIndex,
        )
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val closeFailures = ArrayList<Throwable>()
        constructed.asReversed().forEach { owned ->
            owned.context?.stopAccepting()
            if (owned.instance is AutoCloseable) {
                try {
                    owned.instance.close()
                } catch (error: Throwable) {
                    closeFailures += contexts.closeFailure(
                        requireNotNull(owned.context),
                        "${owned.subject}/instance",
                        error,
                    )
                }
            }
            owned.context?.let { context ->
                contexts.closeContext(context, "${owned.subject}/context", closeFailures)
            }
        }
        constructed.clear()
        if (closeFailures.isNotEmpty()) {
            throw PluginRuntimeCloseException("one or more extensions failed to close", closeFailures)
        }
    }

    private inner class ExtensionView(
        private val requester: RuntimeModuleId,
        private val activation: OperationActivationScope,
    ) : ExtensionArea {
        override fun <T : Any> extensions(point: ExtensionPointName<T>): List<T> = resolve(requester, activation, point)
    }
}

internal data class CoreRuntimeContribution(
    val owner: LoadedPluginModule,
    val model: ExtensionModel,
    val properties: CoreExtensionPropertiesModel,
    val order: Int,
    val moduleIndex: Int,
    val declarationIndex: Int,
)

internal fun CoreRuntimeContribution.exactRef(): ExactExtensionRef = ExactExtensionRef(
    plugin = owner.plugin.toPackageReferenceIdentity(),
    moduleId = owner.module.id,
    extensionPointId = model.point,
    extensionId = model.id,
)

internal data class RuntimePoint(
    val owners: List<RuntimeModuleId>,
    val model: ExtensionPointModel,
    val type: Class<*>,
    val shape: String,
) {
    fun isEnabledIn(plan: OperationBindingPlan, caller: ExactExtensionRef): Boolean =
        owners.any { plan.isEnabled(it.plugin, caller) }
}

internal fun mergeRuntimePointOwner(definitions: MutableList<RuntimePoint>, admitted: RuntimePoint) {
    val sameClass = definitions.singleOrNull { it.type === admitted.type }
    if (sameClass == null) {
        definitions += admitted
        return
    }
    require(sameClass.shape == admitted.shape) {
        "extension point ${admitted.model.id} has conflicting definitions for the same class"
    }
    if (admitted.owners.any { it !in sameClass.owners }) {
        definitions[definitions.indexOf(sameClass)] = sameClass.copy(
            owners = (sameClass.owners + admitted.owners).distinct(),
        )
    }
}

private data class RuntimeContribution(
    val moduleId: RuntimeModuleId,
    val pointType: Class<*>,
    val pluginIdentity: PluginIdentity,
    val loading: ModuleLoadingModel,
    val model: ExtensionModel,
    val factory: ExtensionFactory,
    val order: Int,
    val moduleIndex: Int,
    val declarationIndex: Int,
) {
    val instancesByDomain = LinkedHashMap<OperationActivationDomain, ConstructedExtension>()
    var failure: PluginFailure? = null

    fun exactRef(): ExactExtensionRef = ExactExtensionRef(
        plugin = pluginIdentity,
        moduleId = moduleId.moduleId,
        extensionPointId = model.point,
        extensionId = model.id,
    )
}

private data class ConstructedExtension(
    val instance: Any,
    val context: ExecutionContext?,
    val moduleId: RuntimeModuleId?,
    val activation: OperationActivationScope?,
    val subject: String,
)

private sealed interface ExtensionFactory {
    data class Interface(val constructor: Constructor<*>) : ExtensionFactory
    data class Bean(val serializer: KSerializer<Any>) : ExtensionFactory
}

private fun validateCardinality(point: RuntimePoint, size: Int) {
    when (point.model.cardinality) {
        ExtensionPointCardinalityModel.ONE -> require(size == 1) {
            "extension point ${point.model.id} requires exactly one contribution"
        }
        ExtensionPointCardinalityModel.ZERO_OR_ONE -> require(size <= 1) {
            "extension point ${point.model.id} accepts at most one contribution"
        }
        ExtensionPointCardinalityModel.MANY -> Unit
    }
}

private fun Throwable.unwrapInvocation(): Throwable {
    val target = (this as? java.lang.reflect.InvocationTargetException)?.targetException ?: return this
    suppressed.forEach(target::addSuppressed)
    return target
}

private val CONTRIBUTION_ORDER = compareBy<RuntimeContribution>(
    RuntimeContribution::order,
    RuntimeContribution::moduleIndex,
    RuntimeContribution::declarationIndex,
)

private data class CorePointSchema(val propertiesType: Class<out CoreExtensionPropertiesModel>)

private val CORE_EXTENSION_POINTS = mapOf(
    "lsprivilege.extractionCatalog" to CorePointSchema(ExtractionCatalogBeanModel::class.java),
    "lsprivilege.artifactResource" to CorePointSchema(ArtifactResourceBeanModel::class.java),
    "lsprivilege.operationSurface" to CorePointSchema(OperationSurfaceBeanModel::class.java),
)

private val DIRECT_HOST_EXTENSION_POINTS = setOf(
    "lsprivilege.settingsMigration",
)

private fun coreOwnedClassNames(
    model: ExtensionModel,
    properties: CoreExtensionPropertiesModel,
): List<String> = when (properties) {
    ExtractionCatalogBeanModel -> listOf(requireNotNull(model.implementationClass))
    is ArtifactResourceBeanModel -> emptyList()
    is OperationSurfaceBeanModel -> listOf(properties.dispatcherClass, properties.requestEncoderClass)
}

private val CORE_CONTRIBUTION_ORDER = compareBy<CoreRuntimeContribution>(
    CoreRuntimeContribution::order,
    CoreRuntimeContribution::moduleIndex,
    CoreRuntimeContribution::declarationIndex,
)
