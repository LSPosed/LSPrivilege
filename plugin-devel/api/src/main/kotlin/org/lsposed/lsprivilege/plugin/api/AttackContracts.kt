package org.lsposed.lsprivilege.plugin.api

import kotlinx.serialization.Serializable

/** A failure to deliver a business outcome across the Host execution boundary. */
class RunInfrastructureFailure(message: String, cause: Throwable? = null) : Exception(message, cause)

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

data class ResourceType<T : Any>(val id: String, val codec: ResourceCodec<T>? = null) {
    init { require(id.isNotBlank()) { "resource type id must not be blank" } }
}

interface ResourceCodec<T : Any> {
    fun encode(value: T): ByteArray
    fun decode(bytes: ByteArray): T
}

@Serializable
data class ResourceRef<T : Any>(val id: String, val revision: Long, val typeId: String) {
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

data class FrozenResourceSnapshot(val ref: ResourceRef<*>, val bytes: ByteArray)

interface ResourceLibrary {
    suspend fun <T : Any> commit(type: ResourceType<T>, value: T): ResourceRevision<T>
    suspend fun <T : Any> read(type: ResourceType<T>, ref: ResourceRef<T>, expectedRevision: Long): T
    suspend fun freeze(ref: ResourceRef<*>): FrozenResourceSnapshot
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
