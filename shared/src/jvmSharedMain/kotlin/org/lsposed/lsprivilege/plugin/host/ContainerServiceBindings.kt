package org.lsposed.lsprivilege.plugin.host

import java.lang.ref.ReferenceQueue
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.selects.select
import org.lsposed.lsprivilege.plugin.api.*

internal data class FrozenContextServicePaths(
    val settingsFile: String,
    val dataRoot: String,
    val cacheRoot: String,
    val temporaryRoot: String,
    val resourceRoot: String,
)

internal data class FrozenContextServiceIdentity(
    val contextId: Int,
    val exactKey: String,
    val paths: FrozenContextServicePaths,
)

class ContainerCapturedServiceOwner internal constructor(
    private var runtime: PluginRuntimeSet?,
    servicesById: Map<Int, Any>,
    bindings: Map<Int, ContainerGraphServiceBinding>,
    references: List<org.lsposed.lsprivilege.plugin.api.ResourceRef<*>>,
    private val retainForResult: (String, ContainerFrozenPayload) -> Unit,
) : AutoCloseable {
    @Volatile private var retained = servicesById.toMap()
    private var artifactAuthorities = bindings.values.mapNotNull { binding ->
        when (val value = retained[binding.id]) {
            is PluginContext -> ({ value.artifacts })
            is ArtifactStore -> ({ value })
            else -> null
        }?.let { binding.contextId to it }
    }.toMap()
    private val payloads = ConcurrentHashMap<String, ContainerFrozenPayload>()
    private val readers = ConcurrentHashMap<String, ArtifactReader>()
    private val observations = ConcurrentHashMap<String, ArtifactObservation>()
    private val uploads = ConcurrentHashMap<String, ArtifactUpload>()
    private val storageEnded = java.util.concurrent.atomic.AtomicBoolean()

    private class ArtifactObservation(val values: Channel<List<ArtifactRecord>>, val job: Job)
    private class ArtifactUpload(val chunks: Channel<ByteArray>, val result: Deferred<ArtifactIngestResult>)

    internal fun cancelStorageWork() {
        storageEnded.set(true)
        observations.values.forEach { it.job.cancel(); it.values.cancel() }
        observations.clear()
        uploads.values.forEach { it.chunks.cancel(); it.result.cancel() }
        uploads.clear()
    }
    private var authorities: Map<Int, FileResourceLibrary> = bindings.values.mapNotNull { binding ->
        val library = when (val value = retained[binding.id]) {
            is org.lsposed.lsprivilege.plugin.api.PluginContext -> value.resourceLibrary
            is org.lsposed.lsprivilege.plugin.api.ResourceLibrary -> value
            else -> null
        }
        library?.let { binding.contextId to resourceStorageAuthority(it) }
    }.toMap()
    private var revisions: Map<Int, Map<org.lsposed.lsprivilege.plugin.api.ResourceRef<*>, ContainerResourceRevision>> =
        kotlinx.coroutines.runBlocking {
            val captured = authorities.mapValues { (_, authority) -> references.distinct().mapNotNull { ref ->
                authority.captureContainerReference(ref)?.let { ref to it }
            }.toMap() }
            captured
        }

    internal suspend fun storage(contextId: Int, operation: String, arguments: ContainerObjectGraph,
        scope: CoroutineScope): ContainerObjectGraph {
        require(arguments.services.isEmpty() && arguments.types.all { it.source == "host" }) {
            "Container storage requests may contain only storage facts"
        }
        val codec = ContainerGraphCodec(checkNotNull(runtime) { "Container service owner has ended" })
        @Suppress("UNCHECKED_CAST")
        val args = codec.decode(arguments) as List<Any?>
        if (operation.startsWith("artifact.")) return codec.encode(artifactRequest(contextId, operation, args, scope))
        val authority = authorities[contextId] ?: error("Captured Resource authority is missing or closed")
        val captures = revisions[contextId].orEmpty()
        val result = when {
            operation == "exact" -> captures.values.firstOrNull { it.record.id == args[0] &&
                it.record.revision == args[1] && it.record.typeId == args[2] }?.record
                ?: authority.storageRequest(operation, args)
            operation == "freeze" && args[0] in captures -> captures.getValue(args[0] as org.lsposed.lsprivilege.plugin.api.ResourceRef<*>).frozen
            operation == "documents" && args[0] in captures -> listOf(authority.projectContainerReference(
                captures.getValue(args[0] as org.lsposed.lsprivilege.plugin.api.ResourceRef<*>), args[2] as String, args[3] as String))
            else -> authority.storageRequest(operation, args)
        }
        return codec.encode(result)
    }

    private suspend fun artifactRequest(contextId: Int, operation: String, args: List<Any?>,
        scope: CoroutineScope): Any? {
        check(!storageEnded.get()) { "Container storage transport ended" }
        val store = artifactAuthorities[contextId]?.invoke() ?: error("Captured Artifact authority is missing or closed")
        return when (operation) {
            "artifact.observe" -> {
                val id = java.util.UUID.randomUUID().toString()
                val values = Channel<List<ArtifactRecord>>(Channel.RENDEZVOUS)
                val job = scope.launch(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    try { store.observe(args[0] as String).collect { values.send(it) }; values.close() }
                    catch (failure: Throwable) { values.close(failure) }
                }
                observations[id] = ArtifactObservation(values, job)
                if (storageEnded.get()) {
                    observations.remove(id); values.cancel(); job.cancel()
                    error("Container storage transport ended")
                }
                job.start()
                id
            }
            "artifact.next" -> observations.getValue(args[0] as String).values.receiveCatching().getOrThrow()
            "artifact.unsubscribe" -> {
                observations.remove(args[0] as String)?.let { it.job.cancel(); it.values.cancel() }
                Unit
            }
            "artifact.ingest" -> {
                val id = java.util.UUID.randomUUID().toString()
                val chunks = Channel<ByteArray>(Channel.RENDEZVOUS)
                val job = scope.async(Dispatchers.IO, start = CoroutineStart.LAZY) {
                    val inputContext = currentCoroutineContext()
                    try {
                        store.ingest(args[0] as String, args[1] as String, args[2] as String, object : ReadablePayload {
                            override fun open(): ArtifactReader = object : ArtifactReader {
                                override val size = args[3] as Long
                                private var current = byteArrayOf()
                                private var position = 0
                                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                                    java.util.Objects.checkFromIndexSize(offset, length, buffer.size)
                                    if (length == 0) return 0
                                    while (position == current.size) {
                                        val next = runBlocking(inputContext) { chunks.receiveCatching() }
                                        if (next.isClosed) { next.exceptionOrNull()?.let { throw it }; return -1 }
                                        current = next.getOrThrow(); position = 0
                                    }
                                    val count = minOf(length, current.size - position)
                                    current.copyInto(buffer, offset, position, position + count)
                                    position += count
                                    return count
                                }
                                override fun close() { chunks.close() }
                            }
                        })
                    } finally { chunks.close() }
                }
                uploads[id] = ArtifactUpload(chunks, job)
                if (storageEnded.get()) {
                    uploads.remove(id); chunks.cancel(); job.cancel()
                    error("Container storage transport ended")
                }
                job.start()
                id
            }
            "artifact.chunk" -> {
                val upload = uploads.getValue(args[0] as String)
                val bytes = args[1] as ByteArray
                require(bytes.size in 1..DEFAULT_BUFFER_SIZE) { "Invalid Artifact transfer chunk" }
                try {
                    select<ArtifactIngestResult?> {
                        upload.result.onAwait { it }
                        upload.chunks.onSend(bytes) { null }
                    }
                } catch (failure: kotlinx.coroutines.channels.ClosedSendChannelException) { upload.result.await() }
            }
            "artifact.finish" -> {
                val upload = uploads.getValue(args[0] as String)
                if (args[1] as Boolean) upload.chunks.close() else upload.chunks.close(java.io.IOException("Artifact source failed"))
                try { upload.result.await() } finally { uploads.remove(args[0] as String) }
            }
            "artifact.snapshot" -> store.snapshot(args[0] as ArtifactRef).use { snapshot ->
                val source = (snapshot.source as ContainerFrozenPayload).retainForContainer()
                val id = "payload:${java.util.UUID.randomUUID()}"
                payloads[id] = source
                retainForResult(id, source)
                ContainerArtifactFact(snapshot.ref, snapshot.mediaType, PhysicalPayloadDescriptor(id, source.length, source.digest))
            }
            "artifact.open" -> {
                val reader = payloads.getValue(args[0] as String).open()
                java.util.UUID.randomUUID().toString().also { readers[it] = reader }
            }
            "artifact.read" -> {
                val reader = readers.getValue(args[0] as String)
                val bytes = ByteArray(DEFAULT_BUFFER_SIZE)
                val count = reader.read(bytes, 0, bytes.size)
                if (count < 0) null else bytes.copyOf(count)
            }
            "artifact.close" -> { readers.remove(args[0] as String)?.close(); Unit }
            "artifact.delete" -> store.delete(args[0] as ArtifactRef)
            "artifact.pin" -> store.pin(args[0] as ArtifactRef, args[1] as Boolean)
            else -> error("Unknown Artifact storage operation: $operation")
        }
    }

    override fun close() {
        cancelStorageWork()
        val failures = arrayListOf<Throwable>()
        readers.values.forEach { runCatching(it::close).onFailure(failures::add) }
        readers.clear()
        payloads.values.forEach { runCatching(it::close).onFailure(failures::add) }
        payloads.clear()
        retained = emptyMap(); authorities = emptyMap(); artifactAuthorities = emptyMap(); revisions = emptyMap(); runtime = null
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("Container content owners failed to close", failures)
    }
}

/** Weak, identity based lookup. Values contain paths and keys, never plugin objects. */
internal class ContainerServiceIdentityIndex {
    private data class Value(val contextId: Int, val kind: String, val argument: String?)
    private class Key(value: Any, queue: ReferenceQueue<Any>) : WeakReference<Any>(value, queue) {
        private val hash = System.identityHashCode(value)
        override fun hashCode() = hash
        override fun equals(other: Any?): Boolean =
            this === other || (other is Key && get() != null && get() === other.get())
    }

    private val queue = ReferenceQueue<Any>()
    private val values = HashMap<Key, Value>()
    private val contexts = HashMap<Int, FrozenContextServiceIdentity>()
    private var nextContextId = 1

    @Synchronized
    fun registerContext(exactKey: String, context: ScopedPluginContext): FrozenContextServiceIdentity {
        clean()
        val paths = context.containerServicePaths
        val identity = FrozenContextServiceIdentity(nextContextId++, exactKey,
            FrozenContextServicePaths(paths.settingsFile.toString(), paths.storage.dataRoot.toString(),
                paths.storage.cacheRoot.toString(), paths.storage.temporaryRoot.toString(), paths.resourceRoot.toString()))
        bindContext(identity, context)
        return identity
    }

    @Synchronized
    fun registerRestoredContext(identity: FrozenContextServiceIdentity, context: ScopedPluginContext) {
        clean()
        val existing = contexts[identity.contextId]
        require(existing == null || existing == identity) { "Container context id was rebound to different frozen data" }
        nextContextId = maxOf(nextContextId, identity.contextId + 1)
        bindContext(identity, context)
    }

    private fun bindContext(identity: FrozenContextServiceIdentity, context: ScopedPluginContext) {
        contexts[identity.contextId] = identity
        put(context, identity.contextId, "context", null)
        put(context.operations, identity.contextId, "operations", null)
        put(context.extensions, identity.contextId, "extensions", null)
        put(context.localization, identity.contextId, "localization", null)
        put(context.storage, identity.contextId, "storage", null)
        put(context.files, identity.contextId, "files", null)
        put(context.settings, identity.contextId, "settings", null)
        context.onContainerServicePublished = { kind, service, argument ->
            registerService(identity.contextId, kind, service, argument)
        }
    }

    @Synchronized
    fun registerService(contextId: Int, kind: String, service: Any, argument: String? = null) {
        clean()
        check(contextId in contexts) { "Container service context is not registered" }
        put(service, contextId, kind, argument)
    }

    @Synchronized
    fun lookup(service: Any): ContainerGraphServiceBinding? {
        clean()
        val entry = values.entries.firstOrNull { it.key.get() === service }?.value ?: return null
        val context = contexts[entry.contextId] ?: return null
        return ContainerGraphServiceBinding(0, context.contextId, context.exactKey, entry.kind, entry.argument,
            context.paths.settingsFile, context.paths.dataRoot, context.paths.cacheRoot, context.paths.temporaryRoot,
            context.paths.resourceRoot)
    }

    private fun put(value: Any, contextId: Int, kind: String, argument: String?) {
        values[Key(value, queue)] = Value(contextId, kind, argument)
    }

    private fun clean() {
        while (true) {
            @Suppress("UNCHECKED_CAST")
            val key = queue.poll() as? Key ?: break
            values.remove(key)
        }
    }
}
