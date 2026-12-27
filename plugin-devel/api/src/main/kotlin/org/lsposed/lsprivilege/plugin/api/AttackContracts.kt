package org.lsposed.lsprivilege.plugin.api

import kotlinx.serialization.Serializable
import kotlin.reflect.KType
import kotlin.reflect.typeOf

/** A failure to deliver a business outcome across the Host execution boundary. */
class RunInfrastructureFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

class RemoteExecutionException(message: String) : Exception(message)

interface Container {
    suspend fun <R> execute(block: suspend () -> R): R
}

@ExtensionPoint(id = "lsprivilege.attack", cardinality = ExtensionCardinality.MULTIPLE)
interface AttackDefinition<R> {
    val id: String
    /** Named provider points the Host exposes for this Attack activation. */
    val providerPoints: List<ExtensionPointName<ProviderDefinition<*>>> get() = emptyList()
    fun open(context: PluginContext): AttackSession<R>
}

interface AttackSession<R> {
    fun onResourceSelected(ref: ResourceRef<*>) {}
    suspend fun execute(container: Container): R
    fun onResult(outcome: R)
}

class AttackInputException(message: String) : IllegalArgumentException(message)

@Serializable
@JvmInline
value class ResourceContractId(val value: String) {
    init { ApiValidation.stableCode(value, "resource contract id") }
    override fun toString(): String = value
}

data class ResourceType<T : Any>(
    val id: String,
    val dataType: KType,
    val defaultContract: ResourceContractId = ResourceContractId(id),
    val acceptedContracts: Set<ResourceContractId> = setOf(defaultContract),
    val codec: ResourceCodec<T>? = null,
    val codecPoint: ExtensionPointName<ResourceCodec<T>>? = null,
    val matcherPoint: ExtensionPointName<ResourceMatcher<T>>? = null,
    val hooksPoint: ExtensionPointName<ResourceCrudHooks<T>>? = null,
) {
    init {
        require(id.isNotBlank()) { "resource type id must not be blank" }
        require(!dataType.isMarkedNullable) { "resource data type must be non-null" }
        require(acceptedContracts.isNotEmpty() && defaultContract in acceptedContracts) {
            "resource type must accept its default contract"
        }
    }

    companion object {
        inline fun <reified T : Any> of(
            id: String,
            defaultContract: ResourceContractId = ResourceContractId(id),
            acceptedContracts: Set<ResourceContractId> = setOf(defaultContract),
            codec: ResourceCodec<T>? = null,
            codecPoint: ExtensionPointName<ResourceCodec<T>>? = null,
            matcherPoint: ExtensionPointName<ResourceMatcher<T>>? = null,
            hooksPoint: ExtensionPointName<ResourceCrudHooks<T>>? = null,
        ): ResourceType<T> = ResourceType(id, typeOf<T>(), defaultContract, acceptedContracts,
            codec, codecPoint, matcherPoint, hooksPoint)

        inline fun <reified T : Any> of(id: String, codec: ResourceCodec<T>?): ResourceType<T> =
            ResourceType(id, typeOf<T>(), codec = codec)
    }
}

interface ResourceCodec<T : Any> {
    val supportedContracts: Set<ResourceContractId> get() = emptySet()
    fun encode(value: T): ByteArray = error("codec must implement contract-aware encode")
    fun decode(bytes: ByteArray): T = error("codec must implement contract-aware decode")
    fun encode(contract: ResourceContractId, value: T): ByteArray = encode(value)
    fun decode(contract: ResourceContractId, bytes: ByteArray): T = decode(bytes)
}

interface ResourceContractConverter {
    val sourceContract: ResourceContractId
    val targetContract: ResourceContractId
    fun convert(bytes: ByteArray): ByteArray
}

interface ResourceMatcher<T : Any> {
    fun matches(value: T): Boolean
}

interface ResourceCrudHooks<T : Any> {
    fun beforeCommit(request: ResourceCommitRequest<T>): ResourceHookResult<T> =
        ResourceHookResult.Accept(request.value)

    fun afterCommit(record: ResourceRecord<T>) {}
}

data class ResourceCommitRequest<T : Any>(
    val type: ResourceType<T>,
    val value: T,
    val previous: ResourceRecord<T>?,
    val origin: ResourceOrigin,
)

sealed interface ResourceHookResult<out T : Any> {
    data class Accept<T : Any>(val value: T) : ResourceHookResult<T>
    data class Reject(val code: String) : ResourceHookResult<Nothing> {
        init { ApiValidation.stableCode(code, "resource hook rejection code") }
    }
}

@Serializable
data class ResourceRef<T : Any>(
    val id: String,
    val revision: Long,
    val typeId: String,
    val contract: ResourceContractId = ResourceContractId(typeId),
) {
    init {
        require(id.isNotBlank()) { "resource id must not be blank" }
        require(revision > 0) { "resource revision must be positive" }
        require(typeId.isNotBlank()) { "resource type id must not be blank" }
    }
}

data class ResourceRevision<T : Any>(val ref: ResourceRef<T>) {
    val revision: Long get() = ref.revision
}

data class EncodedResourceRef(val ref: ResourceRef<*>, val valueType: PluginTypeId)

data class FrozenResourceSnapshot(
    val ref: ResourceRef<*>,
    val bytes: ByteArray,
    val digest: String? = null,
    val mediaType: String? = null,
)

data class ResourceOwner(val coordinate: PluginCoordinate)

sealed interface ResourceOrigin {
    data class Package(val resource: PluginResourceRef) : ResourceOrigin
    data class ExternalImport(
        val originalName: String?,
        val mediaType: String,
        val digest: String,
        val importer: ExactExtensionRef?,
    ) : ResourceOrigin
    data class Provider(val provider: ExactExtensionRef) : ResourceOrigin
    data class Derived(val source: ResourceRef<*>, val producer: ExactExtensionRef?) : ResourceOrigin
    data object UserCreated : ResourceOrigin
}

data class ResourceDisplayMetadata(
    val displayName: String? = null,
    val description: String? = null,
)

data class ResourceRecord<T : Any>(
    val ref: ResourceRef<T>,
    val owner: ResourceOwner,
    val origin: ResourceOrigin,
    val length: Long,
    val digest: String,
    val mediaType: String,
    val display: ResourceDisplayMetadata,
) {
    init {
        require(length >= 0) { "resource length must not be negative" }
        ApiValidation.sha256(digest)
        ApiValidation.stableCode(mediaType, "resource media type")
    }
}

data class ResourceCreateRequest<T : Any>(
    val value: T,
    val mediaType: String = "application/octet-stream",
    val display: ResourceDisplayMetadata = ResourceDisplayMetadata(),
    val contract: ResourceContractId? = null,
)

data class ResourceUpdateRequest<T : Any>(
    val ref: ResourceRef<T>,
    val expectedRevision: Long,
    val value: T,
    val mediaType: String? = null,
    val display: ResourceDisplayMetadata? = null,
)

sealed interface ResourceMutationResult<out T : Any> {
    data class Committed<T : Any>(val record: ResourceRecord<T>) : ResourceMutationResult<T>
    data class Conflict(val currentRevision: Long) : ResourceMutationResult<Nothing>
    data class Missing(val resourceId: String) : ResourceMutationResult<Nothing>
    data class UnsupportedContract(val contract: ResourceContractId) : ResourceMutationResult<Nothing>
    data class DecodeFailed(val code: String) : ResourceMutationResult<Nothing>
    data class ValidationFailed(val code: String) : ResourceMutationResult<Nothing>
}

sealed interface ResourceReadResult<out T : Any> {
    data class Value<T : Any>(val value: T, val source: ResourceSourceRef) : ResourceReadResult<T>
    data class Missing(val resourceId: String) : ResourceReadResult<Nothing>
    data class UnsupportedContract(val resourceId: String, val contract: ResourceContractId) : ResourceReadResult<Nothing>
    data class DecodeFailed(val resourceId: String, val code: String) : ResourceReadResult<Nothing>
    data class NotCovered(val reasons: List<String>) : ResourceReadResult<Nothing>
    data class InvalidKey(val reasons: List<String>) : ResourceReadResult<Nothing>
    data class Ambiguous(val candidates: List<ResourceSourceRef>) : ResourceReadResult<Nothing>
    data class ReadFailed(val source: ResourceSourceRef?, val detail: String) : ResourceReadResult<Nothing>
    data class ProjectionFailed(val source: ResourceSourceRef?, val detail: String) : ResourceReadResult<Nothing>
}

sealed interface ResourceDeleteResult {
    data object Deleted : ResourceDeleteResult
    data class Conflict(val currentRevision: Long) : ResourceDeleteResult
    data class Missing(val resourceId: String) : ResourceDeleteResult
    data class ReadOnly(val resourceId: String) : ResourceDeleteResult
}

interface ResourceLibrary {
    suspend fun <T : Any> read(requested: KType, key: Any? = Unit, source: ResourceSourceRef? = null): ResourceReadResult<T>
    suspend fun <T : Any> read(requested: KType, ref: ResourceRef<*>): ResourceReadResult<T>
    suspend fun <T : Any> snapshot(requested: KType, key: Any? = Unit, source: ResourceSourceRef? = null): ResourceReadResult<ResourceSnapshot<T>>
    suspend fun <T : Any> snapshot(requested: KType, ref: ResourceRef<*>): ResourceReadResult<ResourceSnapshot<T>>
    suspend fun <T : Any> query(type: ResourceType<T>): List<ResourceRecord<T>>
    suspend fun <T : Any> create(
        type: ResourceType<T>,
        request: ResourceCreateRequest<T>,
    ): ResourceMutationResult<T>
    suspend fun <T : Any> update(
        type: ResourceType<T>,
        request: ResourceUpdateRequest<T>,
    ): ResourceMutationResult<T>
    suspend fun <T : Any> read(
        type: ResourceType<T>,
        ref: ResourceRef<T>,
        expectedRevision: Long,
    ): ResourceReadResult<T>
    suspend fun delete(ref: ResourceRef<*>, expectedRevision: Long): ResourceDeleteResult
    suspend fun <T : Any> copyAndUpdate(
        type: ResourceType<T>,
        source: ResourceRef<T>,
        value: T,
        display: ResourceDisplayMetadata? = null,
    ): ResourceMutationResult<T>
    suspend fun freeze(ref: ResourceRef<*>): FrozenResourceSnapshot

    suspend fun <T : Any> commit(type: ResourceType<T>, value: T): ResourceRevision<T> =
        when (val result = create(type, ResourceCreateRequest(value))) {
            is ResourceMutationResult.Committed -> ResourceRevision(result.record.ref)
            is ResourceMutationResult.Conflict -> error("resource create conflicted at revision ${result.currentRevision}")
            is ResourceMutationResult.Missing -> error("resource create dependency is missing: ${result.resourceId}")
            is ResourceMutationResult.UnsupportedContract -> error(
                "resource create contract is unsupported: ${result.contract}",
            )
            is ResourceMutationResult.DecodeFailed -> error("resource create decode failed: ${result.code}")
            is ResourceMutationResult.ValidationFailed -> error("resource create validation failed: ${result.code}")
        }
}

interface ResourceProviderScope<T : Any> {
    fun publish(value: T)
}

interface ResourceProvider<T : Any> {
    suspend fun prepare(scope: ResourceProviderScope<T>)
}

interface ProviderDefinition<T : Any> {
    val id: String
    val resourceType: ResourceType<T>
    fun open(context: PluginContext): ResourceProvider<T>
}
