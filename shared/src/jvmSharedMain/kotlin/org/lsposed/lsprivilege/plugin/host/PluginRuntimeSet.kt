package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

class PluginRuntimeSet private constructor(
    internal val input: StandardPreparationInput,
    val modules: PluginModuleRuntime,
    internal val plan: StandardBindingPlan,
    private val definitions: org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph,
    content: Map<String, StandardBundleContent>,
    private val classLoaders: ModuleClassLoaderFactory,
    internal val environment: PluginRuntimeEnvironment,
    private val compatibility: HostCompatibility,
    private val contextFactory: (StandardProviderRoutes, org.lsposed.lsprivilege.plugin.api.Operations,
        org.lsposed.lsprivilege.plugin.api.ExtensionArea, ContainerGraphServiceBinding?) -> org.lsposed.lsprivilege.plugin.api.PluginContext,
) : AutoCloseable {
    internal var containerStorage: (suspend (Int, String, List<Any?>) -> Any?)? = null
    internal var containerMaterializePayload: (suspend (PhysicalPayloadDescriptor, suspend () -> ByteArray?) -> ContainerFrozenPayload)? = null
    internal val containerPayloads = java.util.concurrent.ConcurrentHashMap<String, ContainerFrozenPayload>()
    internal val content = content.toMap()
    internal var containerSources: Map<String, Path> = emptyMap()
        private set

    internal fun retainContainerSources(sources: Map<String, Path>) {
        check(containerSources.isEmpty()) { "Container material sources already bound" }
        containerSources = sources.toMap()
    }

    private val dataRoot = requireNotNull(environment.contextRoot).resolveSibling("plugin-data")
    private val hostApiMajor = compatibility.hostApiMajor
    private val hostApiMinor = compatibility.hostApiMinor
    private val artifactStore = java.util.concurrent.atomic.AtomicReference<PluginDataRuntime?>()
    private val containerServiceIdentities = ContainerServiceIdentityIndex()

    internal fun captureContainerService(value: Any): ContainerGraphServiceBinding? =
        containerServiceIdentities.lookup(value)

    internal fun resolveContainerService(
        binding: ContainerGraphServiceBinding,
        contexts: MutableMap<Int, ScopedPluginContext>,
    ): Any {
        require(binding.contextId > 0 && binding.id > 0) { "Invalid Container service identity" }
        val route = plan.providers.singleOrNull { it.exactKey == binding.exactKey }
            ?: error("Container service provider is absent from the frozen graph: ${binding.exactKey}")
        val identity = FrozenContextServiceIdentity(binding.contextId, binding.exactKey,
            FrozenContextServicePaths(binding.settingsFile, binding.dataRoot, binding.cacheRoot,
                binding.temporaryRoot, binding.resourceRoot))
        val context = contexts.getOrPut(binding.contextId) {
            val roots = PluginStorageRoots(
                Paths.get(binding.dataRoot).toAbsolutePath().normalize(),
                Paths.get(binding.cacheRoot).toAbsolutePath().normalize(),
                Paths.get(binding.temporaryRoot).toAbsolutePath().normalize(),
            )
            val restored = plan.contextFor(route, definitions) { selected, operations, extensions ->
                contextFactory(selected, operations, extensions, binding.copy(
                    settingsFile = Paths.get(binding.settingsFile).toAbsolutePath().normalize().toString(),
                    dataRoot = roots.dataRoot.toString(), cacheRoot = roots.cacheRoot.toString(),
                    temporaryRoot = roots.temporaryRoot.toString(),
                ))
            } as ScopedPluginContext
            restored.also { containerServiceIdentities.registerRestoredContext(identity, it) }
        }
        return containerContextService(context, binding)
    }

    internal fun containerContextService(context: ScopedPluginContext, binding: ContainerGraphServiceBinding): Any = when (binding.kind) {
            "context" -> context
            "operations" -> context.operations
            "extensions" -> context.extensions
            "localization" -> context.localization
            "storage" -> context.storage
            "files" -> context.files
            "settings" -> context.settings
            "resourceAuthority" -> resourceStorageAuthority(context.resourceLibrary)
            "resource" -> context.resourceLibrary
            "artifacts" -> context.artifacts
            "logger" -> context.logger(requireNotNull(binding.argument) { "Container logger name is missing" })
            else -> error("Unknown Container service kind: ${binding.kind}")
        }

    private fun registerContainerContext(exactKey: String, context: ScopedPluginContext) {
        containerServiceIdentities.registerContext(exactKey, context)
    }

    internal fun provider(publication: StandardPublicationRef): StandardProviderRoutes =
        plan.providers.single { it.publication == publication }

    internal fun <T : Any> create(publication: StandardPublicationRef, type: Class<T>): T {
        val selected = provider(publication)
        require(type.isAssignableFrom(selected.metadata.serviceType)) { "Requested Class differs from frozen publication" }
        return type.cast(definitions.get(selected.exactKey))
    }

    internal fun owns(reference: org.lsposed.lsprivilege.plugin.api.ExactExtensionRef): Boolean =
        plan.providers.count { it.exactReference == reference } == 1

    internal fun <T : Any> contribution(
        reference: org.lsposed.lsprivilege.plugin.api.ExactExtensionRef, type: Class<T>,
    ): T = create(plan.providers.single { it.exactReference == reference }.publication, type)

    internal fun <T : Any> contributions(
        caller: StandardPublicationRef, point: org.lsposed.lsprivilege.plugin.api.ExtensionPointName<T>,
    ): List<Pair<org.lsposed.lsprivilege.plugin.api.ExactExtensionRef, T>> {
        val routes = provider(caller)
        routes.extensionDiagnostics[point.name]?.let { error(it.toString()) }
        val keys = routes.extensions[point.name] ?: error("No frozen extension point: ${point.name}")
        val selected = keys.map { key -> plan.providers.single { it.exactKey == key } }
        selected.forEach { require(point.type.isAssignableFrom(it.metadata.serviceType)) { "Contribution Class differs for ${point.name}" } }
        return selected.map { it.exactReference to create(it.publication, point.type) }
    }

    internal fun contentFor(publication: StandardPublicationRef): StandardBundleContent =
        content.getValue(provider(publication).metadata.location)

    internal fun contentFor(module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity): StandardBundleContent {
        val feature = input.features.single { it.installation == module.plugin.toFeatureInstallation() }
        require(feature.installation in input.eligibleFeatures) { "Content owner is not in the captured graph" }
        val bundle = feature.bundles.single { it.id == module.artifact && it.sha256 == module.contentSha256 }
        return content.getValue("bundle:${bundle.id}:${bundle.sha256}")
    }

    private fun packagedResources(plugin: org.lsposed.lsprivilege.plugin.api.PluginIdentity): List<Triple<
        org.lsposed.lsprivilege.plugin.api.ModuleIdentity,
        org.lsposed.lsprivilege.plugin.host.distribution.PackagedResourceDeclaration, StandardProviderRoutes>> {
        val feature = input.features.single { it.installation == plugin.toFeatureInstallation() }
        require(feature.installation in input.eligibleFeatures)
        val facts = feature.bundles.map { bundle -> bundle to
            (bundle.declarationState as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available) }
        return facts.flatMap { (bundle, state) ->
            state?.data?.resources.orEmpty().map { resource ->
                val module = org.lsposed.lsprivilege.plugin.api.ModuleIdentity(plugin, bundle.id, bundle.sha256)
                val file = contentFor(module).resources.single { it.id == resource.resource }
                require(contentFor(module).files.single { it.path == file.path }.kind == org.lsposed.lsprivilege.plugin.core.FileKindModel.FILE) { "Packaged Resource must reference a declared file" }
                val (codecBundle, codec) = facts.flatMap { (candidate, declarations) ->
                    declarations?.data?.canonicalCodecs.orEmpty().filter { it.contract == resource.contract }
                        .map { candidate to it }
                }.singleOrNull() ?: error("Missing or ambiguous packaged Resource canonical codec: ${resource.contract}")
                val route = plan.providers.single { it.publication.installation == feature.installation &&
                    it.publication.bundleId == codecBundle.id && it.publication.bundleSha256 == codecBundle.sha256 &&
                    it.publication.declarationId == codec.contribution }
                require(route.metadata.resourceCodecType != null) { "Package codec lacks its exact value type" }
                Triple(module, resource, route)
            }
        }
    }

    private fun resourceLibrary(root: Path, module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity): FileResourceLibrary {
        contentFor(module) // Validate the actual Context's exact module, not merely its owner family.
        val inputs = packagedResources(module.plugin)
        val owner = org.lsposed.lsprivilege.plugin.api.PluginCoordinate(module.plugin.feature.groupId, module.plugin.feature.artifactId)
        val library = FileResourceLibrary(root, owner)
        try {
            inputs.forEach { (sourceModule, declaration, route) ->
                val source = contentFor(sourceModule)
                val file = source.resources.single { it.id == declaration.resource }
                val path = source.root.resolve(file.path)
                requireNoFollowFile(source.root, path)
                val contract = org.lsposed.lsprivilege.plugin.api.ResourceContractId(declaration.contract)
                library.projectPackageResource(org.lsposed.lsprivilege.plugin.api.PluginResourceRef(sourceModule, declaration.resource),
                    declaration.id, path, declaration.mediaType, contract, requireNotNull(route.metadata.resourceCodecType),
                    declaration.displayName) { bytes ->
                    @Suppress("UNCHECKED_CAST")
                    val codec = create(route.publication, org.lsposed.lsprivilege.plugin.api.ResourceCodec::class.java)
                        as org.lsposed.lsprivilege.plugin.api.ResourceCodec<Any>
                    require(codec.supportedContracts.isEmpty() || contract in codec.supportedContracts) { "Package codec does not support $contract" }
                    codec.decode(contract, bytes)
                }
            }
            return library
        } catch (error: Throwable) {
            runCatching(library::discardPackageView).onFailure(error::addSuppressed)
            throw error
        }
    }

    private var dataRuntime: PluginDataRuntime? = null
    private var activeDataRuntimeOpenCalls = 0
    private var state = RuntimeSetState.OPEN

    fun runCoordinator(
        dataRuntime: PluginDataRuntime,
        workspaceRoot: Path,
        runLauncher: PluginRunLauncher,
    ): PluginRunCoordinator {
        synchronized(this) {
            requireOpen("open a run coordinator")
            require(this.dataRuntime === dataRuntime && dataRuntime.owner === this) {
                "run coordinator data runtime is not owned by this plugin runtime"
            }
        }
        return PluginRunCoordinator(workspaceRoot, runLauncher)
    }

    /** Returns a local launcher for callers that explicitly select in-process execution. */
    fun localRunLauncher(workspaceRoot: Path): LocalPluginRunLauncher {
        synchronized(this) { requireOpen("create a local run launcher") }
        return LocalPluginRunLauncher(workspaceRoot, classLoaders, environment, compatibility)
    }

    fun openDataRuntime(io: PluginDataIo): PluginDataRuntime {
        synchronized(this) {
            requireOpen("open a data runtime")
            check(dataRuntime == null && activeDataRuntimeOpenCalls == 0) {
                "plugin runtime already owns a data runtime"
            }
            activeDataRuntimeOpenCalls++
        }
        try {
            createNoFollowDirectories(requireNotNull(dataRoot.parent), Paths.get(dataRoot.fileName.toString()))
            val opened = PluginDataRuntime.open(
                owner = this,
                root = dataRoot,
                io = io,
            )
            synchronized(this) {
                check(state == RuntimeSetState.OPEN) { "plugin runtime closed while opening a data runtime" }
                check(dataRuntime == null)
                dataRuntime = opened
                artifactStore.set(opened)
            }
            return opened
        } finally {
            synchronized(this) { activeDataRuntimeOpenCalls-- }
        }
    }

    @Synchronized
    internal fun dataRuntimeClosed(runtime: PluginDataRuntime) {
        check(dataRuntime === runtime) { "data runtime is not owned by this plugin runtime" }
        artifactStore.compareAndSet(runtime, null)
        dataRuntime = null
    }

    internal fun contextForAttack(
        reference: org.lsposed.lsprivilege.plugin.api.ExactExtensionRef,
    ): ScopedPluginContext {
        synchronized(this) { requireOpen("open an Attack context") }
        val routes = plan.providers.single { it.exactReference == reference }
        return plan.contextFor(routes, definitions) { selected, operations, extensions ->
            contextFactory(selected, operations, extensions, null)
        }.let { context -> (context as ScopedPluginContext).also { registerContainerContext(routes.exactKey, it) } }
    }

    /** The migration coordinator supplies an already admitted descriptor; discovery is not preparation. */
    internal fun migrationRuntimeFactory(targetCodec: org.lsposed.lsprivilege.plugin.api.ExactExtensionRef? = null): PluginMigrationRuntimeFactory = PluginMigrationRuntimeFactory { descriptor ->
        synchronized(this) { requireOpen("retain a migration implementation") }
        val implementation = plan.providers.single { it.exactReference == descriptor.implementation }
        val settingsMigration = descriptor.scopeKind == org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.SETTINGS
        val serviceType = if (settingsMigration) org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration::class.java
            else org.lsposed.lsprivilege.plugin.api.PluginDataMigration::class.java
        require(serviceType.isAssignableFrom(implementation.metadata.serviceType)) {
            "Migration publication has a different API Class for ${descriptor.scopeKind}"
        }
        require(descriptor.scopeKind != org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.RESOURCE || targetCodec != null) {
            "Resource migration requires a resolved canonical codec"
        }
        val codec = targetCodec?.let { reference ->
            plan.providers.single { it.exactReference == reference }.also {
                require(org.lsposed.lsprivilege.plugin.api.ResourceCodec::class.java.isAssignableFrom(it.metadata.serviceType)) {
                    "Migration codec publication has a different API Class"
                }
            }
        }
        // These closures retain the captured definition graph and its material, never live selection.
        object : RetainedMigrationImplementation {
            private var opened = false
            private var closed = false
            override fun open(context: org.lsposed.lsprivilege.plugin.api.PluginMigrationContext): OpenedMigrationRuntime {
                synchronized(this) {
                    check(!opened && !closed) { "Retained migration is already opened or closed" }
                    require(context.descriptor == descriptor) { "Migration descriptor changed after capture" }
                    opened = true
                }
                val implementationOwner: AutoCloseable?
                val instance = if (settingsMigration) {
                    val settings = create(implementation.publication, org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration::class.java)
                    val adapter = SettingsDataMigrationAdapter(settings, environment, descriptor.scopeId)
                    implementationOwner = settings as? AutoCloseable
                    adapter
                } else {
                    create(implementation.publication, org.lsposed.lsprivilege.plugin.api.PluginDataMigration::class.java).also {
                        implementationOwner = it as? AutoCloseable
                    }
                }
                var createdCodec: org.lsposed.lsprivilege.plugin.api.ResourceCodec<Any>? = null
                val validator = try {
                    @Suppress("UNCHECKED_CAST")
                    val value = codec?.let { create(it.publication, org.lsposed.lsprivilege.plugin.api.ResourceCodec::class.java)
                        as org.lsposed.lsprivilege.plugin.api.ResourceCodec<Any> }
                    createdCodec = value
                    value?.also {
                        require(requireNotNull(descriptor.targetContract) in it.supportedContracts) {
                            "Migration codec does not support the target contract"
                        }
                    }
                } catch (error: Throwable) {
                    (createdCodec as? AutoCloseable)?.let { runCatching(it::close).onFailure(error::addSuppressed) }
                    implementationOwner?.let { runCatching(it::close).onFailure(error::addSuppressed) }
                    throw error
                }
                val scope = PluginContextScope()
                return object : OpenedMigrationRuntime {
                    private var closed = false
                    override val implementation = instance
                    override val contextOwner: AutoCloseable = scope
                    override fun validate(output: org.lsposed.lsprivilege.plugin.api.PluginMigrationOutput): org.lsposed.lsprivilege.plugin.api.PluginMigrationOutput {
                        scope.requireOpen()
                        val codec = validator ?: return output
                        val bytes = output.payload.readMigrationBytes(MAX_RESOURCE_MIGRATION_VALIDATION_BYTES)
                        val value = codec.decode(requireNotNull(descriptor.targetContract), bytes.copyOf())
                        val type = requireNotNull(this@PluginRuntimeSet.plan.providers.single {
                            it.exactReference == targetCodec
                        }.metadata.resourceCodecType) { "Migration codec has no exact value type" }
                        val mapping = ResourceDataMapping()
                        // Bytes-only authorities do not acquire a new typed-document requirement.
                        // The authority rejects a missing document if the frozen input was typed.
                        val document = try {
                            val schema = mapping.schema(type)
                            kotlinx.serialization.json.Json.encodeToString(schema) to mapping.encode(value, type)
                        } catch (failure: ResourceMappingException) { null }
                        scope.requireOpen()
                        return output.copy(payload = MigrationByteArrayPayload(bytes, document?.first, document?.second))
                    }
                    override fun close() {
                        synchronized(this) { if (closed) return; closed = true }
                        val failures = arrayListOf<Throwable>()
                        (validator as? AutoCloseable)?.let { closeInto(it, failures) }
                        implementationOwner?.let { closeInto(it, failures) }
                        closeInto(scope, failures)
                        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("Migration runtime failed to close", failures)
                    }
                }
            }
            override fun close() { synchronized(this) { closed = true } }
        }
    }

    internal fun closeFailure(
        context: ScopedPluginContext,
        subject: String,
        error: Throwable,
    ) = org.lsposed.lsprivilege.plugin.api.PluginFailure(
        context.plugin, context.module, subject, org.lsposed.lsprivilege.plugin.api.PluginFailurePhase.CLOSE,
        error.message ?: error::class.java.name, error,
    )

    internal fun openAttackHost(
        dataRuntime: PluginDataRuntime,
        coordinator: PluginRunCoordinator,
        hostDomainId: String,
        executionDomain: org.lsposed.lsprivilege.plugin.api.ExecutionDomain,
    ): AttackRuntimeHost {
        synchronized(this) {
            requireOpen("open Attack contributions")
            require(this.dataRuntime === dataRuntime && dataRuntime.owner === this) {
                "Attack Host data runtime is not owned by this plugin runtime"
            }
        }
        return AttackRuntimeHost(this, coordinator, hostDomainId, executionDomain)
    }

    override fun close() {
        synchronized(this) {
            when (state) {
                RuntimeSetState.CLOSED -> return
                RuntimeSetState.CLOSING -> throw IllegalStateException("plugin runtime close is already in progress")
                RuntimeSetState.OPEN -> Unit
            }
            check(activeDataRuntimeOpenCalls == 0) { "Data runtime creation is still in progress" }
            state = RuntimeSetState.CLOSING
        }
        val failures = ArrayList<Throwable>()
        // Management closure releases its loader handles; ordinary objects keep their captured
        // classes, Context and material token alive independently of this owner.
        closeInto(modules, failures)
        synchronized(this) { state = RuntimeSetState.CLOSED }
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("captured runtime loader handles failed to close", failures)
        }
    }

    private fun requireOpen(action: String) {
        check(state == RuntimeSetState.OPEN) { "cannot $action after plugin runtime close begins" }
    }

    companion object {
        internal fun prepareCaller(
            input: StandardPreparationInput,
            modules: PluginModuleRuntime,
            content: Map<String, StandardBundleContent>,
            classLoaders: ModuleClassLoaderFactory,
            environment: PluginRuntimeEnvironment,
            compatibility: HostCompatibility,
        ): PreparedCaller {
            val publications = input.features.filter { it.installation in input.eligibleFeatures }
                .flatMap { it.bundles }.distinctBy { it.id.toString() to it.sha256 }.flatMap { bundle ->
                    val state = bundle.declarationState
                    if (state !is org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available) return@flatMap emptyList()
                    val location = "bundle:${bundle.id}:${bundle.sha256}"
                    state.declarations.mapNotNull { declaration ->
                        val publication = declaration.publication ?: return@mapNotNull null
                        val type = modules.requireOwnedClass(location, publication.definitionProvider)
                        require(org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider::class.java.isAssignableFrom(type)) {
                            "Generated definition entry has a different SDK Class: ${publication.definitionProvider}"
                        }
                        val provider = type.getConstructor().newInstance() as org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider
                        require(provider.publicationId == publication.publicationId) { "Publication ID differs from its generated entry" }
                        require(provider.declaredProductType.name == publication.declaredProductType &&
                            provider.serviceType.name == (declaration.contract?.type ?: declaration.type)) {
                            "Generated definition types differ from the captured declaration: ${publication.publicationId}"
                        }
                        val readerTypes = provider.resourceReaderTypes()
                        require((readerTypes == null) == (declaration.resourceReader == null)) {
                            "ResourceReader facts differ from generated entry: ${publication.publicationId}"
                        }
                        val codecType = provider.resourceCodecType()
                        require((codecType == null) == (declaration.resourceCodec == null)) {
                            "ResourceCodec facts differ from generated entry: ${publication.publicationId}"
                        }
                        if (readerTypes != null || codecType != null) {
                            fun matches(expected: org.lsposed.lsprivilege.plugin.api.internal.ResourceDataType,
                                actual: kotlin.reflect.KType): Boolean =
                                resourceDataClassifier(expected.classifier) == (actual.classifier as? kotlin.reflect.KClass<*>)?.qualifiedName &&
                                    expected.nullable == actual.isMarkedNullable &&
                                    expected.arguments.size == actual.arguments.size &&
                                    expected.arguments.zip(actual.arguments).all { (fact, argument) ->
                                        fact.variance == (argument.variance?.name ?: "STAR") &&
                                            (fact.type?.let { type -> argument.type?.let { matches(type, it) } } ?: (argument.type == null))
                                    }
                            fun verifyIdentity(actual: kotlin.reflect.KType) {
                                val type = requireNotNull(actual.classifier as? kotlin.reflect.KClass<*>).java
                                if (!type.isPrimitive) require(Class.forName(type.name, false, modules.loader(location)) === type) {
                                    "ResourceReader type is outside its captured class space: ${type.name}"
                                }
                                actual.arguments.forEach { it.type?.let(::verifyIdentity) }
                            }
                            if (readerTypes != null) {
                                verifyIdentity(readerTypes.keyType)
                                verifyIdentity(readerTypes.valueType)
                                val facts = requireNotNull(declaration.resourceReader)
                                require(matches(facts.key.root, readerTypes.keyType) && matches(facts.value.root, readerTypes.valueType)) {
                                    "ResourceReader actual types differ from catalog: ${publication.publicationId}"
                                }
                            }
                            if (codecType != null) {
                                verifyIdentity(codecType)
                                require(matches(requireNotNull(declaration.resourceCodec).root, codecType)) {
                                    "ResourceCodec actual type differs from catalog: ${publication.publicationId}"
                                }
                                require(org.lsposed.lsprivilege.plugin.api.ResourceCodec::class.java.isAssignableFrom(provider.serviceType)) {
                                    "ResourceCodec publication has a different API Class"
                                }
                            }
                        }
                        PreparedProviderMetadata(location, publication.publicationId, provider,
                            provider.serviceType, provider.declaredProductType, provider.dependencies.toList(),
                            declaration.contract?.takeIf { it.kind == "extension-point" }?.id, declaration.contract?.id,
                            declaration.resourceReader, readerTypes, codecType)
                    }
                }
            val plan = StandardBindingPlan.create(input, publications) { location, name ->
                try { modules.loader(location).loadClass(name) } catch (_: ClassNotFoundException) { null }
            }
            lateinit var runtime: PluginRuntimeSet
            val contextRoot = requireNotNull(environment.contextRoot)
            createNoFollowDirectories(requireNotNull(contextRoot.parent), contextRoot.fileName)
            val settings = PluginSettingsOwner(contextRoot, environment.preferencesStoreFactory)
            val services = environment.copy(
                resourceLibraryFactory = { plugin, module ->
                    val owner = org.lsposed.lsprivilege.plugin.api.PluginCoordinate(plugin.feature.groupId, plugin.feature.artifactId)
                    val resourceRoot = contextRoot.resolveSibling("plugin-resources")
                    createNoFollowDirectories(requireNotNull(resourceRoot.parent),
                        Paths.get(resourceRoot.fileName.toString(), owner.groupId, owner.pluginId))
                    runtime.resourceLibrary(resourceRoot.resolve(owner.groupId).resolve(owner.pluginId), module)
                },
                artifactStoreFactory = { plugin, _ ->
                    requireNotNull(runtime.artifactStore.get()) { "Host Data runtime has not been opened" }
                        .artifactsFor(org.lsposed.lsprivilege.plugin.api.PluginCoordinate(plugin.feature.groupId, plugin.feature.artifactId))
                },
            )
            val contextFactory: (StandardProviderRoutes, org.lsposed.lsprivilege.plugin.api.Operations,
                org.lsposed.lsprivilege.plugin.api.ExtensionArea, ContainerGraphServiceBinding?) -> org.lsposed.lsprivilege.plugin.api.PluginContext =
                { routes, operations, extensions, frozen ->
                    val settingsBinding = if (frozen == null) {
                        settings.standardBinding(routes.moduleIdentity, input.domain.record.hostDomainId)
                    } else {
                        settings.standardBindingAtCapturedPath(routes.moduleIdentity, input.domain.record.hostDomainId,
                            Paths.get(frozen.settingsFile))
                    }
                    val storageRoots = frozen?.let { binding ->
                        PluginStorageRoots(Paths.get(binding.dataRoot), Paths.get(binding.cacheRoot), Paths.get(binding.temporaryRoot))
                    }
                    val contextServices = frozen?.let { binding -> services.copy(
                        artifactStoreFactory = { plugin, module ->
                            if (runtime.containerStorage == null) requireNotNull(services.artifactStoreFactory).invoke(plugin, module)
                            else ContainerArtifactStore(
                                request = { operation, args -> requireNotNull(runtime.containerStorage).invoke(binding.contextId, operation, args) },
                                materialize = { fact, read -> requireNotNull(runtime.containerMaterializePayload).invoke(fact, read) },
                            )
                        },
                        resourceLibraryFactory = { _, module ->
                            if (runtime.containerStorage == null) runtime.resourceLibrary(Paths.get(binding.resourceRoot), module)
                            else FileResourceLibrary(Paths.get(binding.resourceRoot),
                                org.lsposed.lsprivilege.plugin.api.PluginCoordinate(module.plugin.feature.groupId, module.plugin.feature.artifactId),
                                remoteStorage = { operation, args ->
                                    requireNotNull(runtime.containerStorage) { "Container Resource storage transport is unavailable" }
                                        .invoke(binding.contextId, operation, args)
                                })
                        },
                    ) } ?: services
                    ScopedPluginContext.fromCaptured(routes, input.domain.record.hostDomainId, operations, extensions,
                        content.getValue(routes.metadata.location), contextServices, compatibility,
                        settingsBinding.store, settingsBinding.dataFile, storageRoots,
                        frozen?.let { Paths.get(it.resourceRoot).toAbsolutePath().normalize() })
                }
            val context: (StandardProviderRoutes, org.lsposed.lsprivilege.plugin.api.Operations,
                org.lsposed.lsprivilege.plugin.api.ExtensionArea) -> org.lsposed.lsprivilege.plugin.api.PluginContext =
                { routes, operations, extensions ->
                    (contextFactory(routes, operations, extensions, null) as ScopedPluginContext).also {
                        runtime.registerContainerContext(routes.exactKey, it)
                    }
                }
            runtime = PluginRuntimeSet(input, modules, plan, plan.definitions(context), content,
                classLoaders, services, compatibility, contextFactory)
            input.features.filter { it.installation in input.eligibleFeatures }.forEach { feature ->
                runtime.packagedResources(org.lsposed.lsprivilege.plugin.api.PluginIdentity(
                    feature.installation.featureId, feature.installation.archiveSha256))
            }
            return PreparedCaller(runtime)
        }

        internal class PreparedCaller(internal val runtime: PluginRuntimeSet) {
            val plan get() = runtime.plan
            val content get() = runtime.content
            private fun contentFor(publication: StandardPublicationRef) = runtime.contentFor(publication)
            fun files(publication: StandardPublicationRef, compatibility: HostCompatibility, scope: PluginContextScope): org.lsposed.lsprivilege.plugin.api.PluginFiles {
                val source = contentFor(publication)
                return PluginFilesImpl(source.root, source.files, source.resources, compatibility, scope, source.retention)
            }
            fun localization(publication: StandardPublicationRef, locale: kotlinx.coroutines.flow.StateFlow<String>,
                compatibility: HostCompatibility, scope: PluginContextScope): org.lsposed.lsprivilege.plugin.api.PluginLocalization {
                val source = contentFor(publication)
                return PluginLocalizationImpl(locale, source.root, source.files, source.localization, compatibility, scope, source.retention)
            }
            fun <T : Any> create(type: Class<T>): T {
                require(type.isAssignableFrom(plan.caller.metadata.serviceType)) { "Caller Class differs from its frozen entry" }
                return runtime.create(plan.caller.publication, type)
            }
        }

    }
}

private enum class RuntimeSetState {
    OPEN,
    CLOSING,
    CLOSED,
}

internal fun closeInto(closeable: AutoCloseable, failures: MutableList<Throwable>) {
    try {
        closeable.close()
    } catch (error: Throwable) {
        failures += error
    }
}

private const val MAX_RESOURCE_MIGRATION_VALIDATION_BYTES = 64L * 1024L * 1024L

private fun org.lsposed.lsprivilege.plugin.api.ReadablePayload.readMigrationBytes(maximum: Long): ByteArray =
    open().use { reader ->
        require(reader.size in 0..maximum) { "migration validation payload exceeds its byte budget" }
        val output = java.io.ByteArrayOutputStream(reader.size.toInt())
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException("migration validation read interrupted")
            val count = reader.read(buffer, 0, buffer.size)
            if (count < 0) break
            output.write(buffer, 0, count)
            require(output.size().toLong() <= maximum) { "migration validation payload exceeds its byte budget" }
        }
        output.toByteArray()
    }

private class SettingsDataMigrationAdapter(
    private val migration: org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration,
    internal val environment: PluginRuntimeEnvironment,
    scopeId: String,
) : org.lsposed.lsprivilege.plugin.api.PluginDataMigration {
    private val temporaryRoot = PluginDataDomainPaths.domainRootForScope(requireNotNull(environment.contextRoot), scopeId)

    override suspend fun prepare(context: org.lsposed.lsprivilege.plugin.api.PluginMigrationContext):
        List<org.lsposed.lsprivilege.plugin.api.PluginMigrationOutput> {
        val input = context.inputs.singleOrNull { it.id == "settings" }
            ?: error("settings migration requires exactly one settings input")
        createNoFollowDirectory(temporaryRoot)
        val work = Files.createTempDirectory(temporaryRoot, ".settings-migration-")
        val source = work.resolve("source.preferences_pb")
        val output = work.resolve("output.preferences_pb")
        try {
            input.payload.open().use { reader ->
                Files.newOutputStream(source, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { stream ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        kotlinx.coroutines.currentCoroutineContext().ensureActive()
                        val count = reader.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        stream.write(buffer, 0, count)
                    }
                }
            }
            val job = SupervisorJob()
            val scope = CoroutineScope(job + Dispatchers.IO)
            try {
                val current = withTimeout(environment.settingsMigrationTimeoutMillis) {
                    environment.preferencesStoreFactory(source, scope).data.first()
                }
                val migrated = withTimeout(environment.settingsMigrationTimeoutMillis) { migration.migrate(current) }
                withTimeout(environment.settingsMigrationTimeoutMillis) {
                    val outputStore = environment.preferencesStoreFactory(output, scope)
                    outputStore.updateData { migrated }
                    outputStore.data.first()
                }
            } finally {
                withContext(NonCancellable) { job.cancelAndJoin() }
            }
            val outputBytes = if (Files.exists(output, LinkOption.NOFOLLOW_LINKS)) {
                require(Files.isRegularFile(output, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(output)) {
                    "settings migration output is not a regular Preferences file"
                }
                Files.readAllBytes(output)
            } else ByteArray(0)
            return listOf(org.lsposed.lsprivilege.plugin.api.PluginMigrationOutput(
                "settings",
                "application/x-protobuf",
                MigrationByteArrayPayload(outputBytes, null, null),
            ))
        } finally {
            deleteMigrationDirectory(work)
        }
    }
}

private fun deleteMigrationDirectory(directory: Path) {
    if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) return
    require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(directory)) {
        "migration temporary path is not a no-follow directory"
    }
    Files.walk(directory).use { paths ->
        paths.sorted(java.util.Comparator.reverseOrder()).forEach { path ->
            require(!Files.isSymbolicLink(path)) { "migration temporary path contains a symbolic link" }
            Files.deleteIfExists(path)
        }
    }
}

internal class MigrationByteArrayPayload(
    private val bytes: ByteArray,
    val schemaJson: String?,
    val bodyJson: String?,
) : org.lsposed.lsprivilege.plugin.api.ReadablePayload {
    override fun open(): org.lsposed.lsprivilege.plugin.api.ArtifactReader = object :
        org.lsposed.lsprivilege.plugin.api.ArtifactReader {
        private var offset = 0
        override val size: Long = bytes.size.toLong()

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (this.offset == bytes.size) return -1
            val count = minOf(length, bytes.size - this.offset)
            bytes.copyInto(buffer, offset, this.offset, this.offset + count)
            this.offset += count
            return count
        }

        override fun close() = Unit
    }
}
