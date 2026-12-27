package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.core.*
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

data class PluginDataImportRequest(
    val kind: String,
    val importer: ExactExtensionRef?,
    val sourceContract: ResourceContractId? = null,
    val targetContract: ResourceContractId? = null,
    val converter: ExactExtensionRef? = null,
)

data class PluginDataExportRequest(
    val suggestedName: String,
    val mediaType: String,
    val exporter: ExactExtensionRef?,
)

data class PluginDataExportTarget(
    val destinationFact: String,
    val writer: ArtifactWriter,
) {
    init {
        require(destinationFact.isNotBlank() && '\n' !in destinationFact && '\r' !in destinationFact) {
            "export destination fact must be one non-blank line"
        }
    }
}

interface PluginDataIo {
    suspend fun openImport(request: PluginDataImportRequest): ArtifactReader?
    suspend fun openExport(request: PluginDataExportRequest): PluginDataExportTarget?
}

class PluginDataBusyException(message: String) : IllegalStateException(message)

sealed interface PlatformResourceImportResult<out T : Any> {
    data class Completed<T : Any>(val mutation: ResourceMutationResult<T>) : PlatformResourceImportResult<T>
    data object Cancelled : PlatformResourceImportResult<Nothing>
    data class Failed(val code: String) : PlatformResourceImportResult<Nothing>
}

class PluginDataRuntime private constructor(
    runtimeOwner: PluginRuntimeSet,
    private val root: Path,
    private val io: PluginDataIo,
) : AutoCloseable {
    private val runtimeReference = java.lang.ref.WeakReference(runtimeOwner)
    internal val owner: PluginRuntimeSet get() = requireNotNull(runtimeReference.get()) { "Captured contribution runtime is no longer retained" }
    private val catalog: PluginDataCatalog
    private val objectStore: HostObjectStore
    private val packageArtifacts = LinkedHashMap<String, Pair<Path, Any>>()
    private val dataFailures = ArrayList<PluginFailure>()
    private var state = DataRuntimeState.OPEN
    private var activeOperations = 0
    private var activePayloadLeases = 0
    private val publicationLock = Any()
    private val dataOperationOwner = object : PluginDataOperationOwner {
        override suspend fun <T> use(block: suspend () -> T): T = suspendOperation(block)
    }

    val artifacts: ArtifactStore
    private val resourceImports: ResourceImportCoordinator
    val imports: ArtifactImportCoordinator
        get() {
            val runtime = runtimeReference.get()
            return ArtifactImportCoordinator(io, dataOperationOwner, { runtime?.owns(it) == true }) { request ->
                ArtifactManagerImpl(request.importer?.module?.plugin?.feature?.let { PluginCoordinate(it.groupId, it.artifactId) }, "import", request.importer)
            }
        }
    val exports: ExportCoordinator
        get() {
            val runtime = runtimeReference.get()
            return ExportCoordinator(artifacts, io,
                { reference -> requireNotNull(runtime) { "Captured exporter runtime is no longer retained" }
                    .contribution(reference, Exporter::class.java) }, dataOperationOwner)
        }

    init {
        createNoFollowDirectories(root, Paths.get("object-store"))
        objectStore = HostObjectStore(root.resolve("object-store"))
        catalog = PluginDataCatalog(root, ::validateStoredArtifact)
        catalog.recoverObjectsOnce { referenced ->
            objectStore.recover(mapOf(ARTIFACT_OBJECT_OWNER to referenced))
        }
        upgradeLegacyArtifactStorage()
        artifacts = ArtifactManagerImpl(null, "created", null)
        resourceImports = ResourceImportCoordinator(root.resolve("resource-imports"))
        projectPackagedArtifacts(runtimeOwner.input.features.filter {
            it.installation in runtimeOwner.input.eligibleFeatures
        }.flatMap { feature ->
            feature.bundles.flatMap bundleArtifacts@{ bundle ->
                val state = bundle.declarationState as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available
                    ?: return@bundleArtifacts emptyList()
                val module = ModuleIdentity(PluginIdentity(feature.installation.featureId, feature.installation.archiveSha256),
                    bundle.id, bundle.sha256)
                state.data.artifacts.map { artifact ->
                    PackagedArtifact(PluginResourceRef(module, artifact.resource), artifact.id, artifact.kind,
                        artifact.displayName, artifact.mediaType)
                }
            }
        })

    }

    private fun upgradeLegacyArtifactStorage() {
        catalog.legacyArtifacts().forEach { legacy ->
            val path = root.resolve("objects/artifact/${legacy.payloadDigest}.blob")
            requireNoFollowFile(root, path)
            val prepared = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                objectStore.ingest(ARTIFACT_OBJECT_OWNER, input, MAX_ARTIFACT_BYTES, legacy.payloadDigest)
            }
            try {
                catalog.upgradeLegacyArtifact(
                    legacy,
                    legacy.copy(
                        objectKey = prepared.ref.key,
                        payloadSize = prepared.ref.length,
                        retention = "persistent",
                    ),
                )
                prepared.commit()
                Files.deleteIfExists(path)
            } catch (error: Throwable) {
                if (catalog.artifact(legacy.artifactId)?.objectKey == prepared.ref.key) {
                    prepared.deferToRecovery()
                } else {
                    runCatching(prepared::close).onFailure(error::addSuppressed)
                }
                throw error
            }
        }
    }

    fun failures(): List<PluginFailure> = synchronized(this) { dataFailures.toList() }

    internal fun artifactsFor(owner: PluginCoordinate): ArtifactStore = ArtifactManagerImpl(owner, "created", null)

    internal suspend fun <T : Any> importResource(
        request: PluginDataImportRequest,
        library: ResourceLibrary,
        type: ResourceType<T>,
        originalName: String?,
        mediaType: String,
        converterFacts: AdmittedResourceContractFacts.Converter? = null,
        display: ResourceDisplayMetadata = ResourceDisplayMetadata(originalName),
    ): PlatformResourceImportResult<T> = suspendOperation {
        require(request.kind == type.id) { "resource import request kind must equal the ResourceType id" }
        if (library !is HostManagedResourceLibrary) {
            return@suspendOperation PlatformResourceImportResult.Failed("RESOURCE_LIBRARY_NOT_HOST_OWNED")
        }
        if (request.importer != null && !ownsExactContribution(request.importer)) {
            return@suspendOperation PlatformResourceImportResult.Failed("RESOURCE_IMPORTER_NOT_ADMITTED")
        }
        val sourceContract = request.sourceContract
            ?: return@suspendOperation PlatformResourceImportResult.Failed("RESOURCE_SOURCE_CONTRACT_MISSING")
        val targetContract = request.targetContract ?: type.defaultContract
        if ((request.converter == null) != (converterFacts == null)) {
            return@suspendOperation PlatformResourceImportResult.Failed("RESOURCE_CONVERTER_FACTS_MISSING")
        }
        if (converterFacts != null && (converterFacts.sourceContract != sourceContract || converterFacts.targetContract != targetContract)) {
            return@suspendOperation PlatformResourceImportResult.Failed("RESOURCE_CONVERTER_CONTRACT_MISMATCH")
        }
        val converter = try {
            request.converter?.let { owner.contribution(it, ResourceContractConverter::class.java) }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return@suspendOperation PlatformResourceImportResult.Failed("RESOURCE_CONVERTER_NOT_ADMITTED")
        }
        if (converter != null && (converter.sourceContract != sourceContract || converter.targetContract != targetContract)) {
            return@suspendOperation PlatformResourceImportResult.Failed("RESOURCE_CONVERTER_CONTRACT_MISMATCH")
        }
        val source = try {
            io.openImport(request)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Throwable) {
            return@suspendOperation PlatformResourceImportResult.Failed("RESOURCE_IMPORT_SOURCE_OPEN_FAILED")
        } ?: return@suspendOperation PlatformResourceImportResult.Cancelled
        PlatformResourceImportResult.Completed(
            resourceImports.import(
                library = library,
                type = type,
                source = source,
                originalName = originalName,
                mediaType = mediaType,
                importer = request.importer,
                display = display,
                sourceContract = sourceContract,
                targetContract = targetContract,
                converter = converter,
            ),
        )
    }

    private fun ownsExactContribution(ref: ExactExtensionRef): Boolean = owner.owns(ref)

    internal suspend fun freezeRunArtifact(ref: ArtifactRef): ArtifactSnapshot = artifacts.snapshot(ref)

    override fun close() {
        synchronized(this) {
            when (state) {
                DataRuntimeState.CLOSED -> return
                DataRuntimeState.CLOSING -> throw PluginDataBusyException("data runtime close is already in progress")
                DataRuntimeState.OPEN -> Unit
            }
            if (activeOperations != 0 || activePayloadLeases != 0) {
                throw PluginDataBusyException(
                    "data runtime has $activeOperations active operation(s) and $activePayloadLeases active lease(s)",
                )
            }
            state = DataRuntimeState.CLOSING
        }
        runtimeReference.get()?.dataRuntimeClosed(this)
        synchronized(this) { state = DataRuntimeState.CLOSED }
    }

    /** Only explicit admitted inputs publish package records; ordinary opening does not reconcile an absent catalog. */
    private fun projectPackagedArtifacts(contributions: List<PackagedArtifact>) = operation {
        val prepared = contributions.map { contribution ->
            val source = owner.contentFor(contribution.reference.module)
            val resource = source.resources.single { it.id == contribution.reference.resourceId }
            val path = source.root.resolve(resource.path).normalize()
            requireNoFollowFile(source.root, path)
            val id = packageResourceRecordId(contribution.reference.module, contribution.id)
            StoredArtifact(id, contribution.kind, dataSha256(path), contribution.displayName, contribution.mediaType,
                "package", originResource = contribution.reference.stored(), payloadSize = Files.size(path),
                ownerGroupId = contribution.reference.module.plugin.feature.groupId,
                ownerPluginId = contribution.reference.module.plugin.feature.artifactId, retention = "package") to (path to source.retention)
        }
        require(prepared.map { it.first.artifactId }.distinct().size == prepared.size) { "Duplicate packaged Artifact identity" }
        catalog.reconcilePackageRecords(prepared.map { it.first })
        synchronized(this) { prepared.forEach { (record, path) -> packageArtifacts[record.artifactId] = path } }
        catalog.signalObservers()
    }

    private fun validateStoredArtifact(record: StoredArtifact) {
        if (record.originKind == "package") return
        objectStore.open(record.objectRef()).close()
    }

    private inline fun <T> operation(block: () -> T): T {
        synchronized(this) {
            requireOpen("use data runtime")
            activeOperations++
        }
        try {
            return block()
        } finally {
            synchronized(this) { activeOperations-- }
        }
    }

    private suspend fun <T> suspendOperation(block: suspend () -> T): T {
        synchronized(this) {
            requireOpen("use data runtime")
            activeOperations++
        }
        try {
            return block()
        } finally {
            synchronized(this) { activeOperations-- }
        }
    }

    private fun acquirePayloadLease() = synchronized(this) {
        requireOpen("acquire a data payload lease")
        activePayloadLeases++
    }

    private fun releasePayloadLease() {
        synchronized(this) {
            check(activePayloadLeases > 0) { "data payload lease underflow" }
            activePayloadLeases--
        }
    }

    private fun requireOpen(action: String) {
        check(state == DataRuntimeState.OPEN) { "cannot $action after data runtime close begins" }
    }

    private fun packageArtifactSource(record: StoredArtifact): Pair<Path, Any> = synchronized(this) {
        val source = requireNotNull(packageArtifacts[record.artifactId]) { "package artifact path is unavailable" }
        source
    }

    private fun artifactRecords(kind: String): List<ArtifactRecord> = catalog.artifactSnapshot().values
        .filter { !it.deleted && it.kind == kind }
        .map { stored ->
            val available = runCatching {
                if (stored.originKind == "package") {
                    val source = packageArtifactSource(stored)
                    Files.isRegularFile(source.first, LinkOption.NOFOLLOW_LINKS) &&
                        dataSha256(source.first) == stored.payloadDigest
                } else {
                    objectStore.open(stored.objectRef()).close()
                    true
                }
            }.getOrDefault(false)
            ArtifactRecord(
                stored.artifactRef(), stored.artifactOrigin(), stored.displayName, stored.mediaType,
                stored.payloadSize, stored.ownerCoordinate(), stored.retentionApi(),
                if (available) ArtifactAvailability.Available
                else ArtifactAvailability.Unavailable("payload unavailable or corrupt"),
            )
        }

    private inner class ArtifactManagerImpl(
        private val scopedOwner: PluginCoordinate?,
        private val ingestOriginKind: String,
        private val ingestOrigin: ExactExtensionRef?,
    ) : ArtifactStore {
        override fun observe(kind: String): Flow<List<ArtifactRecord>> = operation {
            catalog.generations().map {
                synchronized(this@PluginDataRuntime) { requireOpen("observe Artifacts") }
                artifactRecords(kind)
            }.distinctUntilChanged()
        }

        override suspend fun ingest(
            kind: String,
            displayName: String,
            mediaType: String,
            payload: ReadablePayload,
        ): ArtifactIngestResult = suspendOperation {
            require(kind.isNotBlank() && displayName.isNotBlank() && mediaType.isNotBlank()) {
                "artifact ingest metadata must not be blank"
            }
            val importContext = currentCoroutineContext()
            var prepared: PreparedHostObject? = null
            var publishedRecord: StoredArtifact? = null
            try {
                importContext.ensureActive()
                prepared = objectStore.begin(ARTIFACT_OBJECT_OWNER, MAX_ARTIFACT_BYTES).use { output ->
                    payload.open().use { input ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            importContext.ensureActive()
                            val count = input.read(buffer, 0, buffer.size)
                            importContext.ensureActive()
                            if (count < 0) break
                            output.write(buffer, 0, count)
                        }
                    }
                    output.finish()
                }
                val stored = synchronized(publicationLock) {
                    importContext.ensureActive()
                    StoredArtifact(
                        artifactRecordId(prepared.ref.sha256), kind, prepared.ref.sha256, displayName, mediaType,
                        ingestOriginKind,
                        originExtension = ingestOrigin?.stored(),
                        objectKey = prepared.ref.key,
                        payloadSize = prepared.ref.length,
                        ownerGroupId = scopedOwner?.groupId,
                        ownerPluginId = scopedOwner?.pluginId,
                        retention = "persistent",
                    ).also {
                        publishedRecord = it
                        catalog.createArtifact(it)
                    }
                }
                prepared.commit()
                ArtifactIngestResult.Committed(stored.artifactRef())
            } catch (error: Throwable) {
                val published = publishedRecord?.let { stored -> catalog.artifact(stored.artifactId) == stored } == true
                if (published) prepared?.deferToRecovery()
                else prepared?.let { runCatching(it::close).onFailure(error::addSuppressed) }
                if (published) return@suspendOperation ArtifactIngestResult.Committed(
                    requireNotNull(publishedRecord).artifactRef(),
                )
                if (error is CancellationException) throw error
                ArtifactIngestResult.Failed("ARTIFACT_INGEST_FAILED")
            }
        }

        override suspend fun open(ref: ArtifactRef): ArtifactReader = operation {
            val stored = requireArtifact(ref)
            acquirePayloadLease()
            try {
                if (stored.originKind == "package") {
                    val source = packageArtifactSource(stored)
                    FileArtifactReader(source.first, ::releasePayloadLease, source.second)
                } else {
                    HostObjectArtifactReader(objectStore.open(stored.objectRef()), ::releasePayloadLease)
                }
            } catch (error: Throwable) {
                releasePayloadLease()
                throw error
            }
        }

        override suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot = operation {
            val stored = requireArtifact(ref)
            acquirePayloadLease()
            try {
                val frozenPackage = if (stored.originKind == "package") packageArtifactSource(stored) else null
                val frozenObject = if (frozenPackage != null) null else objectStore.lease(stored.objectRef())
                RuntimeArtifactSnapshot(
                    stored,
                    opener = {
                        acquirePayloadLease()
                        try {
                            if (frozenPackage != null) {
                                FileArtifactReader(frozenPackage.first, ::releasePayloadLease, frozenPackage.second)
                            } else {
                                HostObjectArtifactReader(requireNotNull(frozenObject).open(), ::releasePayloadLease)
                            }
                        } catch (error: Throwable) {
                            releasePayloadLease()
                            throw error
                        }
                    },
                    release = {
                        try {
                            frozenObject?.close()
                        } finally {
                            releasePayloadLease()
                        }
                    },
                )
            } catch (error: Throwable) {
                releasePayloadLease()
                throw error
            }
        }

        override suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult = operation {
            val stored = catalog.artifact(ref.id) ?: return@operation ArtifactDeleteResult.Missing(ref.id)
            if (stored.deleted) return@operation ArtifactDeleteResult.Missing(ref.id)
            if (stored.kind != ref.kind || stored.payloadDigest != ref.digest) {
                return@operation ArtifactDeleteResult.Conflict("artifact ref does not match the stored record")
            }
            if (stored.originKind == "package") return@operation ArtifactDeleteResult.Conflict("package artifacts cannot be deleted")
            val deletion = objectStore.prepareDeletion(stored.objectRef())
            try {
                catalog.deleteArtifact(stored.artifactId, stored.payloadDigest)
            } catch (error: Throwable) {
                runCatching {
                    if (catalog.artifact(stored.artifactId)?.deleted == true) deletion.commit() else deletion.close()
                }.onFailure(error::addSuppressed)
                throw error
            }
            runCatching { deletion.commit() }
            ArtifactDeleteResult.Deleted
        }

        override suspend fun pin(ref: ArtifactRef, pinned: Boolean): ArtifactPinResult = operation {
            val stored = catalog.artifact(ref.id) ?: return@operation ArtifactPinResult.Missing(ref.id)
            if (stored.deleted) return@operation ArtifactPinResult.Missing(ref.id)
            if (stored.kind != ref.kind || stored.payloadDigest != ref.digest) {
                return@operation ArtifactPinResult.Conflict("artifact ref does not match the stored record")
            }
            if (stored.originKind == "package") {
                return@operation ArtifactPinResult.Conflict("package artifacts have fixed retention")
            }
            val retention = if (pinned) "pinned" else "persistent"
            catalog.updateArtifactRetention(stored.artifactId, stored.payloadDigest, retention)
            val updated = stored.copy(retention = retention)
            val record = updated.toApiRecord(ArtifactAvailability.Available)
            ArtifactPinResult.Updated(record)
        }
    }

    private fun requireArtifact(ref: ArtifactRef): StoredArtifact {
        val stored = requireNotNull(catalog.artifact(ref.id)) { "artifact record is missing" }
        stored.requireRunEligible(ref)
        if (stored.originKind == "package") {
            val source = packageArtifactSource(stored)
            require(Files.isRegularFile(source.first, LinkOption.NOFOLLOW_LINKS) && dataSha256(source.first) == ref.digest) {
                "artifact payload is unavailable or corrupt"
            }
        } else {
            objectStore.open(stored.objectRef()).close()
        }
        return stored
    }

    companion object {
        internal fun open(
            owner: PluginRuntimeSet,
            root: Path,
            io: PluginDataIo,
        ): PluginDataRuntime = PluginDataRuntime(
            owner, root.toAbsolutePath().normalize(), io,
        )
    }
}

private enum class DataRuntimeState { OPEN, CLOSING, CLOSED }

private class FileArtifactReader(
    private val path: Path,
    private val onClose: () -> Unit,
    @field:androidx.annotation.Keep private val retainedMaterial: Any,
) : ArtifactReader {
    private val input = Files.newInputStream(path)
    private var closed = false
    override val size: Long = Files.size(path)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = synchronized(this) {
        check(!closed) { "artifact reader is closed" }
        input.read(buffer, offset, length)
    }
    override fun close() {
        val release = synchronized(this) { if (closed) false else { closed = true; true } }
        if (release) try { input.close() } finally { onClose() }
    }
}

private class HostObjectArtifactReader(
    private val input: HostObjectInput,
    private val onClose: () -> Unit,
) : ArtifactReader {
    private var closed = false
    override val size: Long = input.ref.length

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = synchronized(this) {
        check(!closed) { "artifact reader is closed" }
        input.read(buffer, offset, length)
    }

    override fun close() {
        val release = synchronized(this) { if (closed) false else { closed = true; true } }
        if (release) try { input.close() } finally { onClose() }
    }
}

private class RuntimeArtifactSnapshot(
    record: StoredArtifact,
    private val opener: () -> ArtifactReader,
    private val release: () -> Unit,
) : ArtifactSnapshot {
    override val ref = record.artifactRef()
    override val mediaType = record.mediaType
    override val size = record.payloadSize
    override val digest = record.payloadDigest
    private var closed = false
    override val source = object : ReadablePayload {
        override fun open(): ArtifactReader = synchronized(this@RuntimeArtifactSnapshot) {
            check(!closed) { "artifact snapshot is closed" }
            opener()
        }
    }
    override fun close() {
        val doRelease = synchronized(this) { if (closed) false else { closed = true; true } }
        if (doRelease) release()
    }
}

private fun copy(input: ArtifactReader, output: ArtifactWriter) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer, 0, buffer.size)
        if (count < 0) return
        output.write(buffer, 0, count)
    }
}

private fun artifactRecordId(digest: String) = "usr-${digest.take(16)}-${UUID.randomUUID().toString().replace("-", "").take(12)}"
internal data class PackagedArtifact(
    val reference: PluginResourceRef,
    val id: String,
    val kind: String,
    val displayName: String,
    val mediaType: String,
)

internal fun packageResourceRecordId(module: ModuleIdentity, contributionId: String): String {
    val identity = kotlinx.serialization.json.JsonArray(listOf(
        module.plugin.feature.toString(), module.plugin.archiveSha256, module.artifact.toString(),
        module.contentSha256, contributionId,
    ).map { kotlinx.serialization.json.JsonPrimitive(it) }).toString()
    return "pkg-${dataSha256(identity.encodeToByteArray()).take(32)}"
}

private fun StoredArtifact.artifactRef() = ArtifactRef(artifactId, kind, payloadDigest)
private fun StoredArtifact.objectRef() = HostObjectRef(
    requireNotNull(objectKey) { "artifact object key is missing" },
    payloadSize,
    payloadDigest,
)
private fun StoredArtifact.ownerCoordinate(): PluginCoordinate? =
    if (ownerGroupId == null || ownerPluginId == null) null else PluginCoordinate(ownerGroupId, ownerPluginId)
private fun StoredArtifact.retentionApi(): ArtifactRetention = when (retention) {
    "package" -> ArtifactRetention.PACKAGE
    "persistent" -> ArtifactRetention.PERSISTENT
    "pinned" -> ArtifactRetention.PINNED
    else -> error("unknown artifact retention $retention")
}
private fun StoredArtifact.toApiRecord(availability: ArtifactAvailability) = ArtifactRecord(
    artifactRef(), artifactOrigin(), displayName, mediaType, payloadSize, ownerCoordinate(), retentionApi(), availability,
)
private fun PluginResourceRef.stored() = StoredResourceRef(module.stored(), resourceId)
private fun ExactExtensionRef.stored() = StoredExactRef(module.stored(), extensionPointId, extensionId)
private fun PluginIdentity.stored() = StoredPluginIdentity(feature.toString(), archiveSha256)
private fun org.lsposed.lsprivilege.plugin.api.ModuleIdentity.stored() = StoredModuleIdentity(plugin.stored(), artifact.toString(), contentSha256)
private fun StoredPluginIdentity.toApi() = PluginIdentity(standardId(feature), archiveSha256)
private fun StoredModuleIdentity.toApi() = org.lsposed.lsprivilege.plugin.api.ModuleIdentity(plugin.toApi(), standardId(artifact), contentSha256)
private fun StoredExactRef.toApi() = ExactExtensionRef(module.toApi(), extensionPointId, extensionId)
private fun StoredResourceRef.toApi() = PluginResourceRef(module.toApi(), resourceId)
private fun StoredArtifact.artifactOrigin(): ArtifactOrigin = when (originKind) {
    "package" -> ArtifactOrigin.Package(requireNotNull(originResource).toApi())
    "import" -> ArtifactOrigin.UserImport(originExtension?.toApi())
    "created" -> ArtifactOrigin.UserCreated(originExtension?.toApi())
    else -> error("unknown artifact origin $originKind")
}
private const val ARTIFACT_OBJECT_OWNER = "artifacts"
private const val MAX_ARTIFACT_BYTES = 8L * 1024L * 1024L * 1024L
