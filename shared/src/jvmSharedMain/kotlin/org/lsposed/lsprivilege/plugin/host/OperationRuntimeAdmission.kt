package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ArtifactRef
import org.lsposed.lsprivilege.plugin.api.BuiltinOperationType
import org.lsposed.lsprivilege.plugin.api.ConfigurationDocument
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.FrozenRefStatus
import org.lsposed.lsprivilege.plugin.api.OperationDescriptor
import org.lsposed.lsprivilege.plugin.api.OperationDispatcher
import org.lsposed.lsprivilege.plugin.api.OperationRef
import org.lsposed.lsprivilege.plugin.api.GeneratedOperationContribution
import org.lsposed.lsprivilege.plugin.host.PackageExtensionRef as ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.OperationRequestEncoder
import org.lsposed.lsprivilege.plugin.api.OperationSurfaceDescriptor
import org.lsposed.lsprivilege.plugin.api.GeneratedOperationContract
import org.lsposed.lsprivilege.plugin.api.GeneratedOperationModule
import org.lsposed.lsprivilege.plugin.api.OperationType
import org.lsposed.lsprivilege.plugin.api.PluginTypeId
import org.lsposed.lsprivilege.plugin.api.RunArtifact
import org.lsposed.lsprivilege.plugin.api.RunResources
import org.lsposed.lsprivilege.plugin.api.PluginFailure
import org.lsposed.lsprivilege.plugin.api.PluginFailurePhase
import org.lsposed.lsprivilege.plugin.core.ModuleLoadingModel
import org.lsposed.lsprivilege.plugin.core.OperationDomainModel
import org.lsposed.lsprivilege.plugin.core.OperationSurfaceBeanModel
import org.lsposed.lsprivilege.plugin.core.OperationSurfaceDeclarationModel
import org.lsposed.lsprivilege.plugin.core.OperationTypeModel
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.Base64
import kotlinx.serialization.serializer
import kotlin.reflect.full.createType

class OperationRuntimeAdmission internal constructor(
    private val modules: PluginModuleRuntime,
    extensions: PluginExtensionRuntime,
    private val contexts: ProviderContexts,
) {
    val surfaces: List<OperationSurfaceDescriptor>
    val contracts: List<GeneratedOperationContract<*>>
    private val admittedById: Map<String, List<AdmittedOperationSurfaceRuntime>>
    private val localById: Map<String, List<AdmittedLocalOperationContribution>>
    private val admissionFailures = ArrayList<PluginFailure>()

    init {
        val admitted = ArrayList<AdmittedOperationSurfaceRuntime>()
        extensions.coreContributions("lsprivilege.operationSurface").forEach { contribution ->
            val moduleId = RuntimeModuleId(
                contribution.owner.plugin.identity,
                contribution.owner.module.id,
            )
            try {
                val bean = contribution.properties as OperationSurfaceBeanModel
                val declaration = contribution.owner.plugin.admitted.operationSurfaces.singleOrNull {
                    it.contractId == bean.contractId
                } ?: error("operation surface has no admitted descriptor")
                val dispatcherClass = modules.requireOwnedClass(moduleId, bean.dispatcherClass)
                require(OperationDispatcher::class.java.isAssignableFrom(dispatcherClass)) {
                    "generated dispatcher does not implement OperationDispatcher"
                }
                val constructors = dispatcherClass.constructors.filter { Modifier.isPublic(it.modifiers) }
                require(constructors.size == 1) { "generated dispatcher must have one public constructor" }
                val constructor = constructors.single()
                require(
                    constructor.parameterTypes.contentEquals(
                        arrayOf(RunResources::class.java, Any::class.java),
                    ),
                ) { "generated dispatcher constructor differs from the admitted runtime contract" }
                validateOperationTypes(declaration, moduleId)
                val expected = declaration.toApiDescriptor()
                val probe = constructor.newInstance(AdmissionRunResources, Any()) as OperationDispatcher
                require(probe.descriptor == expected) {
                    "generated dispatcher descriptor differs from the admitted descriptor"
                }
                val factoryClass = modules.requireOwnedClass(moduleId, bean.contributionClass)
                require(GeneratedOperationContribution::class.java.isAssignableFrom(factoryClass)) {
                    "generated contribution binding does not implement GeneratedOperationContribution"
                }
                val factoryConstructors = factoryClass.constructors.filter { Modifier.isPublic(it.modifiers) }
                require(factoryConstructors.size == 1 && factoryConstructors.single().parameterCount == 0) {
                    "generated contribution binding must have one public no-argument constructor"
                }
                val factory = factoryConstructors.single().newInstance() as GeneratedOperationContribution<*>
                require(factory.contractId == expected.contractId && factory.shape == expected.shape) {
                    "generated contribution binding contract or shape differs from its descriptor"
                }
                require(factory.contractClass.isInterface) {
                    "generated operation contract class is not an interface"
                }
                val encoderClass = modules.requireOwnedClass(moduleId, bean.requestEncoderClass)
                require(OperationRequestEncoder::class.java.isAssignableFrom(encoderClass)) {
                    "generated request encoder does not implement OperationRequestEncoder"
                }
                val encoderConstructors = encoderClass.constructors.filter { Modifier.isPublic(it.modifiers) }
                require(encoderConstructors.size == 1 && encoderConstructors.single().parameterCount == 0) {
                    "generated request encoder must have one public no-argument constructor"
                }
                val encoder = encoderConstructors.single().newInstance() as OperationRequestEncoder
                require(encoder.descriptor == expected) {
                    "generated request encoder descriptor differs from the admitted descriptor"
                }
                admitted += AdmittedOperationSurfaceRuntime(
                    owner = moduleId,
                    caller = contribution.exactRef(),
                    descriptor = expected,
                    contributionFactory = factory,
                    dispatcherConstructor = constructor,
                    requestEncoderConstructor = encoderConstructors.single(),
                )
            } catch (error: Throwable) {
                val failure = contexts.failure(
                    moduleId,
                    "${contribution.model.point}/${contribution.model.id}",
                    PluginFailurePhase.VALIDATE,
                    error,
                )
                if (contribution.owner.module.loading == ModuleLoadingModel.OPTIONAL) {
                    admissionFailures += failure
                    extensions.removeCoreContribution(contribution)
                } else {
                    throw failure
                }
            }
        }
        admittedById = Collections.unmodifiableMap(
            admitted.groupBy { it.descriptor.contractId }.mapValues { (_, values) ->
                Collections.unmodifiableList(values.toList())
            },
        )
        val deterministic = admitted.sortedWith(
            compareBy<AdmittedOperationSurfaceRuntime>(
                { it.descriptor.contractId },
                { it.descriptor.shape },
                { it.caller.plugin.coordinate.groupId },
                { it.caller.plugin.coordinate.pluginId },
                { it.caller.plugin.versionCode },
                { it.caller.moduleId },
                { it.caller.extensionPointId },
                { it.caller.extensionId },
            ),
        )
        surfaces = Collections.unmodifiableList(deterministic.map { it.descriptor })
        val local = ArrayList<AdmittedLocalOperationContribution>()
        val generatedContracts = ArrayList<GeneratedOperationContract<*>>()
        modules.loaders.keys.sortedWith(compareBy({ it.coordinate.groupId }, { it.coordinate.pluginId }, { it.versionCode }, { it.moduleId })).forEach { moduleId ->
            val loader = modules.loader(moduleId)
            val moduleClass = runCatching { loader.loadClass(GENERATED_OPERATION_MODULE_CLASS) }.getOrNull()
                ?.takeIf { it.classLoader === loader } ?: return@forEach
            require(GeneratedOperationModule::class.java.isAssignableFrom(moduleClass)) {
                "generated Operation module does not implement GeneratedOperationModule"
            }
            val constructors = moduleClass.constructors.filter { Modifier.isPublic(it.modifiers) }
            require(constructors.size == 1 && constructors.single().parameterCount == 0) {
                "generated Operation module must have one public no-argument constructor"
            }
            val generated = constructors.single().newInstance() as GeneratedOperationModule
            val moduleContracts = generated.contracts()
            generatedContracts += moduleContracts
            generated.contributions().forEach { factory ->
                require(factory.contractId.isNotBlank() && factory.shape.isNotBlank()) {
                    "generated Operation contribution metadata is incomplete"
                }
                val contract = moduleContracts.singleOrNull {
                    it.contractId == factory.contractId && it.shape == factory.shape &&
                        it.contractClass === factory.contractClass
                } ?: error("generated Operation contribution has no matching contract")
                require(loader.loadClass(contract.contractClass.name) === contract.contractClass) {
                    "generated Operation contract is not visible in its owning module"
                }
                val manifestIdentity = extensions.coreContributions("lsprivilege.operationSurface")
                    .singleOrNull { contribution ->
                        contribution.owner.runtimeId() == moduleId &&
                            (contribution.properties as? OperationSurfaceBeanModel)?.contractId == factory.contractId
                    }?.exactRef()
                local += AdmittedLocalOperationContribution(
                    owner = moduleId,
                    identity = manifestIdentity ?: generatedOperationRef(moduleId, factory.contributionId),
                    contract = contract,
                    factory = factory,
                )
            }
        }
        val localContracts = generatedContracts.groupBy { it.contractClass }
        localContracts.values.forEach { candidates ->
            require(candidates.map { it.contractId to it.shape }.distinct().size == 1) {
                "generated Operation contract class has conflicting identities or shapes"
            }
        }
        localById = Collections.unmodifiableMap(local.groupBy { it.contract.contractId }.mapValues { (_, values) ->
            Collections.unmodifiableList(values.toList())
        })
        val contractCandidates = (deterministic.map { it.contributionFactory } +
            localContracts.values.map { it.first() }).groupBy { it.contractClass }
        contracts = Collections.unmodifiableList(contractCandidates.values.map { candidates ->
            require(candidates.map { it.contractId to it.shape }.distinct().size == 1) {
                "generated Operation contract class has conflicting identities or shapes"
            }
            candidates.first()
        })
    }

    fun failures(): List<PluginFailure> = Collections.unmodifiableList(admissionFailures.toList())

    internal fun localBinding(
        domain: OperationActivationDomain,
        caller: ExactExtensionRef,
        plan: OperationBindingPlan,
        ref: OperationRef<*, *>,
    ): AdmittedLocalOperationContribution {
        val callerLoader = modules.loader(RuntimeModuleId(caller.plugin.toPackageIdentity(), caller.moduleId))
        val candidates = localById[ref.contractId].orEmpty().filter { candidate ->
            plan.isEnabled(candidate.identity.plugin.toPackageIdentity(), caller) && runCatching {
                callerLoader.loadClass(candidate.contract.contractClass.name) === candidate.contract.contractClass
            }.getOrDefault(false)
        }
        val selected = resolveOperationBinding(
            domain,
            caller,
            ref.contractId,
            candidates.map { candidate ->
                OperationBindingCandidate(candidate.identity, candidate.contract.contractId, candidate.contract.shape, candidate)
            },
            plan,
        ).value
        return selected
    }

    /** Resolve all contracts for this caller before activation; ambiguous selections fail here. */
    internal fun activate(
        domain: OperationActivationDomain,
        caller: ExactExtensionRef,
        plan: OperationBindingPlan,
    ): ActivatedOperationBindings {
        val resolved = linkedMapOf<String, AdmittedOperationSurfaceRuntime>()
        val resolvedLocalContractIds = linkedSetOf<String>()
        val callerLoader = modules.loader(RuntimeModuleId(caller.plugin.toPackageIdentity(), caller.moduleId))
        admittedById.forEach { (contractId, allCandidates) ->
            val candidates = allCandidates.filter { candidate ->
                plan.isEnabled(candidate.caller.plugin.toPackageIdentity(), caller) && runCatching {
                    callerLoader.loadClass(candidate.contributionFactory.contractClass.name) ===
                        candidate.contributionFactory.contractClass
                }.getOrDefault(false)
            }
            if (candidates.isEmpty()) return@forEach
            val selected = resolveOperationBinding(
                domain,
                caller,
                contractId,
                candidates.map { candidate ->
                    OperationBindingCandidate(
                        identity = candidate.caller,
                        contractId = candidate.descriptor.contractId,
                        shape = candidate.descriptor.shape,
                        value = candidate,
                    )
                },
                plan,
            )
            resolved[contractId] = selected.value
        }
        localById.forEach { (contractId, allCandidates) ->
            val candidates = allCandidates.filter { candidate ->
                plan.isEnabled(candidate.identity.plugin.toPackageIdentity(), caller) && runCatching {
                    callerLoader.loadClass(candidate.contract.contractClass.name) === candidate.contract.contractClass
                }.getOrDefault(false)
            }
            if (candidates.isEmpty()) return@forEach
            resolveOperationBinding(
                domain,
                caller,
                contractId,
                candidates.map { candidate ->
                    OperationBindingCandidate(
                        candidate.identity,
                        candidate.contract.contractId,
                        candidate.contract.shape,
                        candidate,
                    )
                },
                plan,
            )
            resolvedLocalContractIds += contractId
        }
        plan.selections.filter { it.caller == caller }.forEach { selection ->
            require(selection.contractId in resolved || selection.contractId in resolvedLocalContractIds) {
                "operation binding plan references an unavailable contract: ${selection.contractId}"
            }
        }
        return ActivatedOperationBindings(domain, caller, Collections.unmodifiableMap(resolved))
    }

    private fun validateOperationTypes(surface: OperationSurfaceDeclarationModel, owner: RuntimeModuleId) {
        surface.operations.forEach { operation ->
            sequenceOf(operation.requestType, operation.successValueType).forEach { validateType(it, owner) }
        }
    }

    private fun validateType(type: OperationTypeModel, owner: RuntimeModuleId) {
        when (type) {
            is OperationTypeModel.Builtin, is OperationTypeModel.ArtifactRefType -> Unit
            is OperationTypeModel.ListType -> validateType(type.element, owner)
            is OperationTypeModel.StringMapType -> validateType(type.value, owner)
            is OperationTypeModel.PluginDto -> validatePluginType(type.id, owner)
            is OperationTypeModel.ResourceRefType -> validatePluginType(type.valueType, owner)
        }
    }

    private fun validatePluginType(type: org.lsposed.lsprivilege.plugin.core.PluginTypeIdModel, owner: RuntimeModuleId) {
        val typeModule = if (type.coordinate == owner.coordinate) {
            RuntimeModuleId(owner.plugin, type.moduleId).takeIf { it in modules.loaders }
        } else {
            null
        } ?: modules.resolveUniqueModule(type.coordinate, type.moduleId)
        val valueClass = modules.requireOwnedClass(
            typeModule,
            type.className,
        )
        serializer(valueClass.kotlin.createType())
    }
}

internal data class AdmittedLocalOperationContribution(
    val owner: RuntimeModuleId,
    val identity: ExactExtensionRef,
    val contract: GeneratedOperationContract<*>,
    val factory: GeneratedOperationContribution<*>,
)

private const val GENERATED_OPERATION_MODULE_CLASS = "org.lsposed.lsprivilege.generated.LSPrivilegeGeneratedOperationModule"

private fun generatedOperationRef(owner: RuntimeModuleId, contributionId: String): ExactExtensionRef {
    val suffix = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(contributionId.toByteArray(Charsets.UTF_8))
        .ifEmpty { "empty" }
    return ExactExtensionRef(
        plugin = owner.plugin.toPackageReferenceIdentity(),
        moduleId = owner.moduleId,
        extensionPointId = "lsprivilege.operationSurface",
        extensionId = "generated.$suffix",
    )
}

internal data class ActivatedOperationBindings(
    val domain: OperationActivationDomain,
    val caller: ExactExtensionRef,
    private val byContractId: Map<String, AdmittedOperationSurfaceRuntime>,
) {
    fun runtime(ref: OperationRef<*, *>): AdmittedOperationSurfaceRuntime {
        val selected = requireNotNull(byContractId[ref.contractId]) {
            "operation contract is not bound for this caller and activation domain: ${ref.contractId}"
        }
        require(selected.descriptor.operations.any { it.ref == ref }) {
            "operation is not declared by the selected contribution: $ref"
        }
        return selected
    }
}

internal data class AdmittedOperationSurfaceRuntime(
    val owner: RuntimeModuleId,
    val caller: ExactExtensionRef,
    val descriptor: OperationSurfaceDescriptor,
    val contributionFactory: GeneratedOperationContribution<*>,
    val dispatcherConstructor: java.lang.reflect.Constructor<*>,
    val requestEncoderConstructor: java.lang.reflect.Constructor<*>,
)

private object AdmissionRunResources : RunResources {
    override val executionDomain: ExecutionDomain = ExecutionDomain.APP_UID

    override fun checkArtifact(ref: ArtifactRef): FrozenRefStatus =
        error("admission resources cannot be queried")

    override fun checkResource(ref: org.lsposed.lsprivilege.plugin.api.ResourceRef<*>): FrozenRefStatus =
        error("admission resources cannot be queried")

    override fun artifact(ref: ArtifactRef): RunArtifact =
        error("admission resources cannot be opened")

    override fun <T : Any> resource(
        ref: org.lsposed.lsprivilege.plugin.api.ResourceRef<T>,
        decode: (ByteArray) -> T,
    ): T = error("admission resources cannot be opened")
}

private fun OperationSurfaceDeclarationModel.toApiDescriptor(): OperationSurfaceDescriptor {
    return OperationSurfaceDescriptor(
        contractId = contractId,
        shape = shape,
        displayNameKey = displayNameKey,
        operations = operations.map { operation ->
            OperationDescriptor(
                ref = OperationRef<Any, Any>(contractId, operation.dispatchKey),
                displayNameKey = operation.displayNameKey,
                requestType = operation.requestType.toApiType(),
                successValueType = operation.successValueType.toApiType(),
                domains = operation.domains.mapTo(linkedSetOf()) { it.toApiDomain() },
            )
        },
    )
}

private fun OperationTypeModel.toApiType(): OperationType = when (this) {
    is OperationTypeModel.Builtin -> OperationType.Builtin(
        BuiltinOperationType.valueOf(kind.name),
        nullable,
    )
    is OperationTypeModel.ListType -> OperationType.ListType(element.toApiType(), nullable)
    is OperationTypeModel.StringMapType -> OperationType.StringMapType(value.toApiType(), nullable)
    is OperationTypeModel.PluginDto -> OperationType.PluginDto(id.toApiTypeId(), nullable)
    is OperationTypeModel.ResourceRefType -> OperationType.ResourceRefType(valueType.toApiTypeId(), nullable)
    is OperationTypeModel.ArtifactRefType -> OperationType.ArtifactRefType(nullable)
}

private fun org.lsposed.lsprivilege.plugin.core.PluginTypeIdModel.toApiTypeId(): PluginTypeId =
    PluginTypeId(coordinate, moduleId, className)

private fun OperationDomainModel.toApiDomain(): ExecutionDomain = ExecutionDomain.valueOf(name)
