package org.lsposed.lsprivilege.plugin.host

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID
import kotlin.reflect.KType
import kotlinx.serialization.json.Json
import org.lsposed.lsprivilege.plugin.api.internal.ResourceDataSchema
import androidx.room3.RoomRawQuery
import androidx.room3.Embedded
import androidx.room3.Entity
import androidx.room3.withWriteTransaction
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.lsposed.lsprivilege.plugin.api.*

internal data class ResolvedResourceBindings<T : Any>(
    val contract: ResourceContractId,
    val codec: ResourceCodec<T>,
    val matcher: ResourceMatcher<T>?,
    val hooks: ResourceCrudHooks<T>?,
)

internal interface ResourceBindingResolver {
    fun <T : Any> resolve(type: ResourceType<T>, contract: ResourceContractId): ResolvedResourceBindings<T>
}

internal interface HostManagedResourceLibrary : ResourceLibrary {
    suspend fun <T : Any> capture(
        requested: KType, key: Any?, source: ResourceSourceRef?,
        readers: List<ResourceReaderCandidate>, exact: ResourceRef<*>? = null,
    ): ResourceReadResult<ResourceSnapshot<T>>

    suspend fun <T : Any> createFromHost(
        type: ResourceType<T>,
        value: T,
        contract: ResourceContractId,
        origin: ResourceOrigin,
        mediaType: String,
        display: ResourceDisplayMetadata,
    ): ResourceMutationResult<T>

    suspend fun <T : Any> importEncodedFromHost(
        type: ResourceType<T>,
        request: HostResourceEncodedImportRequest,
        importBindings: ResourceBindingResolver? = null,
    ): ResourceMutationResult<T>
}

internal data class HostResourceEncodedImportRequest(
    val bytes: ByteArray,
    val sourceContract: ResourceContractId,
    val targetContract: ResourceContractId,
    val converter: ResourceContractConverter?,
    val origin: ResourceOrigin.ExternalImport,
    val display: ResourceDisplayMetadata,
)

private object DefaultResourceBindingResolver : ResourceBindingResolver {
    override fun <T : Any> resolve(
        type: ResourceType<T>,
        contract: ResourceContractId,
    ): ResolvedResourceBindings<T> =
        ResolvedResourceBindings(
            contract,
            requireNotNull(type.codec) { "resource type ${type.id} has no codec" }.also { codec ->
                require(contract in type.acceptedContracts && codec.supports(type, contract)) {
                    "resource contract $contract is unsupported for type ${type.id}"
                }
            },
            null,
            null,
        )
}

/** Group-scoped revisions and retention live in Room; immutable content stays in the shared file layer. */
internal class FileResourceLibrary(
    root: Path,
    private val owner: PluginCoordinate,
    private val bindings: ResourceBindingResolver = DefaultResourceBindingResolver,
    private val remoteStorage: (suspend (String, List<Any?>) -> Any?)? = null,
) : HostManagedResourceLibrary, HostResourceExportSnapshots, CapturedContextService {
    private var capturedContext: ScopedPluginContext? = null
    override val containerContext get() = checkNotNull(capturedContext) { "Resource authority has no captured Context" }
    override val containerServiceKind = "resourceAuthority"
    internal fun bindContainerContext(context: ScopedPluginContext) {
        check(capturedContext == null || capturedContext === context) { "Resource authority belongs to another Context" }
        capturedContext = context
    }
    private val base = root.toAbsolutePath().normalize()
    private val catalogDirectory = base.resolve("catalog")
    private val packageView = LinkedHashMap<String, DataContentRetention>()
    private data class LocalStore(val databaseHandle: DataDatabaseHandle, val objects: HostObjectStore) {
        val database get() = databaseHandle.database
        val dao get() = database.resources()
    }
    private val localStore = lazy {
        check(remoteStorage == null) { "Worker Resource must use its captured Host storage authority" }

        createNoFollowDirectories(requireNotNull(base.parent), Paths.get(base.fileName.toString()))
        createNoFollowDirectories(base, Paths.get("catalog"))
        val legacy = catalogDirectory.resolve("resources.json")
        require(Files.notExists(legacy, LinkOption.NOFOLLOW_LINKS) ||
            (Files.isRegularFile(legacy, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(legacy) && Files.size(legacy) == 0L)
        ) { "legacy resource JSON catalog is present; its data requires explicit user handling before opening Room storage" }
        val databaseHandle = DataDatabaseHandle.acquire(catalogDirectory.resolve("resources.db"))
        val database = databaseHandle.database
        val objects = try { HostObjectStore(base.resolve("object-store"), databaseHandle) } catch (error: Throwable) {
            runCatching(databaseHandle::release).onFailure(error::addSuppressed)
            throw error
        }
        val dao = database.resources()
        try {
            runBlocking {
                database.withWriteTransaction {
                    dao.initialize(ResourceAuthorityRow(ownerGroup = owner.groupId, ownerPlugin = owner.pluginId))
                    val authority = dao.authority()
                    require(authority.ownerGroup == owner.groupId && authority.ownerPlugin == owner.pluginId) {
                        "resource library root is already owned by another plugin"
                    }
                    // HostObjectStore's authority lock excludes another process using this physical store.
                    dao.releasePreviousProcess(DataDatabaseLifetime.process)
                }
                collectDataContents(database, objects, recoverPreparing = true)
            }
        } catch (error: Throwable) {
            runCatching(databaseHandle::release).onFailure(error::addSuppressed)
            throw error
        }
        val handle = databaseHandle
        DataDatabaseLifetime.attach(this) { handle.release() }

        LocalStore(databaseHandle, objects)
    }
    private val databaseHandle get() = localStore.value.databaseHandle
    private val database get() = localStore.value.database
    private val objects get() = localStore.value.objects
    private val dao get() = localStore.value.dao
    init { if (remoteStorage == null) localStore.value }

    @Suppress("UNCHECKED_CAST")
    private suspend fun <T> storage(operation: String, vararg arguments: Any?): T =
        (remoteStorage?.invoke(operation, arguments.toList()) ?: if (remoteStorage == null)
            storageRequest(operation, arguments.toList()) else null) as T

    /** Only storage facts cross this boundary; no plugin Class, codec, reader or hook is accepted. */
    @Suppress("UNCHECKED_CAST")
    internal suspend fun storageRequest(operation: String, args: List<Any?>): Any? = when (operation) {
        "query" -> dao.query(args[0] as String, args[1] as List<String>).filter(::visible)
        "current" -> dao.currentRecord(args[0] as String, args[1] as String)?.takeIf(::visible)
        "exact" -> dao.exactRecord(args[0] as String, args[1] as Long, args[2] as String)?.takeIf(::visible)
        "delete" -> delete(args[0] as ResourceRef<*>, args[1] as Long)
        "freeze" -> freeze(args[0] as ResourceRef<*>)
        "documents" -> database.withWriteTransaction {
            val exact = args[0] as ResourceRef<*>?
            val typeId = args[1] as String?
            val documents = if (exact == null) dao.documentCandidates(null).filter { typeId == null || it.record.typeId == typeId }
                else listOfNotNull(dao.exactDocument(exact.id, exact.revision, exact.typeId))
                    .filter { it.record.contractId == exact.contract.value }
            documents.filter { visible(it.record) }.map { document ->
                StoredProjectedDocument(document.record, document.schemaJson,
                    if (ResourceDataMapping().coverage(Json.decodeFromString<ResourceDataSchema>(document.schemaJson),
                        Json.decodeFromString<ResourceDataSchema>(args[3] as String)).isNotEmpty()) "" else requireNotNull(dao.projectDocument(RoomRawQuery(
                        "SELECT ${args[2] as String} FROM resource_documents d WHERE d.id = ? AND d.revision = ? AND d.typeId = ?",
                    ) { statement ->
                        statement.bindText(1, document.record.id)
                        statement.bindLong(2, document.record.revision)
                        statement.bindText(3, document.record.typeId)
                    })))
            }
        }
        "publish" -> publishDocument(args[0] as String, args[1] as ResourceContractId,
            args[2] as String, args[3] as Long, args[4] as ByteArray, args[5] as ResourceOrigin,
            args[6] as String, args[7] as ResourceDisplayMetadata, args[8] as ResourceDocumentRow,
            args[9] as StoredResourceRecord?, args[10] as StoredResourceRecord?, args[11] as ByteArray?,
            args[12] as ResourceContractId?)
        else -> error("Unknown Resource storage operation: $operation")
    }

    internal suspend fun captureContainerReference(ref: ResourceRef<*>): ContainerResourceRevision? = database.withWriteTransaction {
        val record = dao.exactRecord(ref.id, ref.revision, ref.typeId)
            ?.takeIf { visible(it) && it.contractId == ref.contract.value } ?: return@withWriteTransaction null
        val document = dao.exactDocument(ref.id, ref.revision, ref.typeId) ?: error("Resource document is missing")
        val body = requireNotNull(dao.projectDocument(RoomRawQuery(
            "SELECT bodyJson FROM resource_documents WHERE id = ? AND revision = ? AND typeId = ?",
        ) { statement -> statement.bindText(1, ref.id); statement.bindLong(2, ref.revision); statement.bindText(3, ref.typeId) }))
        val bytes = objects.open(record.objectRef()).use { it.readBytes() }
        ContainerResourceRevision(record, document.schemaJson, body, FrozenResourceSnapshot(ref, bytes, record.digest, record.mediaType))
    }

    internal suspend fun projectContainerReference(value: ContainerResourceRevision, projection: String, requestedSchema: String): StoredProjectedDocument {
        val covered = ResourceDataMapping().coverage(Json.decodeFromString<ResourceDataSchema>(value.schema),
            Json.decodeFromString<ResourceDataSchema>(requestedSchema)).isEmpty()
        val logical = if (!covered) "" else requireNotNull(dao.projectDocument(RoomRawQuery(
            "SELECT $projection FROM (SELECT ? AS bodyJson) d",
        ) { statement -> statement.bindText(1, value.document) }))
        return StoredProjectedDocument(value.record, value.schema, logical)
    }

    /** A captured view owns files; the immutable logical document survives file reclamation. */
    internal fun projectPackageResource(
        resource: PluginResourceRef, typeId: String, path: Path, mediaType: String,
        contract: ResourceContractId, dataType: KType, displayName: String,
        decode: (ByteArray) -> Any,
    ): ResourceRecord<Any> = runBlocking {
        val id = "pkg-${dataSha256(listOf(resource.module.plugin.feature.toString(),
            resource.module.plugin.archiveSha256, resource.module.artifact.toString(),
            resource.module.contentSha256, resource.resourceId, typeId, contract.value)
            .joinToString(":").encodeToByteArray()).take(32)}"
        fun verify(record: StoredResourceRecord) {
            require(record.origin.toApi() == ResourceOrigin.Package(resource) && record.contractId == contract.value &&
                record.mediaType == mediaType && record.display.displayName == displayName) {
                "package resource identity or metadata changed"
            }
        }
        var held: DataContentRetention? = null
        var prepared: PreparedHostObject? = null
        try {
            val existing = database.withWriteTransaction {
                dao.exactRecord(id, 1, typeId)?.also { record ->
                    verify(record)
                    require(dao.exactDocument(id, 1, typeId) != null) { "package resource has no logical document" }
                    val row = dao.objectRow(record.objectKey)
                    if (row != null && row.state != "DELETING") held = retain(record.objectRef())
                }
            }
            if (held != null) {
                packageView.put(id, requireNotNull(held))?.close()
                return@runBlocking requireNotNull(existing).toApi()
            }
            require(Files.size(path) <= MAX_RESOURCE_BYTES) { "package Resource exceeds content limit" }
            val bytes = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { it.readBytes() }
            val document = if (existing != null) {
                require(existing.length == bytes.size.toLong() && existing.digest == dataSha256(bytes)) {
                    "package bytes differ from the retained immutable revision"
                }
                null
            } else {
                val value = decode(bytes.copyOf())
                val mapping = ResourceDataMapping()
                val schema = mapping.schema(dataType)
                require(schema.gaps.isEmpty()) { schema.gaps.joinToString() }
                ResourceDocumentRow(id, 1, typeId, Json.encodeToString(schema), mapping.encode(value, dataType))
            }
            val content = prepareContent(OBJECT_OWNER, ByteArrayInputStream(bytes), MAX_RESOURCE_BYTES).also { prepared = it }
            var usedPrepared = false
            val published = database.withWriteTransaction<StoredResourceRecord> {
                val current = dao.exactRecord(id, 1, typeId)
                if (current != null) {
                    verify(current)
                    require(current.length == content.ref.length && current.digest == content.ref.sha256 &&
                        dao.exactDocument(id, 1, typeId) != null) { "package resource content changed" }
                    val row = dao.objectRow(current.objectKey)
                    if (row != null && row.state != "DELETING") {
                        held = retain(current.objectRef())
                        return@withWriteTransaction current
                    }
                    requireAvailable(content.ref)
                    check(dao.restorePackageContent(id, typeId, content.ref.key) == 1)
                    dao.objectState(content.ref.key, "READY")
                } else {
                    check(existing == null) { "immutable package metadata disappeared" }
                    val record = StoredResourceRecord(id, 1, typeId, contract.value, owner.groupId, owner.pluginId,
                        StoredResourceOrigin.from(ResourceOrigin.Package(resource)), content.ref.key,
                        content.ref.length, content.ref.sha256, mediaType, StoredResourceDisplay(displayName, null),
                        StoredResourceSource(content.ref.key, content.ref.length, content.ref.sha256, contract.value, mediaType))
                    publishRecord(record)
                    dao.document(requireNotNull(document))
                }
                held = retain(content.ref)
                usedPrepared = true
                requireNotNull(dao.exactRecord(id, 1, typeId))
            }
            if (usedPrepared) finishPrepared(content) else content.close()
            packageView.put(id, requireNotNull(held))?.close()
            published.toApi()
        } catch (error: Throwable) {
            prepared?.deferToRecovery()
            held?.let { runCatching(it::close).onFailure(error::addSuppressed) }
            throw error
        }
    }

    /** Used only when constructing a view fails before it can be handed to a caller. */
    internal fun discardPackageView() {
        val holds = packageView.values.toList()
        packageView.clear()
        var failure: Throwable? = null
        holds.asReversed().forEach { hold ->
            try { hold.close() } catch (error: Throwable) {
                if (failure == null) failure = error else failure!!.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }

    private fun visible(record: StoredResourceRecord): Boolean = record.origin.kind != "package" || record.id in packageView

    override suspend fun <T : Any> query(type: ResourceType<T>): List<ResourceRecord<T>> =
        storage<List<StoredResourceRecord>>("query", type.id, type.acceptedContracts.map { it.value }).map { it.toApi<T>() }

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
        if (contract !in type.acceptedContracts) return ResourceMutationResult.UnsupportedContract(contract)
        val resolved = runCatching { bindings.resolve(type, contract) }.getOrElse {
            return ResourceMutationResult.UnsupportedContract(contract)
        }
        val normalized = normalize(resolved, ResourceCommitRequest(type, value, null, origin))
            ?: return ResourceMutationResult.ValidationFailed("RESOURCE_HOOK_REJECTED")
        if (resolved.matcher?.matches(normalized) == false) {
            return ResourceMutationResult.ValidationFailed("RESOURCE_MATCH_REJECTED")
        }
        val bytes = encode(resolved.codec, contract, normalized)
            ?: return ResourceMutationResult.ValidationFailed("RESOURCE_ENCODE_FAILED")
        return publish(
            type, contract, UUID.randomUUID().toString(), 1, bytes, origin,
            mediaType, display, resolved.hooks, normalized,
        )
    }

    override suspend fun <T : Any> update(
        type: ResourceType<T>,
        request: ResourceUpdateRequest<T>,
    ): ResourceMutationResult<T> {
        if (request.ref.typeId != type.id) return ResourceMutationResult.Missing(request.ref.id)
        if (request.ref.contract !in type.acceptedContracts) {
            return ResourceMutationResult.UnsupportedContract(request.ref.contract)
        }
        val previous = storage<StoredResourceRecord?>("current", request.ref.id, type.id)
            ?: return ResourceMutationResult.Missing(request.ref.id)
        if (ResourceContractId(previous.contractId) != request.ref.contract) {
            return ResourceMutationResult.Missing(request.ref.id)
        }
        if (previous.revision != request.expectedRevision || request.ref.revision != request.expectedRevision) {
            return ResourceMutationResult.Conflict(previous.revision)
        }
        val resolved = runCatching { bindings.resolve(type, request.ref.contract) }.getOrElse {
            return ResourceMutationResult.UnsupportedContract(request.ref.contract)
        }
        val previousApi = previous.toApi<T>()
        val value = normalize(
            resolved,
            ResourceCommitRequest(type, request.value, previousApi, previous.origin.toApi()),
        ) ?: return ResourceMutationResult.ValidationFailed("RESOURCE_HOOK_REJECTED")
        if (resolved.matcher?.matches(value) == false) {
            return ResourceMutationResult.ValidationFailed("RESOURCE_MATCH_REJECTED")
        }
        val bytes = encode(resolved.codec, request.ref.contract, value)
            ?: return ResourceMutationResult.ValidationFailed("RESOURCE_ENCODE_FAILED")
        if (previous.origin.kind == "package") {
            return publish(
                type, request.ref.contract, UUID.randomUUID().toString(), 1, bytes,
                ResourceOrigin.Derived(previousApi.ref, null),
                request.mediaType ?: previous.mediaType,
                request.display ?: previous.display.toApi(),
                resolved.hooks, value,
                inheritedFrom = previous,
            )
        }
        return publish(
            type, request.ref.contract, previous.id, previous.revision + 1, bytes, previous.origin.toApi(),
            request.mediaType ?: previous.mediaType,
            request.display ?: previous.display.toApi(), resolved.hooks, value,
            expectedPrevious = previous, inheritedFrom = previous,
        )
    }

    override suspend fun <T : Any> importEncodedFromHost(
        type: ResourceType<T>,
        request: HostResourceEncodedImportRequest,
        importBindings: ResourceBindingResolver?,
    ): ResourceMutationResult<T> {
        if (request.targetContract !in type.acceptedContracts) {
            return ResourceMutationResult.UnsupportedContract(request.targetContract)
        }
        val originalBytes = request.bytes.copyOf()
        val resolver = importBindings ?: bindings
        val sourceBindings = runCatching {
            resolver.resolve(
                type.copy(acceptedContracts = type.acceptedContracts + request.sourceContract,
                    matcherPoint = null, hooksPoint = null),
                request.sourceContract,
            )
        }.getOrElse { return ResourceMutationResult.UnsupportedContract(request.sourceContract) }
        runCatching { sourceBindings.codec.decode(request.sourceContract, originalBytes.copyOf()) }.getOrElse {
            return ResourceMutationResult.DecodeFailed("RESOURCE_SOURCE_DECODE_FAILED")
        }
        val converted = if (request.sourceContract == request.targetContract) {
            originalBytes.copyOf()
        } else {
            val converter = request.converter
                ?: return ResourceMutationResult.UnsupportedContract(request.sourceContract)
            if (converter.sourceContract != request.sourceContract || converter.targetContract != request.targetContract) {
                return ResourceMutationResult.UnsupportedContract(request.sourceContract)
            }
            runCatching { converter.convert(originalBytes.copyOf()).copyOf() }.getOrElse {
                return ResourceMutationResult.DecodeFailed("RESOURCE_CONVERSION_FAILED")
            }
        }
        val resolved = runCatching { resolver.resolve(type, request.targetContract) }.getOrElse {
            return ResourceMutationResult.UnsupportedContract(request.targetContract)
        }
        val decoded = runCatching { resolved.codec.decode(request.targetContract, converted.copyOf()) }.getOrElse {
            return ResourceMutationResult.DecodeFailed("RESOURCE_DECODE_FAILED")
        }
        val normalized = normalize(resolved, ResourceCommitRequest(type, decoded, null, request.origin))
            ?: return ResourceMutationResult.ValidationFailed("RESOURCE_HOOK_REJECTED")
        if (resolved.matcher?.matches(normalized) == false) {
            return ResourceMutationResult.ValidationFailed("RESOURCE_MATCH_REJECTED")
        }
        val content = if (resolved.hooks == null) converted else
            encode(resolved.codec, request.targetContract, normalized)
                ?: return ResourceMutationResult.ValidationFailed("RESOURCE_ENCODE_FAILED")
        return publish(
            type, request.targetContract, UUID.randomUUID().toString(), 1, content, request.origin,
            request.origin.mediaType, request.display, resolved.hooks, normalized,
            sourceBytes = originalBytes,
            sourceContract = request.sourceContract,
        )
    }

    private class DocumentSource(
        val library: FileResourceLibrary,
        override val record: ResourceRecord<*>,
    ) : ResourceSourceRef {
        override val identity = "host:${library.base}:${record.ref.typeId}"
    }

    override suspend fun <T : Any> read(requested: KType, key: Any?, source: ResourceSourceRef?): ResourceReadResult<T> =
        materializeResourceRead(capture(requested, key, source, emptyList()))

    override suspend fun <T : Any> read(requested: KType, ref: ResourceRef<*>): ResourceReadResult<T> =
        materializeResourceRead(capture(requested, Unit, null, emptyList(), ref))

    override suspend fun <T : Any> snapshot(requested: KType, key: Any?, source: ResourceSourceRef?): ResourceReadResult<ResourceSnapshot<T>> =
        capture(requested, key, source, emptyList())

    override suspend fun <T : Any> snapshot(requested: KType, ref: ResourceRef<*>): ResourceReadResult<ResourceSnapshot<T>> =
        capture(requested, Unit, null, emptyList(), ref)

    override suspend fun <T : Any> capture(
        requested: KType, key: Any?, source: ResourceSourceRef?,
        readers: List<ResourceReaderCandidate>, exact: ResourceRef<*>?,
    ): ResourceReadResult<ResourceSnapshot<T>> {
        if (source is DocumentSource && source.library !== this)
            return source.library.capture(requested, key, source, emptyList(), exact)
        if (source != null && source !is DocumentSource && source !is ResourceReaderCandidate)
            return ResourceReadResult.ReadFailed(source, "Unknown Resource source reference")
        val mapping = ResourceDataMapping()
        val requestedSchema = try {
            require(!requested.isMarkedNullable) { "Resource output must be non-null" }
            mapping.prepare(requested)
            mapping.schema(requested)
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (failure: Exception) { return ResourceReadResult.ProjectionFailed(source, failure.message.orEmpty()) }
        val normalized = try { mapping.normalizeKey(key) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (failure: Exception) { return ResourceReadResult.InvalidKey(listOf(failure.message.orEmpty())) }
        val projection = try { mapping.sqlProjection(requestedSchema, requested, "d.bodyJson") }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: Exception) { return ResourceReadResult.ProjectionFailed(source, error.message.orEmpty()) }
        val available = if (exact != null || source is DocumentSource) emptyList()
            else if (source is ResourceReaderCandidate) listOf(source) else readers
        val coverageProblems = mutableListOf<String>()
        val keyProblems = mutableListOf<String>()
        val selectedReaders = available.filter { candidate ->
            val coverage = mapping.coverage(candidate.facts.value, requestedSchema)
            coverageProblems += coverage
            if (coverage.isNotEmpty()) false else {
                val problems = mapping.keyProblems(normalized, candidate.types.keyType)
                keyProblems += problems
                problems.isEmpty()
            }
        }
        var chosen: ResourceSourceRef? = null
        var logical: String? = null
        val failure: ResourceReadResult<Nothing>? = try {
            run {
                val documents = if (source is ResourceReaderCandidate) emptyList() else
                    storage<List<StoredProjectedDocument>>("documents", exact,
                        (source as? DocumentSource)?.record?.ref?.typeId, projection, Json.encodeToString(requestedSchema))
                var coveredHost = false
                val hosts = documents.filter { document ->
                    val coverage = mapping.coverage(Json.decodeFromString<ResourceDataSchema>(document.schemaJson), requestedSchema)
                    coverageProblems += coverage
                    if (coverage.isNotEmpty()) false else {
                        coveredHost = true
                        when {
                            exact != null || normalized === Unit -> true
                            normalized is String -> document.record.id == normalized
                            else -> { keyProblems += "Host documents require Unit or a String record id"; false }
                        }
                    }
                }
                val candidates = hosts.map { DocumentSource(this@FileResourceLibrary, it.record.toApi<Any>()) } + selectedReaders
                when {
                    candidates.size > 1 -> ResourceReadResult.Ambiguous(candidates)
                    candidates.isEmpty() -> when {
                        coveredHost && normalized is String -> ResourceReadResult.Missing(normalized)
                        keyProblems.isNotEmpty() -> ResourceReadResult.InvalidKey(keyProblems.distinct())
                        coverageProblems.isNotEmpty() -> ResourceReadResult.NotCovered(coverageProblems.distinct())
                        else -> ResourceReadResult.Missing(exact?.id ?: key?.toString().orEmpty())
                    }
                    else -> {
                        chosen = candidates.single()
                        if (chosen is DocumentSource) {
                            val record = hosts.single().record
                            logical = hosts.single().logical

                        }
                        null
                    }
                }
            }
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: Exception) { return ResourceReadResult.ReadFailed(source, error.message.orEmpty()) }
        if (failure != null) return failure
        val selected = requireNotNull(chosen)
        if (selected is ResourceReaderCandidate) {
            val boundKey = try { mapping.constructKey(normalized, selected.types.keyType) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { return ResourceReadResult.InvalidKey(listOf(error.message.orEmpty())) }
            val value = try { selected.create().read(boundKey) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { return ResourceReadResult.ReadFailed(selected, error.message.orEmpty()) }
                ?: return ResourceReadResult.Missing(key?.toString().orEmpty())
            logical = try { mapping.capture(value, selected.types.valueType, requested) }
            catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
            catch (error: Exception) { return ResourceReadResult.ProjectionFailed(selected, error.message.orEmpty()) }
        }
        val frozen = requireNotNull(logical)
        try { mapping.validate(frozen, requested) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: Exception) { return ResourceReadResult.ProjectionFailed(selected, error.message.orEmpty()) }
        val snapshot = MaterializedResourceSnapshot<T>(frozen, requested, selected)
        return ResourceReadResult.Value(snapshot, selected)
    }

    override suspend fun <T : Any> read(
        type: ResourceType<T>,
        ref: ResourceRef<T>,
        expectedRevision: Long,
    ): ResourceReadResult<T> {
        if (ref.typeId != type.id || ref.revision != expectedRevision) return ResourceReadResult.Missing(ref.id)
        if (ref.contract !in type.acceptedContracts) {
            return ResourceReadResult.UnsupportedContract(ref.id, ref.contract)
        }
        val stored = storage<StoredResourceRecord?>("exact", ref.id, ref.revision, type.id)
            ?: return ResourceReadResult.Missing(ref.id)
        if (ResourceContractId(stored.contractId) != ref.contract) {
            return ResourceReadResult.Missing(ref.id)
        }
        val bytes = try {
            freeze(ref).bytes
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return ResourceReadResult.DecodeFailed(ref.id, "RESOURCE_OBJECT_UNAVAILABLE")
        }
        val resolved = runCatching { bindings.resolve(type, ref.contract) }.getOrElse {
            return ResourceReadResult.UnsupportedContract(ref.id, ref.contract)
        }
        val value = runCatching { resolved.codec.decode(ref.contract, bytes) }.getOrElse {
            return ResourceReadResult.DecodeFailed(ref.id, "RESOURCE_DECODE_FAILED")
        }
        return ResourceReadResult.Value(value, DocumentSource(this, stored.toApi<Any>()))
    }

    override suspend fun delete(ref: ResourceRef<*>, expectedRevision: Long): ResourceDeleteResult {
        if (remoteStorage != null) return storage("delete", ref, expectedRevision)
        val result = database.withWriteTransaction {
            val current = dao.currentRecord(ref.id, ref.typeId)?.takeIf(::visible)
                ?: return@withWriteTransaction ResourceDeleteResult.Missing(ref.id)
            if (ResourceContractId(current.contractId) != ref.contract) return@withWriteTransaction ResourceDeleteResult.Missing(ref.id)
            if (current.revision != expectedRevision || ref.revision != expectedRevision) {
                return@withWriteTransaction ResourceDeleteResult.Conflict(current.revision)
            }
            if (current.origin.kind == "package") return@withWriteTransaction ResourceDeleteResult.ReadOnly(ref.id)
            dao.deleteEntry(ref.id, ref.typeId)
            dao.deleteDocuments(ref.id, ref.typeId)
            markCollectible()
            ResourceDeleteResult.Deleted
        }
        if (result == ResourceDeleteResult.Deleted) collectDeleting()
        return result
    }

    override suspend fun <T : Any> copyAndUpdate(
        type: ResourceType<T>,
        source: ResourceRef<T>,
        value: T,
        display: ResourceDisplayMetadata?,
    ): ResourceMutationResult<T> {
        val current = storage<StoredResourceRecord?>("exact", source.id, source.revision, type.id)
            ?: return ResourceMutationResult.Missing(source.id)
        if (ResourceContractId(current.contractId) != source.contract) {
            return ResourceMutationResult.Missing(source.id)
        }
        if (source.contract !in type.acceptedContracts) {
            return ResourceMutationResult.UnsupportedContract(source.contract)
        }
        val resolved = runCatching { bindings.resolve(type, source.contract) }.getOrElse {
            return ResourceMutationResult.UnsupportedContract(source.contract)
        }
        val normalized = normalize(
            resolved,
            ResourceCommitRequest(type, value, current.toApi(), ResourceOrigin.Derived(source, null)),
        ) ?: return ResourceMutationResult.ValidationFailed("RESOURCE_HOOK_REJECTED")
        val bytes = encode(resolved.codec, source.contract, normalized)
            ?: return ResourceMutationResult.ValidationFailed("RESOURCE_ENCODE_FAILED")
        return publish(
            type, source.contract, UUID.randomUUID().toString(), 1, bytes, ResourceOrigin.Derived(source, null),
            current.mediaType, display ?: current.display.toApi(), resolved.hooks, normalized,
            inheritedFrom = current,
        )
    }

    override suspend fun freeze(ref: ResourceRef<*>): FrozenResourceSnapshot {
        if (remoteStorage != null) return storage("freeze", ref)
        return freezeForExport(ref, ref.id, ResourceExportView.CURRENT_CONTENT).use { source ->
            val bytes = source.payload.open().use { reader ->
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = reader.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            }
            FrozenResourceSnapshot(ref, bytes, source.digest, source.mediaType)
        }
    }

    override suspend fun freezeForExport(
        ref: ResourceRef<*>,
        suggestedName: String,
        view: ResourceExportView,
    ): FrozenExportSource.Resource {
        var retained: DataContentRetention? = null
        try {
            return database.withWriteTransaction {
                val stored = dao.exactRecord(ref.id, ref.revision, ref.typeId)
                    ?.takeIf { visible(it) && ResourceContractId(it.contractId) == ref.contract }
                    ?: throw IllegalArgumentException("resource reference is missing")
                val source = when (view) {
                    ResourceExportView.CURRENT_CONTENT -> StoredResourceSource(
                        stored.objectKey, stored.length, stored.digest, stored.contractId, stored.mediaType,
                    )
                    ResourceExportView.ORIGINAL_SOURCE -> requireNotNull(stored.originalSource) { "resource has no original source" }
                }
                val hold = retain(source.objectRef()).also { retained = it }
                LeasedResourceExportSource(ref, view, ResourceContractId(source.contractId), source.digest,
                    source.length, source.mediaType, suggestedName, hold.payload, hold, stored)
            }
        } catch (error: Throwable) {
            withContext(NonCancellable) {
                retained?.let { runCatching { release(it) }.onFailure(error::addSuppressed) }
            }
            throw error
        }
    }

    internal fun migrationAuthority(descriptor: PluginMigrationDescriptor): PluginMigrationAuthority {
        require(descriptor.owner == owner && descriptor.scopeKind == PluginMigrationScopeKind.RESOURCE) {
            "resource migration descriptor does not belong to this library"
        }
        return ResourceMigrationAuthority(descriptor)
    }

    internal fun migrationRecoveryAuthority(): PluginMigrationRecoveryAuthority =
        object : PluginMigrationRecoveryAuthority {
            override fun committed(idempotencyKey: String): MigrationCommitFact? =
                migrationCommitted(idempotencyKey)

            override fun recoverOutputs(referenced: Set<HostObjectRef>): HostObjectRecovery =
                recoverMigrationOutputs(referenced)
        }

    private fun migrationCommitted(idempotencyKey: String): MigrationCommitFact? = runBlocking {
        migrationFact(idempotencyKey)
    }

    private suspend fun migrationFact(key: String): MigrationCommitFact? {
        val commit = dao.migration(key) ?: return null
        return MigrationCommitFact(key, commit.selectionIdentity, commit.generation, dao.migrationOutputs(key).map {
            MigrationPreparedObject(it.id, it.mediaType, HostObjectRef(it.objectKey, it.length, it.digest),
                it.contractId?.let(::ResourceContractId))
        })
    }

    private fun recoverMigrationOutputs(referenced: Set<HostObjectRef>): HostObjectRecovery = runBlocking {
        recoverContents(referenced)
    }

    private inner class ResourceMigrationAuthority(
        private val descriptor: PluginMigrationDescriptor,
    ) : PluginMigrationAuthority {
        override fun committed(idempotencyKey: String): MigrationCommitFact? = migrationCommitted(idempotencyKey)

        override fun freeze(descriptor: PluginMigrationDescriptor): FrozenMigrationAuthority = runBlocking {
            require(descriptor == this@ResourceMigrationAuthority.descriptor)
            val holds = ArrayList<DataContentRetention>()
            try {
                database.withWriteTransaction {
                    require((dao.schemaVersion(descriptor.scopeId) ?: 0L) == descriptor.fromVersion) {
                        "resource migration source schema does not match the active authority"
                    }
                    val records = dao.currentRecords(descriptor.scopeId).filter { it.origin.kind != "package" }
                    require(records.all { ResourceContractId(it.contractId) == descriptor.sourceContract }) {
                        "resource migration input contract differs from descriptor"
                    }
                    val inputs = records.map { record ->
                        val held = record.objectRefs().associateWith { retain(it).also(holds::add) }
                        PluginMigrationInput(record.id, record.revision, record.mediaType,
                            requireNotNull(held[record.objectRef()]).payload, ResourceContractId(record.contractId))
                    }
                    FrozenResourceMigrationAuthority(
                        listOf(descriptor.implementation.module.plugin.feature.toString(),
                            descriptor.implementation.module.plugin.archiveSha256, descriptor.implementation.module.artifact.toString(),
                            descriptor.implementation.module.contentSha256).joinToString("|"),
                        dao.authority().generation, inputs, records.map { MigrationInputRevision(it.id, it.revision) },
                        records, holds,
                    )
                }
            } catch (error: Throwable) {
                withContext(NonCancellable) {
                    holds.asReversed().forEach { runCatching { release(it) }.onFailure(error::addSuppressed) }
                }
                throw error
            }
        }

        override fun prepareOutput(
            id: String,
            mediaType: String,
            payload: ReadablePayload,
            maximumLength: Long,
        ): Pair<MigrationPreparedObject, PreparedHostObject> = prepareOutput(
            id,
            mediaType,
            payload,
            maximumLength,
            descriptor.targetContract,
        )

        override fun prepareOutput(
            id: String,
            mediaType: String,
            payload: ReadablePayload,
            maximumLength: Long,
            contract: ResourceContractId?,
        ): Pair<MigrationPreparedObject, PreparedHostObject> = runBlocking {
            val target = requireNotNull(contract).also {
                require(it == descriptor.targetContract) {
                    "resource migration output contract differs from descriptor"
                }
            }
            val prepared = payload.open().use { reader ->
                val input = object : java.io.InputStream() {
                    override fun read(): Int {
                        val one = ByteArray(1)
                        return if (reader.read(one, 0, 1) < 0) -1 else one[0].toInt() and 255
                    }
                    override fun read(bytes: ByteArray, offset: Int, length: Int) = reader.read(bytes, offset, length)
                }
                prepareContent(MIGRATION_OUTPUT_OWNER, input, minOf(maximumLength, MAX_RESOURCE_BYTES), payload as? MigrationByteArrayPayload)
            }
            MigrationPreparedObject(id, mediaType, prepared.ref, target) to prepared
        }

        override fun recoverOutputs(referenced: Set<HostObjectRef>): HostObjectRecovery =
            recoverMigrationOutputs(referenced)

        override fun commit(
            descriptor: PluginMigrationDescriptor,
            expected: FrozenMigrationAuthority,
            outputs: List<MigrationPreparedObject>,
        ): MigrationAuthorityCommitResult = runBlocking<MigrationAuthorityCommitResult> {
            require(descriptor == this@ResourceMigrationAuthority.descriptor)
            val frozen = expected as? FrozenResourceMigrationAuthority
                ?: return@runBlocking MigrationAuthorityCommitResult.Stale("resource freeze owner is missing")
            database.withWriteTransaction<MigrationAuthorityCommitResult> {
                migrationFact(descriptor.idempotencyKey)?.let { return@withWriteTransaction MigrationAuthorityCommitResult.Committed(it) }
                val current = dao.currentRecords(descriptor.scopeId).filter { it.origin.kind != "package" }
                if (dao.authority().generation != frozen.generation ||
                    (dao.schemaVersion(descriptor.scopeId) ?: 0L) != descriptor.fromVersion || current != frozen.records
                ) return@withWriteTransaction MigrationAuthorityCommitResult.Stale("resource authority changed")
                if (outputs.map { it.id }.toSet() != current.map { it.id }.toSet() || outputs.size != current.size ||
                    outputs.any { it.contract != descriptor.targetContract }
                ) return@withWriteTransaction MigrationAuthorityCommitResult.Stale("resource migration outputs changed")
                val byId = outputs.associateBy { it.id }
                current.forEach { previous ->
                    val output = requireNotNull(byId[previous.id])
                    val content = requireNotNull(dao.objectRow(output.ref.key))
                    require(content.ref() == output.ref) { "Migration prepared object identity changed" }
                    val hadDocument = dao.exactDocument(previous.id, previous.revision, previous.typeId) != null
                    require(!hadDocument || content.schemaJson != null && content.bodyJson != null) {
                        "Typed migration output has no prepared logical document"
                    }
                    if (content.schemaJson != null && content.bodyJson != null) dao.document(ResourceDocumentRow(
                        previous.id, previous.revision + 1, previous.typeId, content.schemaJson, content.bodyJson))
                    publishRecord(previous.copy(revision = previous.revision + 1, objectKey = output.ref.key,
                        length = output.ref.length, digest = output.ref.sha256, mediaType = output.mediaType,
                        contractId = requireNotNull(output.contract).value))
                }
                val generation = frozen.generation + 1
                dao.generation(generation)
                dao.schema(ResourceSchemaRow(descriptor.scopeId, descriptor.toVersion))
                dao.migration(ResourceMigrationCommitRow(descriptor.idempotencyKey, frozen.selectionIdentity, generation))
                dao.migrationOutputs(outputs.map { ResourceMigrationOutputRow(descriptor.idempotencyKey, it.id,
                    it.mediaType, it.ref.key, it.ref.length, it.ref.sha256, it.contract?.value) })
                MigrationAuthorityCommitResult.Committed(MigrationCommitFact(descriptor.idempotencyKey,
                    frozen.selectionIdentity, generation, outputs))
            }
        }
    }

    private suspend fun <T : Any> publish(
        type: ResourceType<T>,
        contract: ResourceContractId,
        id: String,
        revision: Long,
        bytes: ByteArray,
        origin: ResourceOrigin,
        mediaType: String,
        display: ResourceDisplayMetadata,
        hooks: ResourceCrudHooks<T>?,
        value: T,
        expectedPrevious: StoredResourceRecord? = null,
        inheritedFrom: StoredResourceRecord? = null,
        sourceBytes: ByteArray? = null,
        sourceContract: ResourceContractId? = null,
    ): ResourceMutationResult<T> {
        // Copy codec-owned buffers before model getters can execute.
        val contentBytes = bytes.copyOf()
        val originalBytes = sourceBytes?.copyOf()
        val mapping = ResourceDataMapping()
        val document = try {
            val schema = mapping.schema(type.dataType)
            require(schema.gaps.isEmpty()) { schema.gaps.joinToString() }
            ResourceDocumentRow(id, revision, type.id, Json.encodeToString(schema), mapping.encode(value, type.dataType))
        } catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (_: Exception) { return ResourceMutationResult.ValidationFailed("RESOURCE_DOCUMENT_ENCODING_FAILED") }
        @Suppress("UNCHECKED_CAST")
        val result = storage<ResourceMutationResult<T>>("publish", type.id, contract, id, revision,
            contentBytes, origin, mediaType, display, document, expectedPrevious, inheritedFrom, originalBytes, sourceContract)
        (result as? ResourceMutationResult.Committed)?.let { runCatching { hooks?.afterCommit(it.record) } }
        return result
    }

    private suspend fun publishDocument(
        typeId: String, contract: ResourceContractId, id: String, revision: Long, contentBytes: ByteArray,
        origin: ResourceOrigin, mediaType: String, display: ResourceDisplayMetadata, document: ResourceDocumentRow,
        expectedPrevious: StoredResourceRecord?, inheritedFrom: StoredResourceRecord?, originalBytes: ByteArray?,
        sourceContract: ResourceContractId?,
    ): ResourceMutationResult<Any> {
        val prepared = prepareContent(OBJECT_OWNER, ByteArrayInputStream(contentBytes), MAX_RESOURCE_BYTES)
        var preparedSource: PreparedHostObject? = null
        val originalSource = try {
            if (originalBytes == null) inheritedFrom?.originalSource else {
                val ref = if (originalBytes.contentEquals(contentBytes)) prepared.ref else
                    prepareContent(OBJECT_OWNER, ByteArrayInputStream(originalBytes), MAX_RESOURCE_BYTES)
                        .also { preparedSource = it }.ref
                StoredResourceSource(
                    ref.key, ref.length, ref.sha256, requireNotNull(sourceContract).value,
                    mediaType, (origin as? ResourceOrigin.ExternalImport)?.originalName,
                )
            }
        } catch (error: Throwable) {
            runCatching(prepared::close).onFailure(error::addSuppressed)
            runCatching { preparedSource?.close() }.onFailure(error::addSuppressed)
            throw error
        }
        val stored = StoredResourceRecord(
            id, revision, typeId, contract.value, owner.groupId, owner.pluginId, StoredResourceOrigin.from(origin),
            prepared.ref.key, prepared.ref.length, prepared.ref.sha256, mediaType,
            StoredResourceDisplay.from(display),
            originalSource = originalSource,
        )
        val conflict = try {
            database.withWriteTransaction<Long?> {
                val current = dao.currentRecord(id, typeId)
                if (expectedPrevious == null) check(current == null) { "new resource identity collided" }
                else if (current != expectedPrevious) return@withWriteTransaction current?.revision ?: 0L
                if (inheritedFrom != null &&
                    dao.exactRecord(inheritedFrom.id, inheritedFrom.revision, inheritedFrom.typeId) != inheritedFrom
                ) return@withWriteTransaction 0L
                publishRecord(stored)
                dao.document(document)
                null
            }
        } catch (error: Throwable) {
            // A failed/cancelled return is not proof that SQLite did not commit.
            prepared.deferToRecovery()
            preparedSource?.deferToRecovery()
            throw error
        }
        if (conflict != null) {
            prepared.close()
            preparedSource?.close()
            recoverContents()
            return ResourceMutationResult.Conflict(conflict)
        }
        finishPrepared(prepared)
        preparedSource?.let(::finishPrepared)
        val record = stored.toApi<Any>()
        return ResourceMutationResult.Committed(record)
    }

    private fun finishPrepared(prepared: PreparedHostObject) {
        try { prepared.commit() } catch (_: Throwable) { prepared.deferToRecovery() }
    }

    private suspend fun prepareContent(objectOwner: String, input: java.io.InputStream, maximumLength: Long, document: MigrationByteArrayPayload? = null): PreparedHostObject =
        prepareDataContent(database, objects, objectOwner, maximumLength, document) { it.writeFrom(input) }

    private suspend fun requireAvailable(ref: HostObjectRef) = requireDataContent(database, ref)

    /** Called only inside the writer transaction; all reference-producing paths share this check. */
    private suspend fun publishRecord(record: StoredResourceRecord) {
        record.objectRefs().forEach { requireAvailable(it) }
        dao.insertRevision(record)
        dao.entry(ResourceEntryRow(record.id, record.typeId, record.revision))
        record.objectRefs().forEach { dao.objectState(it.key, "READY") }
    }

    private suspend fun retain(ref: HostObjectRef): DataContentRetention {
        val (token, lease) = retainDataContent(database, objects, ref)
        return DataContentRetention(databaseHandle, objects, token, lease)
    }

    private suspend fun release(retained: DataContentRetention) { retained.close() }

    private suspend fun markCollectible() {
        dao.objects().forEach { row ->
            if (row.state != "DELETING" && row.state != "PREPARING" && dao.referenceCount(row.key) == 0L && !objects.isPreparationActive(row.key)) {
                dao.objectState(row.key, "DELETING")
            }
        }
    }

    private suspend fun collectDeleting() = collectDataContents(database, objects)

    private suspend fun recoverContents(externalMigrationReferences: Set<HostObjectRef> = emptySet()): HostObjectRecovery {
        collectDataContents(database, objects, externalMigrationReferences, recoverPreparing = true)
        return HostObjectRecovery(emptyList(), emptyList(), emptyList())
    }

    private fun <T : Any> normalize(
        resolved: ResolvedResourceBindings<T>,
        request: ResourceCommitRequest<T>,
    ): T? = when (val result = resolved.hooks?.beforeCommit(request)) {
        null -> request.value
        is ResourceHookResult.Accept -> result.value
        is ResourceHookResult.Reject -> null
    }

    private fun <T : Any> encode(
        codec: ResourceCodec<T>,
        contract: ResourceContractId,
        value: T,
    ): ByteArray? = runCatching {
        require(contract in codec.supportedContracts || codec.supportedContracts.isEmpty()) {
            "codec does not support $contract"
        }
        codec.encode(contract, value)
    }.getOrNull()

    private companion object {
        const val OBJECT_OWNER = "resources"
        const val MIGRATION_OUTPUT_OWNER = "resource-migration-outputs"
        const val MAX_RESOURCE_BYTES = 64L * 1024L * 1024L
    }
}

private fun <T : Any> ResourceCodec<T>.supports(
    type: ResourceType<T>,
    contract: ResourceContractId,
): Boolean = contract in supportedContracts || (supportedContracts.isEmpty() && contract == type.defaultContract)

internal class LeasedResourceExportSource(
    override val ref: ResourceRef<*>,
    override val view: ResourceExportView,
    override val contract: ResourceContractId,
    override val digest: String,
    override val length: Long,
    override val mediaType: String,
    override val suggestedName: String,
    override val payload: ReadablePayload,
    private val lease: AutoCloseable,
    private val metadata: StoredResourceRecord,
) : FrozenExportSource.Resource {
    override fun close() = lease.close()
}

private class FrozenResourceMigrationAuthority(
    override val selectionIdentity: String,
    override val generation: Long,
    override val inputs: List<PluginMigrationInput>,
    override val revisions: List<MigrationInputRevision>,
    val records: List<StoredResourceRecord>,
    private val leases: List<AutoCloseable>,
) : FrozenMigrationAuthority {
    override fun close() {
        val failures = ArrayList<Throwable>()
        leases.asReversed().forEach { lease -> runCatching { lease.close() }.onFailure(failures::add) }
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("resource migration input leases failed to close", failures)
    }
}

@Entity(tableName = "resource_revisions", primaryKeys = ["id", "revision", "typeId"])
internal data class StoredResourceRecord(
    val id: String,
    val revision: Long,
    val typeId: String,
    val contractId: String = typeId,
    val ownerGroupId: String,
    val ownerPluginId: String,
    @Embedded(prefix = "origin_") val origin: StoredResourceOrigin,
    val objectKey: String,
    val length: Long,
    val digest: String,
    val mediaType: String,
    @Embedded(prefix = "display_") val display: StoredResourceDisplay,
    @Embedded(prefix = "source_") val originalSource: StoredResourceSource? = null,
) {
    fun objectRef() = HostObjectRef(objectKey, length, digest)
    fun objectRefs(): Set<HostObjectRef> = setOfNotNull(objectRef(), originalSource?.objectRef())
    fun <T : Any> toApi() = ResourceRecord<T>(
        ResourceRef(id, revision, typeId, ResourceContractId(contractId)),
        ResourceOwner(PluginCoordinate(ownerGroupId, ownerPluginId)),
        origin.toApi(), length, digest, mediaType, display.toApi(),
    )
}

internal data class StoredResourceSource(
    val objectKey: String,
    val length: Long,
    val digest: String,
    val contractId: String,
    val mediaType: String,
    val originalName: String? = null,
) {
    fun objectRef() = HostObjectRef(objectKey, length, digest)
}

internal data class StoredResourceDisplay(val displayName: String?, val description: String?) {
    fun toApi() = ResourceDisplayMetadata(displayName, description)
    companion object {
        fun from(value: ResourceDisplayMetadata) = StoredResourceDisplay(value.displayName, value.description)
    }
}

internal data class StoredResourceOrigin(
    val kind: String,
    val feature: String? = null,
    val archiveSha256: String? = null,
    val artifact: String? = null,
    val contentSha256: String? = null,
    val itemId: String? = null,
    val pointId: String? = null,
    val originalName: String? = null,
    val mediaType: String? = null,
    val digest: String? = null,
    val sourceId: String? = null,
    val sourceRevision: Long? = null,
    val sourceTypeId: String? = null,
    val sourceContractId: String? = sourceTypeId,
) {
    fun toApi(): ResourceOrigin = when (kind) {
        "package" -> ResourceOrigin.Package(PluginResourceRef(identity(), requireNotNull(itemId)))
        "external" -> ResourceOrigin.ExternalImport(originalName, requireNotNull(mediaType), requireNotNull(digest), exactRefOrNull())
        "provider" -> ResourceOrigin.Provider(requireNotNull(exactRefOrNull()))
        "derived" -> ResourceOrigin.Derived(
            ResourceRef<Any>(
                requireNotNull(sourceId),
                requireNotNull(sourceRevision),
                requireNotNull(sourceTypeId),
                ResourceContractId(requireNotNull(sourceContractId)),
            ),
            exactRefOrNull(),
        )
        "user" -> ResourceOrigin.UserCreated
        else -> error("unknown resource origin $kind")
    }

    private fun identity() = org.lsposed.lsprivilege.plugin.api.ModuleIdentity(
        PluginIdentity(standardId(requireNotNull(feature)), requireNotNull(archiveSha256)),
        standardId(requireNotNull(artifact)), requireNotNull(contentSha256),
    )

    private fun exactRefOrNull(): ExactExtensionRef? = if (feature == null) null else ExactExtensionRef(
        identity(), requireNotNull(pointId), requireNotNull(itemId),
    )

    companion object {
        fun from(value: ResourceOrigin): StoredResourceOrigin = when (value) {
            is ResourceOrigin.Package -> fromIdentity("package", value.resource.module, value.resource.resourceId)
            is ResourceOrigin.ExternalImport -> value.importer?.let {
                fromIdentity("external", it.module, it.extensionId, it.extensionPointId)
            }?.copy(originalName = value.originalName, mediaType = value.mediaType, digest = value.digest)
                ?: StoredResourceOrigin(
                    "external", originalName = value.originalName, mediaType = value.mediaType, digest = value.digest,
                )
            is ResourceOrigin.Provider -> fromIdentity(
                "provider", value.provider.module,
                value.provider.extensionId, value.provider.extensionPointId,
            )
            is ResourceOrigin.Derived -> value.producer?.let {
                fromIdentity("derived", it.module, it.extensionId, it.extensionPointId)
            }?.copy(
                sourceId = value.source.id, sourceRevision = value.source.revision, sourceTypeId = value.source.typeId,
                sourceContractId = value.source.contract.value,
            ) ?: StoredResourceOrigin(
                "derived", sourceId = value.source.id,
                sourceRevision = value.source.revision, sourceTypeId = value.source.typeId,
                sourceContractId = value.source.contract.value,
            )
            ResourceOrigin.UserCreated -> StoredResourceOrigin("user")
        }

        private fun fromIdentity(
            kind: String,
            identity: org.lsposed.lsprivilege.plugin.api.ModuleIdentity,
            itemId: String,
            pointId: String? = null,
        ) = StoredResourceOrigin(
            kind, identity.plugin.feature.toString(), identity.plugin.archiveSha256,
            identity.artifact.toString(), identity.contentSha256, itemId, pointId,
        )
    }
}

@Suppress("UNCHECKED_CAST")
internal fun <T : Any> materializeResourceRead(result: ResourceReadResult<ResourceSnapshot<T>>): ResourceReadResult<T> =
    when (result) {
        is ResourceReadResult.Value -> try { ResourceReadResult.Value(result.value.read(), result.source) }
        catch (cancelled: kotlinx.coroutines.CancellationException) { throw cancelled }
        catch (error: Exception) { ResourceReadResult.ProjectionFailed(result.source, error.message.orEmpty()) }
        else -> result as ResourceReadResult<T>
    }

internal data class StoredProjectedDocument(val record: StoredResourceRecord, val schemaJson: String, val logical: String)

/** Carries the already selected document, never a recipe for a later live lookup. */
internal class MaterializedResourceSnapshot<T : Any>(
    val logical: String, val requested: KType, override val source: ResourceSourceRef,
) : ResourceSnapshot<T> {
    @Suppress("UNCHECKED_CAST")
    override fun read(): T = requireNotNull(ResourceDataMapping().construct(logical, requested)) as T
}

internal data class ContainerResourceRevision(
    val record: StoredResourceRecord, val schema: String, val document: String, val frozen: FrozenResourceSnapshot,
)
