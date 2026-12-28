package org.lsposed.lsprivilege.plugin.host

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import org.lsposed.lsprivilege.plugin.api.ExtensionArea
import org.lsposed.lsprivilege.plugin.api.ModuleIdentity
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginFailure
import org.lsposed.lsprivilege.plugin.api.PluginFailurePhase
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginFiles
import org.lsposed.lsprivilege.plugin.api.PluginLocalization
import org.lsposed.lsprivilege.plugin.api.PluginStorage
import org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration
import org.lsposed.lsprivilege.plugin.core.SettingsMigrationModel
import org.lsposed.lsprivilege.plugin.api.PluginArchitecture
import org.lsposed.lsprivilege.plugin.api.PluginPlatform
import org.lsposed.lsprivilege.plugin.api.PluginRuntimeTarget
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.Operations
import org.lsposed.lsprivilege.plugin.api.ResourceLibrary
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import org.lsposed.lsprivilege.plugin.api.ResourceRevision
import org.lsposed.lsprivilege.plugin.api.ResourceType
import org.lsposed.lsprivilege.plugin.api.ArtifactStore
import org.lsposed.lsprivilege.plugin.api.ArtifactRecord
import org.lsposed.lsprivilege.plugin.api.ArtifactRef
import org.lsposed.lsprivilege.plugin.api.ArtifactReader
import org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot
import org.lsposed.lsprivilege.plugin.api.ArtifactDeleteResult
import org.lsposed.lsprivilege.plugin.api.ArtifactIngestResult
import org.lsposed.lsprivilege.plugin.api.ArtifactPinResult
import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import org.lsposed.lsprivilege.plugin.api.FrozenExportSource
import org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest
import org.lsposed.lsprivilege.plugin.api.ResourceMutationResult
import org.lsposed.lsprivilege.plugin.api.ResourceUpdateRequest
import org.lsposed.lsprivilege.plugin.api.ResourceReadResult
import org.lsposed.lsprivilege.plugin.api.ResourceDeleteResult
import org.lsposed.lsprivilege.plugin.api.ResourceRecord
import org.lsposed.lsprivilege.plugin.api.ResourceDisplayMetadata
import org.lsposed.lsprivilege.plugin.api.ResourceCrudHooks
import org.lsposed.lsprivilege.plugin.api.ResourceMatcher
import org.lsposed.lsprivilege.plugin.api.ResourceCodec
import org.lsposed.lsprivilege.plugin.api.ResourceContractId
import org.lsposed.lsprivilege.plugin.api.ResourceCommitRequest
import org.lsposed.lsprivilege.plugin.api.ResourceHookResult
import org.lsposed.lsprivilege.plugin.api.ResourceOrigin
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.onStart
import org.apache.logging.log4j.Logger

data class PluginRuntimeEnvironment(
    val locale: StateFlow<String>,
    val loggerProvider: (String) -> Logger,
    val contextRoot: Path? = null,
    val runIdentity: Pair<String, Long>? = null,
    val preferencesStoreFactory: (Path, CoroutineScope) -> DataStore<Preferences> = { path, scope ->
        androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = scope) { path.toFile() }
    },
    val settingsMigrationTimeoutMillis: Long = 60_000,
    val resourceLibraryFactory: (PluginIdentity, ModuleIdentity) -> ResourceLibrary = { _, _ ->
        throw IllegalStateException("ResourceLibrary factory is unavailable")
    },
    val artifactStoreFactory: (PluginIdentity, ModuleIdentity) -> ArtifactStore = { _, _ ->
        throw IllegalStateException("ArtifactStore factory is unavailable")
    },
)

internal data class ContainerContextServicePaths(
    val settingsFile: Path,
    val storage: PluginStorageRoots,
    val resourceRoot: Path,
)

internal class ScopedPluginContext(
    override val plugin: PluginIdentity,
    override val module: ModuleIdentity,
    operations: Operations,
    private val extensionDelegate: ExtensionArea,
    localization: PluginLocalization,
    storage: PluginStorage,
    files: PluginFiles,
    settings: DataStore<Preferences>,
    private val resourceLibraryProvider: () -> ResourceLibrary,
    private val artifactStoreProvider: () -> ArtifactStore,
    private val loggerProvider: (String) -> Logger,
    private val scope: PluginContextScope,
    private val loggerScope: HostLoggerScope,
    private val onClose: (ScopedPluginContext) -> Unit,
    internal val containerExactKey: String,
    internal val containerSettingsFile: Path,
    internal val containerResourceRoot: Path,
    internal val containerContextId: String,
    internal val containerOrigin: PluginRuntimeSet,
    configuration: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap()),
) : PluginContext, AutoCloseable, CapturedContextService {
    override val containerContext get() = this
    override val containerServiceKind = "context"
    private val storageDelegate = storage
    override val operations: Operations = CapturedOperations(this, operations)
    override val localization: PluginLocalization = CapturedLocalization(this, localization)
    override val storage: PluginStorage = CapturedStorage(this, storage)
    override val files: PluginFiles = CapturedFiles(this, files)
    override val settings: DataStore<Preferences> = CapturedSettings(this, settings)
    companion object {
        internal fun fromCaptured(
            routes: StandardProviderRoutes,
            domainId: String,
            operations: Operations,
            extensions: ExtensionArea,
            content: StandardBundleContent,
            environment: PluginRuntimeEnvironment,
            compatibility: HostCompatibility,
            settings: DataStore<Preferences>,
            settingsFile: Path,
            capturedStorageRoots: PluginStorageRoots? = null,
            capturedResourceRoot: Path? = null,
            origin: PluginRuntimeSet,
            capturedContextId: String? = null,
        ): ScopedPluginContext {
            val module = routes.moduleIdentity
            val plugin = module.plugin
            // Ordinary Context services follow their caller's references, not management close.
            val scope = PluginContextScope(closeWithOwner = false)
            val loggerScope = HostLoggerScope(environment.runIdentity, closeWithOwner = false)
            val coordinate = org.lsposed.lsprivilege.plugin.api.PluginCoordinate(plugin.feature.groupId, plugin.feature.artifactId)
            val moduleScope = PluginSettingsOwner.standardScope(module)
            val storageRoot = PluginDataDomainPaths.domainRoot(requireNotNull(environment.contextRoot), domainId).resolve("storage")
            try {
                return ScopedPluginContext(
                    plugin, module, operations, extensions,
                    PluginLocalizationImpl(environment.locale, content.root, content.files, content.localization,
                        compatibility, scope, content.retention),
                    scope.own(PluginStorageImpl(coordinate, moduleScope, module.contentSha256,
                        storageRoot, scope,
                        capturedStorageRoots?.temporaryRoot
                            ?: java.nio.file.Files.createTempDirectory(content.root.parent, "context-temporary-").toRealPath(),
                        content.retention, capturedStorageRoots)),
                    PluginFilesImpl(content.root, content.files, content.resources, compatibility, scope, content.retention),
                    settings,
                    { environment.resourceLibraryFactory(plugin, module) },
                    { environment.artifactStoreFactory(plugin, module) },
                    { name -> loggerScope.logger(module, domainId, name, environment.loggerProvider(name)) },
                    scope, loggerScope, {}, routes.exactKey, settingsFile,
                    capturedResourceRoot?.toAbsolutePath()?.normalize()
                        ?: requireNotNull(environment.contextRoot).resolveSibling("plugin-resources")
                            .resolve(plugin.feature.groupId).resolve(plugin.feature.artifactId).toAbsolutePath().normalize(),
                    capturedContextId ?: java.util.UUID.randomUUID().toString(),
                    origin,
                    routes.configuration,
                )
            } catch (error: Throwable) {
                runCatching(scope::close).onFailure(error::addSuppressed)
                runCatching(loggerScope::close).onFailure(error::addSuppressed)
                throw error
            }
        }
    }

    private val configurationText = configuration.toString()
    override val configuration: kotlinx.serialization.json.JsonObject
        get() = kotlinx.serialization.json.Json.parseToJsonElement(configurationText) as kotlinx.serialization.json.JsonObject
    private var closed = false
    override val extensions: ExtensionArea = CapturedExtensions(this, object : ExtensionArea {
        override fun <T : Any> extensions(point: org.lsposed.lsprivilege.plugin.api.ExtensionPointName<T>): List<T> {
            scope.requireOpen()
            return extensionDelegate.extensions(point)
        }
    })
    private val resourceLibraryDelegate: ResourceLibrary by lazy {
        resourceLibraryProvider().also { (it as? FileResourceLibrary)?.bindContainerContext(this) }
    }
    private val resourceLibraryView: ResourceLibrary by lazy {
        CapturedResource(this, ScopedResourceLibrary(
            resourceLibraryDelegate,
            extensionDelegate,
            scope,
        ) { typeId, error ->
            runCatching {
                loggerProvider("resource-hooks").warn(
                    "RESOURCE_AFTER_COMMIT_FAILED type={} detail={}",
                    typeId,
                    error.message ?: error::class.java.name,
                )
            }
        })
    }
    override val resourceLibrary: ResourceLibrary
        get() {
            scope.requireOpen()
            return resourceLibraryView
        }
    private val artifactStoreDelegate: ArtifactStore by lazy(artifactStoreProvider)
    private val artifactStoreView: ArtifactStore by lazy { CapturedArtifacts(this, ScopedArtifactStore(artifactStoreDelegate, scope)) }
    override val artifacts: ArtifactStore
        get() {
            scope.requireOpen()
            return artifactStoreView
        }

    internal val containerServicePaths: ContainerContextServicePaths
        get() = ContainerContextServicePaths(
            containerSettingsFile,
            (storageDelegate as PluginStorageImpl).containerRoots(),
            containerResourceRoot,
        )

    override fun logger(name: String): Logger {
        scope.requireOpen()
        require(name.isNotBlank()) { "logger name must not be blank" }
        return CapturedLogger(this, loggerProvider(name), name)
    }

    fun stopAccepting() = scope.stopAccepting()

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        scope.stopAccepting()
        val failures = ArrayList<Throwable>()
        closeInto(scope, failures)
        closeInto(loggerScope, failures)
        onClose(this)
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("plugin context failed to close", failures)
        }
    }
}

private class ScopedResourceLibrary(
    private val delegate: ResourceLibrary,
    private val extensions: ExtensionArea,
    private val scope: PluginContextScope,
    private val reportAfterCommitFailure: (String, Throwable) -> Unit,
) : HostManagedResourceLibrary, HostResourceExportSnapshots {
    internal fun storageAuthority(): FileResourceLibrary = resourceStorageAuthority(delegate)
    override suspend fun <T : Any> capture(
        requested: kotlin.reflect.KType, key: Any?, source: org.lsposed.lsprivilege.plugin.api.ResourceSourceRef?,
        readers: List<ResourceReaderCandidate>, exact: ResourceRef<*>?,
    ): ResourceReadResult<org.lsposed.lsprivilege.plugin.api.ResourceSnapshot<T>> {
        scope.requireOpen()
        val host = delegate as? HostManagedResourceLibrary
            ?: return ResourceReadResult.ReadFailed(source, "Resource library has no Host capture support")
        val candidates = if (source != null || exact != null) emptyList() else
            (extensions as? ResourceReaderExtensionArea)?.resourceReaders().orEmpty()
        return host.capture(requested, key, source, candidates, exact)
    }

    override suspend fun <T : Any> read(requested: kotlin.reflect.KType, key: Any?, source: org.lsposed.lsprivilege.plugin.api.ResourceSourceRef?): ResourceReadResult<T> =
        materializeResourceRead(capture(requested, key, source, emptyList()))

    override suspend fun <T : Any> read(requested: kotlin.reflect.KType, ref: ResourceRef<*>): ResourceReadResult<T> =
        materializeResourceRead(capture(requested, Unit, null, emptyList(), ref))

    override suspend fun <T : Any> snapshot(requested: kotlin.reflect.KType, key: Any?, source: org.lsposed.lsprivilege.plugin.api.ResourceSourceRef?): ResourceReadResult<org.lsposed.lsprivilege.plugin.api.ResourceSnapshot<T>> =
        capture(requested, key, source, emptyList())

    override suspend fun <T : Any> snapshot(requested: kotlin.reflect.KType, ref: ResourceRef<*>): ResourceReadResult<org.lsposed.lsprivilege.plugin.api.ResourceSnapshot<T>> =
        capture(requested, Unit, null, emptyList(), ref)

    override suspend fun <T : Any> query(type: ResourceType<T>): List<ResourceRecord<T>> {
        scope.requireOpen()
        return delegate.query(type).also { scope.requireOpen() }
    }

    override suspend fun <T : Any> create(
        type: ResourceType<T>,
        request: ResourceCreateRequest<T>,
    ): ResourceMutationResult<T> = createFromHost(
        type,
        request.value,
        request.contract ?: type.defaultContract,
        ResourceOrigin.UserCreated,
        request.mediaType,
        request.display,
    )

    override suspend fun <T : Any> createFromHost(
        type: ResourceType<T>,
        value: T,
        contract: ResourceContractId,
        origin: ResourceOrigin,
        mediaType: String,
        display: ResourceDisplayMetadata,
    ): ResourceMutationResult<T> {
        scope.requireOpen()
        if (contract !in type.acceptedContracts) return ResourceMutationResult.UnsupportedContract(contract)
        val resolved = resolve(type, contract)
        val processedValue = when (val hook = resolved.hooks?.beforeCommit(
            ResourceCommitRequest(type, value, null, origin),
        )) {
            null -> value
            is ResourceHookResult.Accept -> hook.value
            is ResourceHookResult.Reject -> return ResourceMutationResult.ValidationFailed(hook.code)
        }
        if (resolved.matcher?.matches(processedValue) == false) {
            return ResourceMutationResult.ValidationFailed("RESOURCE_MATCH_REJECTED")
        }
        val hostDelegate = delegate as? HostManagedResourceLibrary
            ?: return ResourceMutationResult.ValidationFailed("RESOURCE_LIBRARY_NOT_HOST_OWNED")
        return hostDelegate.createFromHost(
            resolved.type,
            processedValue,
            contract,
            origin,
            mediaType,
            display,
        ).also { result ->
            scope.requireOpen()
            (result as? ResourceMutationResult.Committed)?.record?.let { record ->
                runCatching { resolved.hooks?.afterCommit(record) }.onFailure { error ->
                    reportAfterCommitFailure(type.id, error)
                }
            }
        }
    }

    override suspend fun <T : Any> update(
        type: ResourceType<T>,
        request: ResourceUpdateRequest<T>,
    ): ResourceMutationResult<T> {
        scope.requireOpen()
        if (request.ref.contract !in type.acceptedContracts) {
            return ResourceMutationResult.UnsupportedContract(request.ref.contract)
        }
        val resolved = resolve(type, request.ref.contract)
        val previous = delegate.query(resolved.type).singleOrNull { it.ref.id == request.ref.id }
        val value = when (val hook = resolved.hooks?.beforeCommit(
            ResourceCommitRequest(type, request.value, previous, previous?.origin ?: ResourceOrigin.UserCreated),
        )) {
            null -> request.value
            is ResourceHookResult.Accept -> hook.value
            is ResourceHookResult.Reject -> return ResourceMutationResult.ValidationFailed(hook.code)
        }
        if (resolved.matcher?.matches(value) == false) {
            return ResourceMutationResult.ValidationFailed("RESOURCE_MATCH_REJECTED")
        }
        return delegate.update(resolved.type, request.copy(value = value)).also { result ->
            scope.requireOpen()
            (result as? ResourceMutationResult.Committed)?.record?.let { record ->
                runCatching { resolved.hooks?.afterCommit(record) }.onFailure { error ->
                    reportAfterCommitFailure(type.id, error)
                }
            }
        }
    }

    override suspend fun <T : Any> importEncodedFromHost(
        type: ResourceType<T>,
        request: HostResourceEncodedImportRequest,
        importBindings: ResourceBindingResolver?,
    ): ResourceMutationResult<T> {
        scope.requireOpen()
        val hostDelegate = delegate as? HostManagedResourceLibrary
            ?: return ResourceMutationResult.ValidationFailed("RESOURCE_LIBRARY_NOT_HOST_OWNED")
        val resolver = object : ResourceBindingResolver {
            override fun <V : Any> resolve(
                type: ResourceType<V>,
                contract: ResourceContractId,
            ): ResolvedResourceBindings<V> {
                scope.requireOpen()
                val resolved = this@ScopedResourceLibrary.resolve(type, contract)
                val hooks = resolved.hooks?.let { delegateHooks ->
                    object : ResourceCrudHooks<V> {
                        override fun beforeCommit(request: ResourceCommitRequest<V>) = delegateHooks.beforeCommit(request)
                        override fun afterCommit(record: ResourceRecord<V>) {
                            runCatching { delegateHooks.afterCommit(record) }.onFailure {
                                reportAfterCommitFailure(type.id, it)
                            }
                        }
                    }
                }
                return ResolvedResourceBindings(contract, requireNotNull(resolved.type.codec), resolved.matcher, hooks)
            }
        }
        return hostDelegate.importEncodedFromHost(type, request, resolver).also { scope.requireOpen() }
    }

    override suspend fun <T : Any> read(
        type: ResourceType<T>,
        ref: ResourceRef<T>,
        expectedRevision: Long,
    ): ResourceReadResult<T> {
        scope.requireOpen()
        if (ref.contract !in type.acceptedContracts) {
            return ResourceReadResult.UnsupportedContract(ref.id, ref.contract)
        }
        return delegate.read(resolve(type, ref.contract).type, ref, expectedRevision).also { scope.requireOpen() }
    }

    override suspend fun delete(ref: ResourceRef<*>, expectedRevision: Long): ResourceDeleteResult {
        scope.requireOpen()
        return delegate.delete(ref, expectedRevision).also { scope.requireOpen() }
    }

    override suspend fun <T : Any> copyAndUpdate(
        type: ResourceType<T>,
        source: ResourceRef<T>,
        value: T,
        display: ResourceDisplayMetadata?,
    ): ResourceMutationResult<T> {
        scope.requireOpen()
        if (source.contract !in type.acceptedContracts) {
            return ResourceMutationResult.UnsupportedContract(source.contract)
        }
        val resolved = resolve(type, source.contract)
        val previous = delegate.query(resolved.type).singleOrNull { it.ref == source }
            ?: return ResourceMutationResult.Missing(source.id)
        val normalized = when (val hook = resolved.hooks?.beforeCommit(
            ResourceCommitRequest(type, value, previous, ResourceOrigin.Derived(source, null)),
        )) {
            null -> value
            is ResourceHookResult.Accept -> hook.value
            is ResourceHookResult.Reject -> return ResourceMutationResult.ValidationFailed(hook.code)
        }
        if (resolved.matcher?.matches(normalized) == false) {
            return ResourceMutationResult.ValidationFailed("RESOURCE_MATCH_REJECTED")
        }
        return delegate.copyAndUpdate(resolved.type, source, normalized, display).also { result ->
            scope.requireOpen()
            (result as? ResourceMutationResult.Committed)?.record?.let { record ->
                runCatching { resolved.hooks?.afterCommit(record) }.onFailure { error ->
                    reportAfterCommitFailure(type.id, error)
                }
            }
        }
    }

    override suspend fun freeze(ref: ResourceRef<*>): org.lsposed.lsprivilege.plugin.api.FrozenResourceSnapshot {
        scope.requireOpen()
        return delegate.freeze(ref).also { scope.requireOpen() }
    }

    override suspend fun freezeForExport(
        ref: ResourceRef<*>,
        suggestedName: String,
        view: org.lsposed.lsprivilege.plugin.api.ResourceExportView,
    ): FrozenExportSource.Resource {
        scope.requireOpen()
        val owner = delegate as? HostResourceExportSnapshots
            ?: error("resource library does not expose Host-owned export snapshots")
        val snapshot = owner.freezeForExport(ref, suggestedName, view)
        try {
            scope.requireOpen()
        } catch (error: Throwable) {
            runCatching(snapshot::close).onFailure(error::addSuppressed)
            throw error
        }
        return snapshot
    }

    private fun <T : Any> resolve(
        type: ResourceType<T>,
        contract: ResourceContractId,
    ): ScopedResourceBindings<T> {
        require(contract in type.acceptedContracts) { "resource type ${type.id} does not accept $contract" }
        val codec = type.codecPoint?.let { point ->
            single(
                "${point.name}[$contract]",
                (extensions as? ContractAwareExtensionArea
                    ?: error("resource codec static admission is unavailable"))
                    .resourceCodecs(point, contract),
            )
        } ?: requireNotNull(type.codec) { "resource type ${type.id} has no codec" }.also {
            require(contract in it.supportedContracts ||
                (it.supportedContracts.isEmpty() && contract == type.defaultContract)
            ) { "resource codec does not support $contract" }
        }
        val matcher = type.matcherPoint?.let { point -> optionalSingle(point.name, extensions.extensions(point)) }
        val hooks = type.hooksPoint?.let { point -> optionalSingle(point.name, extensions.extensions(point)) }
        return ScopedResourceBindings(
            type.copy(codec = codec, codecPoint = null, matcherPoint = null, hooksPoint = null),
            matcher,
            hooks,
        )
    }

    private fun <T : Any> single(point: String, values: List<T>): T =
        values.singleOrNull() ?: error("resource binding for $point must resolve exactly one contribution")

    private fun <T : Any> optionalSingle(point: String, values: List<T>): T? {
        require(values.size <= 1) { "resource binding conflict for $point" }
        return values.singleOrNull()
    }
}

private data class ScopedResourceBindings<T : Any>(
    val type: ResourceType<T>,
    val matcher: ResourceMatcher<T>?,
    val hooks: ResourceCrudHooks<T>?,
)

private class ScopedArtifactStore(
    private val delegate: ArtifactStore,
    private val scope: PluginContextScope,
) : ArtifactStore {
    override fun observe(kind: String): kotlinx.coroutines.flow.Flow<List<ArtifactRecord>> {
        scope.requireOpen()
        return delegate.observe(kind)
            .onStart { scope.requireOpen() }
            .onEach { scope.requireOpen() }
    }

    override suspend fun ingest(
        kind: String,
        displayName: String,
        mediaType: String,
        payload: ReadablePayload,
    ): ArtifactIngestResult {
        scope.requireOpen()
        return delegate.ingest(kind, displayName, mediaType, payload).also { scope.requireOpen() }
    }

    override suspend fun open(ref: ArtifactRef): ArtifactReader {
        scope.requireOpen()
        return delegate.open(ref).also { scope.own(it) }
    }

    override suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot {
        scope.requireOpen()
        return delegate.snapshot(ref).also { scope.own(it) }
    }

    override suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult {
        scope.requireOpen()
        return delegate.delete(ref).also { scope.requireOpen() }
    }

    override suspend fun pin(ref: ArtifactRef, pinned: Boolean): ArtifactPinResult {
        scope.requireOpen()
        return delegate.pin(ref, pinned).also { scope.requireOpen() }
    }
}

internal fun resourceStorageAuthority(library: ResourceLibrary): FileResourceLibrary = when (library) {
    is FileResourceLibrary -> library
    is ScopedResourceLibrary -> library.storageAuthority()
    is CapturedResource -> resourceStorageAuthority(library.delegate)
    else -> error("Resource service does not have a Host storage authority")
}
