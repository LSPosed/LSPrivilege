package org.lsposed.lsprivilege.plugin.host

import java.io.ByteArrayInputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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

/** Durable group-scoped ResourceLibrary. Host owns index, revisions and object publication. */
internal class FileResourceLibrary(
    root: Path,
    private val owner: PluginCoordinate,
    private val bindings: ResourceBindingResolver = DefaultResourceBindingResolver,
) : HostManagedResourceLibrary, HostResourceExportSnapshots {
    private val base = root.toAbsolutePath().normalize()
    private val catalogDirectory = base.resolve("catalog")
    private val indexPath = catalogDirectory.resolve("resources.json")
    private val objects = HostObjectStore(base.resolve("object-store"))
    private val json = Json { encodeDefaults = true; explicitNulls = true; ignoreUnknownKeys = false }
    private val sharedState: ResourceIndexState
    private var index: StoredResourceIndex
        get() = sharedState.index
        set(value) {
            sharedState.index = value
        }

    init {
        createNoFollowDirectories(requireNotNull(base.parent), Paths.get(base.fileName.toString()))
        createNoFollowDirectories(base, Paths.get("catalog"))
        sharedState = indexStates.compute(base) { _, existing ->
            if (existing == null) {
                ResourceIndexState(owner, readIndex()).also { created ->
                    val references = created.index.records.filterNot { it.deleted }
                        .flatMapTo(linkedSetOf(), StoredResourceRecord::objectRefs)
                    val migrationReferences = created.index.migrationCommits.values.flatMapTo(linkedSetOf()) { commit ->
                        commit.outputs.map { HostObjectRef(it.key, it.length, it.digest) }
                    }
                    val recovery = objects.recover(
                        mapOf(
                            OBJECT_OWNER to references,
                            MIGRATION_OUTPUT_OWNER to migrationReferences,
                        ),
                    )
                    check(recovery.failures.isEmpty()) {
                        "resource object recovery failed: ${recovery.failures.joinToString()}"
                    }
                }
            } else {
                require(existing.owner == owner) { "resource library root is already owned by another plugin" }
                existing
            }
        }!!
    }

    internal fun projectPackageResource(
        resource: PluginResourceRef,
        typeId: String,
        path: Path,
        mediaType: String,
        contract: ResourceContractId = ResourceContractId(typeId),
    ): ResourceRecord<Any> {
        val id = "pkg-${dataSha256(
            listOf(
                resource.module.plugin.feature.toString(),
                resource.module.plugin.archiveSha256,
                resource.module.artifact.toString(),
                resource.module.contentSha256,
                resource.resourceId,
                typeId,
                contract.value,
            ).joinToString(":").encodeToByteArray(),
        ).take(32)}"
        synchronized(sharedState) {
            exactRecord(id, 1, typeId)?.let { existing ->
                val bytes = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { it.readBytes() }
                require(existing.digest == dataSha256(bytes) && existing.origin.toApi() == ResourceOrigin.Package(resource)) {
                    "package resource changed without exact package identity change"
                }
                return existing.toApi()
            }
        }
        val prepared = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
            objects.ingest(OBJECT_OWNER, input, MAX_RESOURCE_BYTES)
        }
        val stored = StoredResourceRecord(
            id, 1, typeId, contract.value, owner.groupId, owner.pluginId,
            StoredResourceOrigin.from(ResourceOrigin.Package(resource)),
            prepared.ref.key, prepared.ref.length, prepared.ref.sha256, mediaType,
            StoredResourceDisplay(resource.resourceId, null),
        )
        try {
            synchronized(sharedState) {
                exactRecord(id, 1, typeId)?.let { concurrent ->
                    prepared.close()
                    return concurrent.toApi()
                }
                writeIndex(index.copy(records = index.records + stored))
            }
            prepared.commit()
        } catch (error: Throwable) {
            val published = synchronized(sharedState) { exactRecord(id, 1, typeId) == stored }
            if (!published) {
                runCatching(prepared::close).onFailure(error::addSuppressed)
                throw error
            }
            prepared.deferToRecovery()
        }
        return stored.toApi()
    }

    override suspend fun <T : Any> query(type: ResourceType<T>): List<ResourceRecord<T>> =
        synchronized(sharedState) {
            currentRecords(type.id).filter { ResourceContractId(it.contractId) in type.acceptedContracts }
                .map { it.toApi<T>() }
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
            mediaType, display, resolved.hooks,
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
        val previous = synchronized(sharedState) { currentRecord(request.ref.id, type.id) }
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
                resolved.hooks,
                inheritedFrom = previous,
            )
        }
        return publish(
            type, request.ref.contract, previous.id, previous.revision + 1, bytes, previous.origin.toApi(),
            request.mediaType ?: previous.mediaType,
            request.display ?: previous.display.toApi(), resolved.hooks,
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
            request.origin.mediaType, request.display, resolved.hooks,
            sourceBytes = originalBytes,
            sourceContract = request.sourceContract,
        )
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
        val stored = synchronized(sharedState) { exactRecord(ref.id, ref.revision, type.id) }
            ?: return ResourceReadResult.Missing(ref.id)
        if (ResourceContractId(stored.contractId) != ref.contract) {
            return ResourceReadResult.Missing(ref.id)
        }
        val bytes = runCatching { readBytes(stored) }.getOrElse {
            return ResourceReadResult.DecodeFailed(ref.id, "RESOURCE_OBJECT_UNAVAILABLE")
        }
        val resolved = runCatching { bindings.resolve(type, ref.contract) }.getOrElse {
            return ResourceReadResult.UnsupportedContract(ref.id, ref.contract)
        }
        val value = runCatching { resolved.codec.decode(ref.contract, bytes) }.getOrElse {
            return ResourceReadResult.DecodeFailed(ref.id, "RESOURCE_DECODE_FAILED")
        }
        return ResourceReadResult.Value(stored.toApi(), value)
    }

    override suspend fun delete(ref: ResourceRef<*>, expectedRevision: Long): ResourceDeleteResult {
        val current = synchronized(sharedState) { currentRecord(ref.id, ref.typeId) }
            ?: return ResourceDeleteResult.Missing(ref.id)
        if (ResourceContractId(current.contractId) != ref.contract) {
            return ResourceDeleteResult.Missing(ref.id)
        }
        if (current.revision != expectedRevision || ref.revision != expectedRevision) {
            return ResourceDeleteResult.Conflict(current.revision)
        }
        if (current.origin.kind == "package") return ResourceDeleteResult.ReadOnly(ref.id)
        return synchronized(sharedState) {
            val latest = currentRecord(ref.id, ref.typeId) ?: return@synchronized ResourceDeleteResult.Missing(ref.id)
            if (latest.revision != expectedRevision) return@synchronized ResourceDeleteResult.Conflict(latest.revision)
            val affected = index.records.filter { it.id == ref.id && !it.deleted }
                .flatMapTo(linkedSetOf(), StoredResourceRecord::objectRefs)
            val retained = index.records.filter { it.id != ref.id && !it.deleted }
                .flatMapTo(linkedSetOf(), StoredResourceRecord::objectRefs)
            index.migrationCommits.values.forEach { commit ->
                commit.outputs.forEach { retained += HostObjectRef(it.key, it.length, it.digest) }
            }
            val deletions = ArrayList<PreparedHostObjectDeletion>()
            try {
                (affected - retained).forEach { deletions += objects.prepareDeletion(it) }
                writeIndex(index.copy(records = index.records.map { if (it.id == ref.id) it.copy(deleted = true) else it }))
            } catch (error: Throwable) {
                val published = currentRecord(ref.id, ref.typeId) == null
                deletions.asReversed().forEach { deletion ->
                    runCatching {
                        if (published) deletion.commit() else deletion.close()
                    }.onFailure(error::addSuppressed)
                }
                throw error
            }
            deletions.forEach { deletion -> runCatching { deletion.commit() } }
            ResourceDeleteResult.Deleted
        }
    }

    override suspend fun <T : Any> copyAndUpdate(
        type: ResourceType<T>,
        source: ResourceRef<T>,
        value: T,
        display: ResourceDisplayMetadata?,
    ): ResourceMutationResult<T> {
        val current = synchronized(sharedState) { exactRecord(source.id, source.revision, type.id) }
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
            current.mediaType, display ?: current.display.toApi(), resolved.hooks,
            inheritedFrom = current,
        )
    }

    override suspend fun freeze(ref: ResourceRef<*>): FrozenResourceSnapshot {
        val stored = synchronized(sharedState) { exactRecord(ref.id, ref.revision, ref.typeId) }
            ?.takeIf { ResourceContractId(it.contractId) == ref.contract }
            ?: throw IllegalArgumentException("resource reference is missing")
        return FrozenResourceSnapshot(ref, readBytes(stored), stored.digest, stored.mediaType)
    }

    override suspend fun freezeForExport(
        ref: ResourceRef<*>,
        suggestedName: String,
        view: ResourceExportView,
    ): FrozenExportSource.Resource = synchronized(sharedState) {
        val stored = exactRecord(ref.id, ref.revision, ref.typeId)
            ?.takeIf { ResourceContractId(it.contractId) == ref.contract }
            ?: throw IllegalArgumentException("resource reference is missing")
        val source = when (view) {
            ResourceExportView.CURRENT_CONTENT -> StoredResourceSource(
                stored.objectKey, stored.length, stored.digest, stored.contractId, stored.mediaType,
            )
            ResourceExportView.ORIGINAL_SOURCE -> requireNotNull(stored.originalSource) {
                "resource has no original source"
            }
        }
        val lease = objects.lease(source.objectRef())
        LeasedResourceExportSource(
            ref,
            view,
            ResourceContractId(source.contractId),
            source.digest,
            source.length,
            source.mediaType,
            suggestedName,
            LeasedHostObjectPayload(lease),
            lease,
            stored,
        )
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

    private fun migrationCommitted(idempotencyKey: String): MigrationCommitFact? = synchronized(sharedState) {
        index.migrationCommits[idempotencyKey]?.toFact(idempotencyKey)
    }

    private fun recoverMigrationOutputs(referenced: Set<HostObjectRef>): HostObjectRecovery {
        val (active, committed) = synchronized(sharedState) {
            index.records.filterNot { it.deleted }.flatMapTo(linkedSetOf(), StoredResourceRecord::objectRefs) to
                index.migrationCommits.values.flatMapTo(linkedSetOf()) { commit ->
                    commit.outputs.map { HostObjectRef(it.key, it.length, it.digest) }
                }
        }
        return objects.recover(
            mapOf(
                OBJECT_OWNER to active,
                MIGRATION_OUTPUT_OWNER to (committed + referenced),
            ),
        )
    }

    private inner class ResourceMigrationAuthority(
        private val descriptor: PluginMigrationDescriptor,
    ) : PluginMigrationAuthority {
        override fun committed(idempotencyKey: String): MigrationCommitFact? = migrationCommitted(idempotencyKey)

        override fun freeze(descriptor: PluginMigrationDescriptor): FrozenMigrationAuthority {
            require(descriptor == this.descriptor)
            val records = synchronized(sharedState) {
                require(index.schemaVersions.getOrDefault(descriptor.scopeId, 0L) == descriptor.fromVersion) {
                    "resource migration source schema does not match the active authority"
                }
                currentRecords(descriptor.scopeId).also { current ->
                    val sourceContract = requireNotNull(descriptor.sourceContract)
                    require(current.all { ResourceContractId(it.contractId) == sourceContract }) {
                        "resource migration input contract differs from descriptor"
                    }
                }
            }
            val leases = ArrayList<HostObjectLease>()
            try {
                val inputs = records.map { record ->
                    val lease = objects.lease(record.objectRef()).also(leases::add)
                    PluginMigrationInput(
                        record.id,
                        record.revision,
                        record.mediaType,
                        LeasedHostObjectPayload(lease),
                        ResourceContractId(record.contractId),
                    )
                }
                return FrozenResourceMigrationAuthority(
                    listOf(descriptor.implementation.module.plugin.feature.toString(),
                        descriptor.implementation.module.plugin.archiveSha256, descriptor.implementation.module.artifact.toString(),
                        descriptor.implementation.module.contentSha256).joinToString("|"),
                    synchronized(sharedState) { index.generation },
                    inputs,
                    records.map { MigrationInputRevision(it.id, it.revision) },
                    records,
                    leases,
                )
            } catch (error: Throwable) {
                leases.asReversed().forEach { runCatching { it.close() }.onFailure(error::addSuppressed) }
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
        ): Pair<MigrationPreparedObject, PreparedHostObject> = objects.prepareMigrationOutput(
            MIGRATION_OUTPUT_OWNER,
            id,
            mediaType,
            payload,
            requireNotNull(contract).also {
                require(it == descriptor.targetContract) {
                    "resource migration output contract differs from descriptor"
                }
            },
            minOf(maximumLength, MAX_RESOURCE_BYTES),
        )

        override fun recoverOutputs(referenced: Set<HostObjectRef>): HostObjectRecovery =
            recoverMigrationOutputs(referenced)

        override fun commit(
            descriptor: PluginMigrationDescriptor,
            expected: FrozenMigrationAuthority,
            outputs: List<MigrationPreparedObject>,
        ): MigrationAuthorityCommitResult = synchronized(sharedState) {
            require(descriptor == this.descriptor)
            val frozen = expected as? FrozenResourceMigrationAuthority
                ?: return@synchronized MigrationAuthorityCommitResult.Stale("resource freeze owner is missing")
            val current = currentRecords(descriptor.scopeId)
            if (index.generation != frozen.generation ||
                index.schemaVersions.getOrDefault(descriptor.scopeId, 0L) != descriptor.fromVersion ||
                current != frozen.records ||
                current.map { MigrationInputRevision(it.id, it.revision) } != frozen.revisions
            ) {
                return@synchronized MigrationAuthorityCommitResult.Stale("resource authority changed")
            }
            if (outputs.map(MigrationPreparedObject::id).toSet() != current.map(StoredResourceRecord::id).toSet()) {
                return@synchronized MigrationAuthorityCommitResult.Stale("resource migration output set changed")
            }
            if (outputs.any { it.contract != descriptor.targetContract }) {
                return@synchronized MigrationAuthorityCommitResult.Stale("resource migration output contract changed")
            }
            val byId = outputs.associateBy(MigrationPreparedObject::id)
            val migrated = current.map { previous ->
                val output = requireNotNull(byId[previous.id])
                previous.copy(
                    revision = previous.revision + 1,
                    objectKey = output.ref.key,
                    length = output.ref.length,
                    digest = output.ref.sha256,
                    mediaType = output.mediaType,
                    contractId = requireNotNull(output.contract).value,
                )
            }
            val nextGeneration = index.generation + 1
            val fact = MigrationCommitFact(
                descriptor.idempotencyKey,
                frozen.selectionIdentity,
                nextGeneration,
                outputs,
            )
            writeIndex(index.copy(
                records = index.records + migrated,
                schemaVersions = index.schemaVersions + (descriptor.scopeId to descriptor.toVersion),
                generation = nextGeneration,
                migrationCommits = index.migrationCommits +
                    (descriptor.idempotencyKey to StoredResourceMigrationCommit.from(fact)),
            ))
            MigrationAuthorityCommitResult.Committed(fact)
        }
    }

    private fun <T : Any> publish(
        type: ResourceType<T>,
        contract: ResourceContractId,
        id: String,
        revision: Long,
        bytes: ByteArray,
        origin: ResourceOrigin,
        mediaType: String,
        display: ResourceDisplayMetadata,
        hooks: ResourceCrudHooks<T>?,
        expectedPrevious: StoredResourceRecord? = null,
        inheritedFrom: StoredResourceRecord? = null,
        sourceBytes: ByteArray? = null,
        sourceContract: ResourceContractId? = null,
    ): ResourceMutationResult<T> {
        // A codec may reuse its output buffer after returning; publication owns its own bytes.
        val contentBytes = bytes.copyOf()
        val originalBytes = sourceBytes?.copyOf()
        val prepared = objects.ingest(OBJECT_OWNER, ByteArrayInputStream(contentBytes), MAX_RESOURCE_BYTES)
        var preparedSource: PreparedHostObject? = null
        val originalSource = try {
            if (originalBytes == null) inheritedFrom?.originalSource else {
                val ref = if (originalBytes.contentEquals(contentBytes)) prepared.ref else
                    objects.ingest(OBJECT_OWNER, ByteArrayInputStream(originalBytes), MAX_RESOURCE_BYTES)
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
            id, revision, type.id, contract.value, owner.groupId, owner.pluginId, StoredResourceOrigin.from(origin),
            prepared.ref.key, prepared.ref.length, prepared.ref.sha256, mediaType,
            StoredResourceDisplay.from(display),
            originalSource = originalSource,
        )
        var published = false
        try {
            val conflict = synchronized(sharedState) {
                val current = currentRecord(id, type.id)
                if (expectedPrevious == null) check(current == null) { "new resource identity collided" }
                else if (current != expectedPrevious) return@synchronized current?.revision ?: 0
                if (inheritedFrom != null &&
                    exactRecord(inheritedFrom.id, inheritedFrom.revision, inheritedFrom.typeId) != inheritedFrom
                ) return@synchronized 0L
                try {
                    writeIndex(index.copy(records = index.records + stored))
                } finally {
                    published = exactRecord(id, revision, type.id) == stored
                }
                prepared.commit()
                preparedSource?.commit()
                null
            }
            if (conflict != null) {
                prepared.close()
                preparedSource?.close()
                return ResourceMutationResult.Conflict(conflict)
            }
        } catch (error: Throwable) {
            if (!published) {
                runCatching(prepared::close).onFailure(error::addSuppressed)
                runCatching { preparedSource?.close() }.onFailure(error::addSuppressed)
                throw error
            }
            prepared.deferToRecovery()
            preparedSource?.deferToRecovery()
        }
        val record = stored.toApi<T>()
        runCatching { hooks?.afterCommit(record) }
        return ResourceMutationResult.Committed(record)
    }

    private fun readBytes(record: StoredResourceRecord): ByteArray =
        objects.open(record.objectRef()).use { it.readBytes() }

    private fun currentRecords(typeId: String): List<StoredResourceRecord> = index.records
        .filter { it.typeId == typeId && !it.deleted }
        .groupBy(StoredResourceRecord::id)
        .values.mapNotNull { it.maxByOrNull(StoredResourceRecord::revision) }
        .sortedBy(StoredResourceRecord::id)

    private fun currentRecord(id: String, typeId: String): StoredResourceRecord? = index.records
        .asSequence().filter { it.id == id && it.typeId == typeId && !it.deleted }
        .maxByOrNull(StoredResourceRecord::revision)

    private fun exactRecord(id: String, revision: Long, typeId: String): StoredResourceRecord? = index.records
        .singleOrNull { it.id == id && it.revision == revision && it.typeId == typeId && !it.deleted }

    private fun readIndex(): StoredResourceIndex {
        if (Files.notExists(indexPath, LinkOption.NOFOLLOW_LINKS)) return StoredResourceIndex()
        require(Files.isRegularFile(indexPath, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(indexPath)) {
            "resource index is not a regular file"
        }
        return json.decodeFromString(StoredResourceIndex.serializer(), Files.readAllBytes(indexPath).toString(Charsets.UTF_8)).also(::validateIndex)
    }

    private fun writeIndex(value: StoredResourceIndex) {
        validateIndex(value)
        atomicWrite(indexPath, json.encodeToString(value).encodeToByteArray()) { index = value }
    }

    private fun validateIndex(value: StoredResourceIndex) {
        require(value.generation >= 0 && value.schemaVersions.values.all { it >= 0 }) {
            "resource index migration generation or schema version is invalid"
        }
        require(value.records.groupBy { Triple(it.id, it.revision, it.typeId) }.values.none { it.size > 1 }) {
            "resource index contains duplicate revisions"
        }
        value.records.forEach {
            require(it.ownerGroupId == owner.groupId && it.ownerPluginId == owner.pluginId) {
                "resource index crosses owner scope"
            }
            require(it.revision > 0 && it.length >= 0)
            ResourceContractId(it.contractId)
            it.objectRef()
            it.originalSource?.let { source ->
                ResourceContractId(source.contractId)
                source.objectRef()
            }
        }
        value.migrationCommits.forEach { (key, commit) ->
            require(key.isNotBlank() && commit.generation in 1..value.generation)
            commit.outputs.forEach { HostObjectRef(it.key, it.length, it.digest) }
        }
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
        val indexStates = ConcurrentHashMap<Path, ResourceIndexState>()
        const val OBJECT_OWNER = "resources"
        const val MIGRATION_OUTPUT_OWNER = "resource-migration-outputs"
        const val MAX_RESOURCE_BYTES = 64L * 1024L * 1024L
    }
}

private fun <T : Any> ResourceCodec<T>.supports(
    type: ResourceType<T>,
    contract: ResourceContractId,
): Boolean = contract in supportedContracts || (supportedContracts.isEmpty() && contract == type.defaultContract)

private class LeasedResourceExportSource(
    override val ref: ResourceRef<*>,
    override val view: ResourceExportView,
    override val contract: ResourceContractId,
    override val digest: String,
    override val length: Long,
    override val mediaType: String,
    override val suggestedName: String,
    override val payload: ReadablePayload,
    private val lease: HostObjectLease,
    private val metadata: StoredResourceRecord,
) : FrozenExportSource.Resource {
    override fun close() = lease.close()
}

@Serializable
private data class StoredResourceIndex(
    val records: List<StoredResourceRecord> = emptyList(),
    val schemaVersions: Map<String, Long> = emptyMap(),
    val generation: Long = 0,
    val migrationCommits: Map<String, StoredResourceMigrationCommit> = emptyMap(),
)

private data class ResourceIndexState(
    val owner: PluginCoordinate,
    var index: StoredResourceIndex,
)

private class FrozenResourceMigrationAuthority(
    override val selectionIdentity: String,
    override val generation: Long,
    override val inputs: List<PluginMigrationInput>,
    override val revisions: List<MigrationInputRevision>,
    val records: List<StoredResourceRecord>,
    private val leases: List<HostObjectLease>,
) : FrozenMigrationAuthority {
    override fun close() {
        val failures = ArrayList<Throwable>()
        leases.asReversed().forEach { lease -> runCatching { lease.close() }.onFailure(failures::add) }
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("resource migration input leases failed to close", failures)
    }
}

@Serializable
private data class StoredResourceMigrationCommit(
    val selectionIdentity: String,
    val generation: Long,
    val outputs: List<StoredResourceMigrationOutput>,
) {
    fun toFact(idempotencyKey: String): MigrationCommitFact = MigrationCommitFact(
        idempotencyKey,
        selectionIdentity,
        generation,
        outputs.map {
            MigrationPreparedObject(
                it.id,
                it.mediaType,
                HostObjectRef(it.key, it.length, it.digest),
                it.contractId?.let(::ResourceContractId),
            )
        },
    )

    companion object {
        fun from(value: MigrationCommitFact) = StoredResourceMigrationCommit(
            value.selectionIdentity,
            value.generation,
            value.outputs.map {
                StoredResourceMigrationOutput(
                    it.id,
                    it.mediaType,
                    it.ref.key,
                    it.ref.length,
                    it.ref.sha256,
                    it.contract?.value,
                )
            },
        )
    }
}

@Serializable
private data class StoredResourceMigrationOutput(
    val id: String,
    val mediaType: String,
    val key: String,
    val length: Long,
    val digest: String,
    val contractId: String? = null,
)

@Serializable
private data class StoredResourceRecord(
    val id: String,
    val revision: Long,
    val typeId: String,
    val contractId: String = typeId,
    val ownerGroupId: String,
    val ownerPluginId: String,
    val origin: StoredResourceOrigin,
    val objectKey: String,
    val length: Long,
    val digest: String,
    val mediaType: String,
    val display: StoredResourceDisplay,
    val deleted: Boolean = false,
    val originalSource: StoredResourceSource? = null,
) {
    fun objectRef() = HostObjectRef(objectKey, length, digest)
    fun objectRefs(): Set<HostObjectRef> = setOfNotNull(objectRef(), originalSource?.objectRef())
    fun <T : Any> toApi() = ResourceRecord<T>(
        ResourceRef(id, revision, typeId, ResourceContractId(contractId)),
        ResourceOwner(PluginCoordinate(ownerGroupId, ownerPluginId)),
        origin.toApi(), length, digest, mediaType, display.toApi(),
    )
}

@Serializable
private data class StoredResourceSource(
    val objectKey: String,
    val length: Long,
    val digest: String,
    val contractId: String,
    val mediaType: String,
    val originalName: String? = null,
) {
    fun objectRef() = HostObjectRef(objectKey, length, digest)
}

@Serializable
private data class StoredResourceDisplay(val displayName: String?, val description: String?) {
    fun toApi() = ResourceDisplayMetadata(displayName, description)
    companion object {
        fun from(value: ResourceDisplayMetadata) = StoredResourceDisplay(value.displayName, value.description)
    }
}

@Serializable
private data class StoredResourceOrigin(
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
