package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.Exporter
import org.lsposed.lsprivilege.plugin.core.*
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import androidx.room3.withWriteTransaction
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.coroutines.runBlocking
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
    private val databaseHandle: DataDatabaseHandle
    private val database: DataDatabase
    private val artifactDao: ArtifactDao
    private val objectStore: HostObjectStore
    private val packageArtifacts = LinkedHashMap<String, Pair<Path, Any>>()
    private val dataFailures = ArrayList<PluginFailure>()
    private var state = DataRuntimeState.OPEN
    private var activeOperations = 0
    private var activePayloadLeases = 0
    private val dataOperationOwner = object : PluginDataOperationOwner {
        override suspend fun <T> use(block: suspend () -> T): T = suspendOperation(block)
    }

    val artifacts: ArtifactStore
    private val resourceImports: ResourceImportCoordinator
    val imports: ArtifactImportCoordinator
        get() {
            val runtime = runtimeReference.get()
            return ArtifactImportCoordinator(io, dataOperationOwner, { runtime?.owns(it) == true }) { request ->
                ArtifactManagerImpl(request.importer?.module?.plugin?.release?.let { PluginCoordinate(it.authorPackage, it.groupPackage, it.id) }, "import", request.importer)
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
        rejectLegacyData(root.resolve("catalog/commits"))
        rejectLegacyData(root.resolve("quarantine"))
        rejectLegacyData(root.resolve("objects/artifact"))
        rejectLegacyData(root.resolve("object-store/ledgers"))
        rejectLegacyData(root.resolve("object-store/deletions"))
        createNoFollowDirectories(root, Paths.get("catalog"))
        databaseHandle = DataDatabaseHandle.acquire(root.resolve("catalog/artifacts.db"))
        database = databaseHandle.database
        objectStore = try { HostObjectStore(root.resolve("object-store"), databaseHandle) } catch (error: Throwable) {
            runCatching(databaseHandle::release).onFailure(error::addSuppressed)
            throw error
        }
        artifactDao = database.artifacts()
        try {
            runBlocking {
                database.withWriteTransaction { database.resources().releasePreviousProcess(DataDatabaseLifetime.process) }
                collectDataContents(database, objectStore, recoverPreparing = true)
            }
        } catch (error: Throwable) {
            runCatching(databaseHandle::release).onFailure(error::addSuppressed)
            throw error
        }
        val retainedDatabase = databaseHandle
        DataDatabaseLifetime.attach(this) { retainedDatabase.release() }
        artifacts = ArtifactManagerImpl(null, "created", null)
        resourceImports = ResourceImportCoordinator(root.resolve("resource-imports"))
        projectPackagedArtifacts(runtimeOwner.input.features.filter {
            it.installation in runtimeOwner.input.eligibleFeatures
        }.flatMap { feature ->
            feature.bundles.flatMap bundleArtifacts@{ bundle ->
                val state = bundle.declarationState as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available
                    ?: return@bundleArtifacts emptyList()
                val module = projectModuleIdentity(projectIdentity(feature.installation.featureId),
                    bundle.id)
                state.data.artifacts.map { artifact ->
                    PackagedArtifact(PluginResourceRef(module, artifact.resource), artifact.id, artifact.kind,
                        artifact.displayName, artifact.mediaType)
                }
            }
        })

    }

    fun failures(): List<PluginFailure> = synchronized(this) { dataFailures.toList() }

    internal fun artifactsFor(owner: PluginCoordinate): ArtifactStore = ArtifactManagerImpl(owner, "created", null)

    internal suspend fun <T : Any> importResource(
        request: PluginDataImportRequest,
        library: ResourceLibrary,
        type: ResourceType<T>,
        originalName: String?,
        mediaType: String,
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
            StoredArtifact(packageResourceRecordId(contribution.reference.module, contribution.id), contribution.kind,
                dataSha256(path), contribution.displayName, contribution.mediaType,
                "package", originResource = contribution.reference.stored(), payloadSize = Files.size(path),
                ownerAuthorPackage = contribution.reference.module.plugin.release.authorPackage,
                ownerGroupId = contribution.reference.module.plugin.release.groupPackage,
                ownerPluginId = contribution.reference.module.plugin.release.id, retention = "package") to (path to source.retention)
        }
        require(prepared.map { it.first.artifactId }.distinct().size == prepared.size) { "Duplicate packaged Artifact identity" }
        val bindings = runBlocking {
            database.withWriteTransaction {
                val historical = artifactDao.packageRecords().toMutableList()
                buildList {
                    prepared.forEach { (desired, source) ->
                        val logical = desired.artifactId
                        val exact = historical.filter { it.originResource == desired.originResource &&
                            it.kind == desired.kind && it.payloadDigest == desired.payloadDigest &&
                            it.displayName == desired.displayName && it.mediaType == desired.mediaType }
                        val interchangeable = prepared.count { (other, _) -> other.originResource == desired.originResource &&
                            other.kind == desired.kind && other.displayName == desired.displayName && other.mediaType == desired.mediaType } == 1
                        val previous = exact.firstOrNull { it.artifactId == logical || it.artifactId.startsWith("$logical-") }
                            ?: exact.singleOrNull().takeIf { interchangeable }
                        val id = previous?.artifactId ?: if (historical.none { it.artifactId == logical }) logical
                            else "$logical-${java.util.UUID.randomUUID()}"
                        val selected = desired.copy(artifactId = id)
                        if (previous == null) { artifactDao.insert(selected); historical += selected }
                        else require(previous.copy(originResource = selected.originResource) == selected) { "package artifact metadata changed" }
                        exact.forEach { add(it.artifactId to source) }
                        add(id to source)
                    }
                }
            }
        }
        synchronized(this) { bindings.forEach { (id, source) -> packageArtifacts[id] = source } }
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

    private suspend fun artifactRecords(records: List<StoredArtifact>): List<ArtifactRecord> = records
        .map { stored ->
            val available = runCatching {
                if (stored.originKind == "package") {
                    val source = packageArtifactSource(stored)
                    Files.isRegularFile(source.first, LinkOption.NOFOLLOW_LINKS) &&
                        dataSha256(source.first) == stored.payloadDigest
                } else {
                    database.withWriteTransaction {
                        val ref = stored.objectRef()
                        requireDataContent(database, ref)
                        objectStore.open(ref).close()
                    }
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

    private fun retainedArtifactSnapshot(
        stored: StoredArtifact,
        frozenObject: DataContentRetention?,
        frozenPackage: Pair<Path, Any>?,
    ): RuntimeArtifactSnapshot = RuntimeArtifactSnapshot(
        stored,
        opener = {
            acquirePayloadLease()
            try {
                if (frozenPackage != null) {
                    FileArtifactReader(frozenPackage.first, ::releasePayloadLease, frozenPackage.second)
                } else {
                    val input = requireNotNull(frozenObject).payload.open()
                    object : ArtifactReader {
                        override val size = input.size
                        override fun read(buffer: ByteArray, offset: Int, length: Int) = input.read(buffer, offset, length)
                        private var closed = false
                        @Synchronized override fun close() {
                            if (closed) return
                            closed = true
                            try { input.close() } finally { releasePayloadLease() }
                        }
                    }
                }
            } catch (error: Throwable) {
                releasePayloadLease()
                throw error
            }
        },
        release = {
            try { frozenObject?.close() } finally { releasePayloadLease() }
        },
        retain = {
            acquirePayloadLease()
            var copy: DataContentRetention? = null
            try {
                copy = frozenObject?.retain()
                retainedArtifactSnapshot(stored, copy, frozenPackage)
            } catch (failure: Throwable) {
                runCatching { copy?.close() }.onFailure(failure::addSuppressed)
                releasePayloadLease()
                throw failure
            }
        },
    )

    private inner class ArtifactManagerImpl(
        private val scopedOwner: PluginCoordinate?,
        private val ingestOriginKind: String,
        private val ingestOrigin: ExactExtensionRef?,
    ) : ArtifactStore {
        override fun observe(kind: String): Flow<List<ArtifactRecord>> = operation {
            artifactDao.observe(kind).map { records ->
                synchronized(this@PluginDataRuntime) { requireOpen("observe Artifacts") }
                artifactRecords(records)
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
                prepared = prepareDataContent(database, objectStore, ARTIFACT_OBJECT_OWNER, MAX_ARTIFACT_BYTES) { output ->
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
                }
                val stored = database.withWriteTransaction {
                    importContext.ensureActive()
                    StoredArtifact(
                        artifactRecordId(prepared.ref.sha256), kind, prepared.ref.sha256, displayName, mediaType,
                        ingestOriginKind,
                        originExtension = ingestOrigin?.stored(),
                        objectKey = prepared.ref.key,
                        payloadSize = prepared.ref.length,
                        ownerAuthorPackage = scopedOwner?.authorPackage,
                        ownerGroupId = scopedOwner?.groupPackage,
                        ownerPluginId = scopedOwner?.id,
                        retention = "persistent",
                    ).also {
                        publishedRecord = it
                        requireDataContent(database, prepared.ref)
                        artifactDao.insert(it)
                        database.resources().objectState(prepared.ref.key, "READY")
                    }
                }
                prepared.commit()
                ArtifactIngestResult.Committed(stored.artifactRef())
            } catch (error: Throwable) {
                prepared?.deferToRecovery()
                val published = publishedRecord?.let { stored ->
                    try { withContext(NonCancellable) { artifactDao.record(stored.artifactId) == stored } }
                    catch (_: Throwable) {
                        return@suspendOperation ArtifactIngestResult.Failed("ARTIFACT_COMMIT_STATUS_UNKNOWN")
                    }
                } == true
                if (published) return@suspendOperation ArtifactIngestResult.Committed(
                    requireNotNull(publishedRecord).artifactRef(),
                )
                if (error is CancellationException) throw error
                ArtifactIngestResult.Failed("ARTIFACT_INGEST_FAILED")
            }
        }

        override suspend fun open(ref: ArtifactRef): ArtifactReader {
            val snapshot = snapshot(ref)
            return try { snapshot.source.open() } finally { snapshot.close() }
        }

        override suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot = operation {
            acquirePayloadLease()
            var frozenObject: DataContentRetention? = null
            try {
                val stored = database.withWriteTransaction {
                    requireArtifact(ref).also { record ->
                        if (record.originKind != "package") {
                            val (token, lease) = retainDataContent(database, objectStore, record.objectRef())
                            frozenObject = DataContentRetention(databaseHandle, objectStore, token, lease)
                        }
                    }
                }
                val frozenPackage = if (stored.originKind == "package") packageArtifactSource(stored) else null
                retainedArtifactSnapshot(stored, frozenObject, frozenPackage)
            } catch (error: Throwable) {
                runCatching { frozenObject?.close() }.onFailure(error::addSuppressed)
                releasePayloadLease()
                throw error
            }
        }

        override suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult = operation {
            val result = database.withWriteTransaction {
                val stored = artifactDao.record(ref.id) ?: return@withWriteTransaction ArtifactDeleteResult.Missing(ref.id)
                if (stored.deleted) return@withWriteTransaction ArtifactDeleteResult.Missing(ref.id)
                if (stored.kind != ref.kind || stored.payloadDigest != ref.digest) {
                    return@withWriteTransaction ArtifactDeleteResult.Conflict("artifact ref does not match the stored record")
                }
                if (stored.originKind == "package") return@withWriteTransaction ArtifactDeleteResult.Conflict("package artifacts cannot be deleted")
                artifactDao.update(stored.copy(deleted = true))
                ArtifactDeleteResult.Deleted
            }
            runCatching { collectDataContents(database, objectStore) }
            result
        }

        override suspend fun pin(ref: ArtifactRef, pinned: Boolean): ArtifactPinResult = operation {
            database.withWriteTransaction {
                val stored = artifactDao.record(ref.id) ?: return@withWriteTransaction ArtifactPinResult.Missing(ref.id)
                if (stored.deleted) return@withWriteTransaction ArtifactPinResult.Missing(ref.id)
                if (stored.kind != ref.kind || stored.payloadDigest != ref.digest) {
                    return@withWriteTransaction ArtifactPinResult.Conflict("artifact ref does not match the stored record")
                }
                if (stored.originKind == "package") return@withWriteTransaction ArtifactPinResult.Conflict("package artifacts have fixed retention")
                val updated = stored.copy(retention = if (pinned) "pinned" else "persistent")
                artifactDao.update(updated)
                ArtifactPinResult.Updated(updated.toApiRecord(ArtifactAvailability.Available))
            }
        }
    }

    private suspend fun requireArtifact(ref: ArtifactRef): StoredArtifact {
        val stored = requireNotNull(artifactDao.record(ref.id)) { "artifact record is missing" }
        stored.requireRunEligible(ref)
        if (stored.originKind == "package") {
            val source = packageArtifactSource(stored)
            require(Files.isRegularFile(source.first, LinkOption.NOFOLLOW_LINKS) && dataSha256(source.first) == ref.digest) {
                "artifact payload is unavailable or corrupt"
            }
        } else requireDataContent(database, stored.objectRef())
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

internal class RuntimeArtifactSnapshot(
    record: StoredArtifact,
    private val opener: () -> ArtifactReader,
    private val release: () -> Unit,
    private val retain: () -> RuntimeArtifactSnapshot,
) : ArtifactSnapshot {
    override val ref = record.artifactRef()
    override val mediaType = record.mediaType
    override val size = record.payloadSize
    override val digest = record.payloadDigest
    private val cleanup = DataDatabaseLifetime.attach(this, release)
    private var closed = false
    override val source: ContainerFrozenPayload = object : ContainerFrozenPayload {
        override val length get() = size
        override val digest get() = this@RuntimeArtifactSnapshot.digest
        override fun open(): ArtifactReader = synchronized(this@RuntimeArtifactSnapshot) {
            check(!closed) { "artifact snapshot is closed" }
            opener()
        }
        override fun retainForContainer(): ContainerFrozenPayload = this@RuntimeArtifactSnapshot.retainForContainer().source
        override fun close() = this@RuntimeArtifactSnapshot.close()
    }
    @Synchronized
    internal fun retainForContainer(): RuntimeArtifactSnapshot {
        check(!closed) { "artifact snapshot is closed" }
        return retain()
    }
    override fun close() {
        val doRelease = synchronized(this) { if (closed) false else { closed = true; true } }
        if (doRelease) cleanup.close()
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
        module.plugin.storedReleaseKey(), module.storedModuleKey(), contributionId,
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
    if (ownerAuthorPackage == null || ownerGroupId == null || ownerPluginId == null) null else PluginCoordinate(ownerAuthorPackage, ownerGroupId, ownerPluginId)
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
private fun PluginIdentity.stored() = StoredPluginIdentity(storedReleaseKey())
private fun org.lsposed.lsprivilege.plugin.api.ModuleIdentity.stored() = StoredModuleIdentity(plugin.stored(), storedModuleKey())
private fun StoredModuleIdentity.toApi() = moduleIdentityFromStored(
    pluginIdentityFromStored(plugin.feature), artifact)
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
