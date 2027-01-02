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
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class PluginRuntimeSet private constructor(
    internal val input: StandardPreparationInput,
    val modules: PluginModuleRuntime,
    internal val plan: StandardBindingPlan,
    private val definitions: org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph,
    content: Map<String, StandardBundleContent>,
    private val classLoaders: ModuleClassLoaderFactory,
    internal val environment: PluginRuntimeEnvironment,
    private val compatibility: HostCompatibility,
    private val contextFactory: (org.lsposed.lsprivilege.plugin.api.PluginIdentity, org.lsposed.lsprivilege.plugin.api.Operations,
        org.lsposed.lsprivilege.plugin.api.ExtensionArea, ContainerGraphServiceBinding?) -> org.lsposed.lsprivilege.plugin.api.PluginContext,
    private val moduleFactory: (ScopedPluginContext, org.lsposed.lsprivilege.plugin.api.ModuleIdentity,
        String, ContainerGraphServiceBinding?) -> ScopedPluginModule,
) : AutoCloseable {
    private val materialFeatures = capturedMaterialFeatures(input)
    private val contexts = linkedMapOf<org.lsposed.lsprivilege.plugin.api.PluginIdentity, ScopedPluginContext>()
    private val moduleViews = linkedMapOf<String, ScopedPluginModule>()
    private val frozenContexts = linkedMapOf<String, ContainerGraphServiceBinding>()
    private val frozenModules = linkedMapOf<String, ContainerGraphServiceBinding>()

    private fun pluginKey(plugin: org.lsposed.lsprivilege.plugin.api.PluginIdentity): String = plugin.release.storedReleaseKey()

    private fun pluginFor(key: String): org.lsposed.lsprivilege.plugin.api.PluginIdentity = materialFeatures
        .map { projectIdentity(it.installation.featureId) }
        .singleOrNull { pluginKey(it) == key } ?: error("Frozen plugin environment is absent from the captured graph: $key")

    @Synchronized
    internal fun contextFor(plugin: org.lsposed.lsprivilege.plugin.api.PluginIdentity): ScopedPluginContext {
        require(pluginFor(pluginKey(plugin)) == plugin) { "Plugin environment escaped its captured graph" }
        return contexts.getOrPut(plugin) {
            plan.contextFor(plugin, definitions) { selected, operations, extensions ->
                contextFactory(selected, operations, extensions, frozenContexts[pluginKey(plugin)])
            } as ScopedPluginContext
        }
    }

    internal fun moduleFor(loader: ClassLoader): ScopedPluginModule = moduleFor(modules.sourceOf(loader))

    internal fun contextFor(loader: ClassLoader): ScopedPluginContext {
        val location = modules.sourceOf(loader)
        val feature = materialFeatures.single { it.bundles.any { bundle -> bundle.location == location } }
        return contextFor(projectIdentity(feature.installation.featureId))
    }

    @Synchronized
    internal fun moduleFor(location: String): ScopedPluginModule = moduleViews.getOrPut(location) {
        require(modules.hasLoader(location)) { "Module environment has no captured code loader: $location" }
        val feature = materialFeatures.singleOrNull { feature -> feature.bundles.any { it.location == location } }
            ?: error("Module environment is not a real captured material module: $location")
        val bundle = feature.bundles.single { it.location == location }
        val plugin = projectIdentity(feature.installation.featureId)
        val module = projectModuleIdentity(plugin, bundle.id)
        moduleFactory(contextFor(plugin), module, location, frozenModules[location])
    }

    @Synchronized
    internal fun bindFrozenEnvironment(binding: ContainerGraphServiceBinding) {
        val plugin = pluginFor(binding.exactKey)
        val prior = frozenContexts.putIfAbsent(binding.exactKey, binding)
        require(prior == null || prior.contextId == binding.contextId && prior.resourceRoot == binding.resourceRoot) {
            "Plugin environment was rebound to different captured service facts"
        }
        contexts[plugin]?.let { require(it.containerContextId == binding.contextId &&
            it.containerResourceRoot.toString() == binding.resourceRoot) { "Plugin environment was already initialized with different service facts" } }
        binding.moduleLocation?.let { location ->
            val previous = frozenModules.putIfAbsent(location, binding)
            require(previous == null || previous.copy(id = binding.id, kind = binding.kind, argument = binding.argument) == binding) {
                "Module environment was rebound to different captured service paths"
            }
        }
    }

    internal fun capturedEnvironmentServices(): List<CapturedContextService> = materialFeatures.flatMap { feature ->
        feature.bundles.filter { it.module.codeRoots.isNotEmpty() || it.module.nativePaths.isNotEmpty() }
    }.flatMap { bundle ->
        val module = moduleFor(bundle.location)
        listOf(module.containerContext, module)
    }.distinct()
    internal var containerStorage: (suspend (String, String, List<Any?>) -> Any?)? = null
    internal var containerMaterializePayload: (suspend (PhysicalPayloadDescriptor, suspend () -> ByteArray?) -> ContainerFrozenPayload)? = null
    internal val containerPayloads = java.util.concurrent.ConcurrentHashMap<String, ContainerFrozenPayload>()
    private var containerCallback: (suspend (Any, Class<*>, String, String, Array<Any?>) -> Any?)? = null
    private var containerCallbackEnded = false

    @Synchronized
    internal fun bindContainerCallback(callback: suspend (Any, Class<*>, String, String, Array<Any?>) -> Any?) {
        check(!containerCallbackEnded && containerCallback == null) { "Container callback is already bound or ended" }
        containerCallback = callback
    }

    internal suspend fun invokeContainerCallback(receiver: Any, owner: Class<*>, name: String, descriptor: String,
        arguments: Array<Any?>): Any? {
        val callback = synchronized(this) {
            if (containerCallbackEnded) throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure("ContainerCallbackEnded")
            containerCallback ?: throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure("ContainerCallbackNotReady")
        }
        return callback(receiver, owner, name, descriptor, arguments)
    }

    @Synchronized
    internal fun endContainerCallbacks() {
        containerCallbackEnded = true
        containerCallback = null
    }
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
    internal fun resolveContainerService(
        binding: ContainerGraphServiceBinding,
    ): Any {
        require(binding.contextId.isNotBlank() && binding.id > 0) { "Invalid Container service identity" }
        bindFrozenEnvironment(binding)
        return containerContextService(contextFor(pluginFor(binding.exactKey)), binding)
    }

    internal fun containerContextService(context: ScopedPluginContext, binding: ContainerGraphServiceBinding): Any = when (binding.kind) {
            "context" -> context
            "operations" -> context.operations
            "extensions" -> context.extensions
            "module" -> moduleFor(requireNotNull(binding.moduleLocation))
            "localization" -> context.localization
            "storage" -> moduleFor(requireNotNull(binding.moduleLocation)).storage
            "files" -> context.files
            "settings" -> moduleFor(requireNotNull(binding.moduleLocation)).settings
            "resourceAuthority" -> resourceStorageAuthority(context.resourceLibrary)
            "resource" -> context.resourceLibrary
            "artifacts" -> context.artifacts
            "logger" -> moduleFor(requireNotNull(binding.moduleLocation)).logger(requireNotNull(binding.argument) { "Container logger name is missing" })
            else -> error("Unknown Container service kind: ${binding.kind}")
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
        val feature = materialFeatures.singleOrNull { it.installation == module.plugin.toFeatureInstallation() }
            ?: error("Content owner is not in the captured material graph")
        val bundle = feature.bundles.single { it.module.id == module.moduleId }
        return content.getValue(runtimeModuleLocation(feature.installation.release, bundle.module.id, bundle.sha256))
    }

    internal fun manifestFor(context: ScopedPluginContext): org.lsposed.lsprivilege.plugin.api.PluginManifestView {
        require(context.containerOrigin === this) { "Manifest Context belongs to a different captured runtime" }
        val pluginRoutes = plan.providers.filter { it.moduleIdentity.plugin == context.plugin }
        val feature = input.features.single { it.installation == context.plugin.toFeatureInstallation() }
        val presentation = feature.bundles.first().description.presentation
        fun icon(moduleId: String, resourceId: String): org.lsposed.lsprivilege.plugin.api.PluginManifestIconRef? {
            val bundle = feature.bundles.singleOrNull { it.module.id == moduleId } ?: return null
            val declared = bundle.description.content.getValue("files").jsonArray.singleOrNull {
                it.jsonObject["id"]?.jsonPrimitive?.content == resourceId
            }?.jsonObject ?: return null
            if ((declared["moduleId"]?.jsonPrimitive?.content ?: "main") != moduleId) return null
            val module = projectModuleIdentity(context.plugin, bundle.id)
            val source = contentFor(module)
            val resource = source.resources.singleOrNull { it.id == resourceId } ?: return null
            if (source.files.singleOrNull { it.path == resource.path }?.kind != org.lsposed.lsprivilege.plugin.core.FileKindModel.FILE) return null
            val files = PluginFilesImpl(source.root, source.files, source.resources, compatibility,
                PluginContextScope(closeWithOwner = false), source.retention)
            return org.lsposed.lsprivilege.plugin.api.PluginManifestIconRef(module, resourceId) { files.open(resourceId) }
        }
        return ContextPluginManifestView(context.plugin, environment.locale, presentation,
            presentation.icon?.let { icon(it.moduleId, it.resourceId) },
            implementation = {
                presentation.info?.let { entry ->
                    val bundle = feature.bundles.single { it.module.id == entry.moduleId }
                    val location = runtimeModuleLocation(feature.installation.release, bundle.module.id, bundle.sha256)
                    val providerType = modules.requireOwnedClass(location, entry.definitionProvider)
                    require(org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider::class.java.isAssignableFrom(providerType)) {
                        "Manifest definition entry has a different SDK Class"
                    }
                    val productType = modules.requireOwnedClass(location, entry.declaredProductType)
                    require(org.lsposed.lsprivilege.plugin.api.PluginInfo::class.java.isAssignableFrom(productType)) {
                        "Manifest product does not implement the exact SDK PluginInfo"
                    }
                    val provider = providerType.getConstructor().newInstance() as org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider
                    require(provider.publicationId == "plugin-info:${entry.implementation}" &&
                        provider.declaredProductType === productType &&
                        provider.serviceType === org.lsposed.lsprivilege.plugin.api.PluginInfo::class.java) {
                        "Manifest definition facts differ from plugin.conf"
                    }
                    val dependencies = linkedMapOf<String, String>()
                    val collections = linkedMapOf<String, List<String>>()
                    fun selectedExtensions(point: String): List<String> {
                        val selections = pluginRoutes.mapNotNull { it.extensions[point] }.distinct()
                        return selections.singleOrNull() ?: error("Manifest contribution requires one frozen plugin selection: $point")
                    }
                    provider.dependencies.forEach { dependency ->
                        require(Class.forName(dependency.contract.name, false, modules.loader(location)) === dependency.contract) {
                            "Manifest dependency Class differs from its captured module"
                        }
                        if (dependency.point == null) {
                            val points = input.features.filter { it.installation in input.eligibleFeatures }
                                .flatMap { it.bundles }.flatMap { candidate ->
                                    (candidate.declarationState as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available)
                                        ?.declarations.orEmpty()
                                }.filter { it.kind == "extension-point" && it.type == dependency.contract.name }
                                .map { it.id }.distinct()
                            val operation = pluginRoutes.mapNotNull { it.operations[dependency.contract] }.distinct().singleOrNull()
                            require(points.size + (if (operation != null || pluginRoutes.any { dependency.contract.name in it.operationDiagnostics }) 1 else 0) == 1) {
                                "Manifest dependency has no unique frozen business contract"
                            }
                            if (points.isEmpty()) {
                                dependencies[dependency.parameter] = requireNotNull(operation) { "Manifest Operation dependency is absent" }
                            } else {
                                val point = points.single()
                                val key = selectedExtensions(point).singleOrNull() ?: error("Manifest scalar extension dependency requires one frozen contribution")
                                require(dependency.contract.isAssignableFrom(plan.providers.single { it.exactKey == key }.metadata.serviceType)) {
                                    "Manifest extension dependency has a different Class"
                                }
                                dependencies[dependency.parameter] = key
                            }
                        } else {
                            val keys = selectedExtensions(requireNotNull(dependency.point))
                            require(keys.all { key -> dependency.contract.isAssignableFrom(plan.providers.single { it.exactKey == key }.metadata.serviceType) }) {
                                "Manifest contribution dependency has a different Class"
                            }
                            collections[dependency.parameter] = keys
                        }
                    }
                    (dependencies.values + collections.values.flatten()).distinct().forEach { key ->
                        require(plan.prepareEntry(plan.providers.single { it.exactKey == key }.publication) == StandardEntryPreparation.Ready) {
                            "Manifest dependency requires Host preparation"
                        }
                    }
                    val key = "${context.containerExactKey}/plugin-info:${entry.implementation}"
                    val definition = provider.definition(org.lsposed.lsprivilege.plugin.api.internal.DefinitionInput(
                        key, dependencies, collections))
                    require(definition.exactKey == key) { "Manifest definition changed its captured key" }
                    val product = definition.create(org.lsposed.lsprivilege.plugin.api.internal.DefinitionLookup(definitions::get))
                    require(productType.isInstance(product)) { "Manifest factory returned a different Class" }
                    product as org.lsposed.lsprivilege.plugin.api.PluginInfo
                }
            },
            dynamicIcon = { resourceId -> presentation.info?.let { icon(it.moduleId, resourceId) } })
    }

    private fun packagedResources(plugin: org.lsposed.lsprivilege.plugin.api.PluginIdentity): List<Pair<
        org.lsposed.lsprivilege.plugin.api.ModuleIdentity,
        org.lsposed.lsprivilege.plugin.host.distribution.PackagedResourceDeclaration>> {
        val feature = materialFeatures.singleOrNull { it.installation == plugin.toFeatureInstallation() }
            ?: error("Packaged resource owner is not in the captured material graph")
        val facts = feature.bundles.map { bundle -> bundle to
            (bundle.declarationState as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available) }
        return facts.flatMap { (bundle, state) ->
            state?.data?.resources.orEmpty().map { resource ->
                val module = projectModuleIdentity(plugin, bundle.id)
                val file = contentFor(module).resources.single { it.id == resource.resource }
                require(contentFor(module).files.single { it.path == file.path }.kind == org.lsposed.lsprivilege.plugin.core.FileKindModel.FILE) { "Packaged Resource must reference a declared file" }
                module to resource
            }
        }
    }

    private fun resourceLibrary(root: Path, plugin: org.lsposed.lsprivilege.plugin.api.PluginIdentity): FileResourceLibrary {
        require(pluginFor(pluginKey(plugin)) == plugin)
        val owners = listOf(plugin) + input.features.filter { feature ->
            feature.installation in input.eligibleFeatures && feature.installation != plugin.toFeatureInstallation() &&
                feature.bundles.all { bundle ->
                    val state = bundle.declarationState as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available
                    state != null && state.declarations.isEmpty() &&
                        !modules.hasLoader(runtimeModuleLocation(feature.installation.release, bundle.module.id, bundle.sha256))
                }
        }.map { projectIdentity(it.installation.featureId) }
        val inputs = owners.flatMap(::packagedResources)
        val owner = org.lsposed.lsprivilege.plugin.api.PluginCoordinate(plugin.release.authorPackage, plugin.release.groupPackage, plugin.release.id)
        val library = FileResourceLibrary(root, owner)
        try {
            inputs.forEach { (sourceModule, declaration) ->
                val source = contentFor(sourceModule)
                val file = source.resources.single { it.id == declaration.resource }
                val path = source.root.resolve(file.path)
                requireNoFollowFile(source.root, path)
                val contract = org.lsposed.lsprivilege.plugin.api.ResourceContractId(declaration.contract)
                library.projectPackageResource(org.lsposed.lsprivilege.plugin.api.PluginResourceRef(sourceModule, declaration.resource),
                    declaration.id, path, declaration.mediaType, contract, declaration.displayName)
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
        return contextFor(routes.moduleIdentity.plugin)
    }

    internal fun closeFailure(
        reference: org.lsposed.lsprivilege.plugin.api.ExactExtensionRef,
        subject: String,
        error: Throwable,
    ) = org.lsposed.lsprivilege.plugin.api.PluginFailure(
        reference.module.plugin, reference.module, subject, org.lsposed.lsprivilege.plugin.api.PluginFailurePhase.CLOSE,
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
            endContainerCallbacks()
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
        internal fun prepareProviderMetadata(
            input: StandardPreparationInput,
            modules: PluginModuleRuntime,
        ): List<PreparedProviderMetadata> {
            return input.features.filter { it.installation in input.eligibleFeatures }
                .flatMap { it.bundles }.distinctBy { it.id.toString() to it.sha256 }.flatMap { bundle ->
                    val state = bundle.declarationState
                    if (state !is org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available) return@flatMap emptyList()
                    val location = bundle.location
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
                        if (readerTypes != null) {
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
                        }
                        PreparedProviderMetadata(location, publication.publicationId, provider,
                            provider.serviceType, provider.declaredProductType, provider.dependencies.toList(),
                            declaration.contract?.takeIf { it.kind == "extension-point" }?.id, declaration.contract?.id,
                            declaration.resourceReader, readerTypes)
                    }
                }
        }

        internal fun prepareBindingPlan(
            input: StandardPreparationInput,
            modules: PluginModuleRuntime,
        ): StandardBindingPlan {
            val plan = StandardBindingPlan.create(input, prepareProviderMetadata(input, modules)) { location, name ->
                try { modules.loader(location).loadClass(name) } catch (_: ClassNotFoundException) { null }
            }
            return plan
        }

        internal fun prepareCaller(
            input: StandardPreparationInput,
            modules: PluginModuleRuntime,
            content: Map<String, StandardBundleContent>,
            classLoaders: ModuleClassLoaderFactory,
            environment: PluginRuntimeEnvironment,
            compatibility: HostCompatibility,
        ): PreparedCaller {
            val plan = prepareBindingPlan(input, modules)
            lateinit var runtime: PluginRuntimeSet
            val contextRoot = requireNotNull(environment.contextRoot)
            createNoFollowDirectories(requireNotNull(contextRoot.parent), contextRoot.fileName)
            val stateRoot = environment.settingsStorageRoot ?: contextRoot
            createNoFollowDirectories(requireNotNull(stateRoot.parent), stateRoot.fileName)
            val settings = PluginSettingsOwner(stateRoot, environment.preferencesStoreFactory)
            val services = environment.copy(
                resourceLibraryFactory = { plugin ->
                    val owner = org.lsposed.lsprivilege.plugin.api.PluginCoordinate(plugin.release.authorPackage, plugin.release.groupPackage, plugin.release.id)
                    val resourceRoot = contextRoot.resolveSibling("plugin-resources")
                    createNoFollowDirectories(requireNotNull(resourceRoot.parent),
                        Paths.get(resourceRoot.fileName.toString(), owner.groupPackage, owner.id))
                    runtime.resourceLibrary(resourceRoot.resolve(owner.groupPackage).resolve(owner.id), plugin)
                },
                artifactStoreFactory = { plugin ->
                    requireNotNull(runtime.artifactStore.get()) { "Host Data runtime has not been opened" }
                        .artifactsFor(org.lsposed.lsprivilege.plugin.api.PluginCoordinate(plugin.release.authorPackage, plugin.release.groupPackage, plugin.release.id))
                },
            )
            val contextFactory: (org.lsposed.lsprivilege.plugin.api.PluginIdentity, org.lsposed.lsprivilege.plugin.api.Operations,
                org.lsposed.lsprivilege.plugin.api.ExtensionArea, ContainerGraphServiceBinding?) -> org.lsposed.lsprivilege.plugin.api.PluginContext =
                { plugin, operations, extensions, frozen ->
                    val feature = input.features.single { it.installation == plugin.toFeatureInstallation() }
                    val source = feature.bundles.map { content.getValue(it.location) }.distinct().single()
                    val scope = PluginContextScope(closeWithOwner = false)
                    val contextServices = frozen?.let { binding -> services.copy(
                        artifactStoreFactory = { owner ->
                            if (runtime.containerStorage == null) services.artifactStoreFactory(owner)
                            else ContainerArtifactStore(
                                request = { operation, args -> requireNotNull(runtime.containerStorage).invoke(binding.contextId, operation, args) },
                                materialize = { fact, read -> requireNotNull(runtime.containerMaterializePayload).invoke(fact, read) },
                            )
                        },
                        resourceLibraryFactory = { owner ->
                            if (runtime.containerStorage == null) runtime.resourceLibrary(Paths.get(binding.resourceRoot), owner)
                            else FileResourceLibrary(Paths.get(binding.resourceRoot),
                                org.lsposed.lsprivilege.plugin.api.PluginCoordinate(owner.release.authorPackage, owner.release.groupPackage, owner.release.id),
                                remoteStorage = { operation, args ->
                                    requireNotNull(runtime.containerStorage) { "Container Resource storage transport is unavailable" }
                                        .invoke(binding.contextId, operation, args)
                                })
                        },
                    ) } ?: services
                    ScopedPluginContext(plugin, operations, extensions,
                        PluginLocalizationImpl(services.locale, source.root, source.files, source.localization,
                            compatibility, scope, source.retention),
                        PluginFilesImpl(source.root, source.files, source.resources, compatibility, scope, source.retention),
                        { contextServices.resourceLibraryFactory(plugin) }, { contextServices.artifactStoreFactory(plugin) },
                        scope, runtime.pluginKey(plugin),
                        frozen?.let { Paths.get(it.resourceRoot).toAbsolutePath().normalize() }
                            ?: contextRoot.resolveSibling("plugin-resources").resolve(plugin.release.authorPackage).resolve(plugin.release.groupPackage)
                                .resolve(plugin.release.id).toAbsolutePath().normalize(),
                        frozen?.contextId ?: java.util.UUID.randomUUID().toString(), runtime, input.domain.record.hostDomainId)
                }
            val moduleFactory: (ScopedPluginContext, org.lsposed.lsprivilege.plugin.api.ModuleIdentity,
                String, ContainerGraphServiceBinding?) -> ScopedPluginModule = { context, module, location, frozen ->
                    val settingsBinding = if (frozen == null) settings.lazyStandardBinding(module, input.domain.record.hostDomainId)
                    else settings.standardBindingAtCapturedPath(module, input.domain.record.hostDomainId, Paths.get(frozen.settingsFile))
                    ScopedPluginModule.fromCaptured(context, module, location, content.getValue(location), services,
                        compatibility, settingsBinding, frozen?.let { binding ->
                            PluginStorageRoots(Paths.get(binding.dataRoot), Paths.get(binding.cacheRoot), Paths.get(binding.temporaryRoot))
                        })
                }
            runtime = PluginRuntimeSet(input, modules, plan, plan.definitions(), content,
                classLoaders, services, compatibility, contextFactory, moduleFactory)
            modules.retainContainerOrigin(runtime)
            input.features.filter { it.installation in input.eligibleFeatures }.forEach { feature ->
                runtime.packagedResources(projectIdentity(feature.installation.featureId))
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
            fun prepareEntry(name: String, descriptor: String): StandardEntryPreparation =
                plan.prepareEntry(plan.caller.publication, name, descriptor)

            fun <T : Any> create(type: Class<T>, entryName: String? = null, descriptor: String? = null): T {
                val prepared = plan.prepareEntry(plan.caller.publication, entryName, descriptor)
                if (prepared != StandardEntryPreparation.Ready) throw StandardEntryPreparationException(prepared)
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
