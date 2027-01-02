package org.lsposed.lsprivilege.plugin.host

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
    val contextId: String,
    val exactKey: String,
    val paths: FrozenContextServicePaths,
)

class ContainerCapturedServiceOwner internal constructor(
    private var origins: Map<Int, PluginRuntimeSet>,
    servicesById: Map<Int, Any>,
    bindings: Map<Int, ContainerGraphServiceBinding>,
    references: List<org.lsposed.lsprivilege.plugin.api.ResourceRef<*>>,
    receivers: Map<Int, Any>,
    callerContext: kotlin.coroutines.CoroutineContext,
    private val retainForResult: (String, ContainerFrozenPayload) -> Unit,
) : AutoCloseable {
    @Volatile private var retained = servicesById.toMap()
    @Volatile private var receivers = receivers.toMap()
    private var callerContext = callerContext.minusKey(Job)
    private var artifactAuthorities = bindings.values.mapNotNull { binding ->
        when (val value = retained[binding.id]) {
            is PluginContext -> ({ value.artifacts })
            is ArtifactStore -> ({ value })
            else -> null
        }?.let { (binding.graphId to binding.contextId) to it }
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
    private var authorities: Map<Pair<Int, String>, () -> FileResourceLibrary> = bindings.values.mapNotNull { binding ->
        val library = when (val value = retained[binding.id]) {
            is org.lsposed.lsprivilege.plugin.api.PluginContext -> ({ resourceStorageAuthority(value.resourceLibrary) })
            is org.lsposed.lsprivilege.plugin.api.ResourceLibrary -> ({ resourceStorageAuthority(value) })
            else -> null
        }
        library?.let { (binding.graphId to binding.contextId) to it }
    }.toMap()
    private var revisions: Map<Pair<Int, String>, Map<org.lsposed.lsprivilege.plugin.api.ResourceRef<*>, ContainerResourceRevision>> =
        kotlinx.coroutines.runBlocking {
            val captured = if (references.isEmpty()) emptyMap() else authorities.mapValues { (_, authority) -> references.distinct().mapNotNull { ref ->
                authority().captureContainerReference(ref)?.let { ref to it }
            }.toMap() }
            captured
        }

    internal suspend fun transfer(target: ContainerTransferTarget, arguments: ContainerObjectGraph): ContainerExecutionResult {
        check(!storageEnded.get()) { "Container Transfer transport ended" }
        return withContext(callerContext) {
            ContainerGraphCodec(origins = LinkedHashMap(origins)).use { codec ->
                val receiverType = codec.transferType(target.receiverType)
                val receiver = if (target.receiverId != null) receivers[target.receiverId]
                    ?: throw RunInfrastructureFailure("TransferReceiverMissing: ${target.receiverId}")
                else transferSingleton(receiverType)
                    ?: throw RunInfrastructureFailure("TransferSingletonMissing: ${receiverType.name}")
                require(receiver.javaClass === receiverType) { "TransferReceiverTypeMismatch: ${receiverType.name}" }
                val owner = codec.transferType(target.ownerType)
                val args = codec.decode(arguments) as? Array<*>
                    ?: throw RunInfrastructureFailure("TransferArgumentsInvalid: ${target.method}")
                @Suppress("UNCHECKED_CAST")
                transferOutcome(codec) { invokeTransfer(receiver, owner, target.method, target.descriptor, args as Array<Any?>) }
            }
        }
    }

    internal suspend fun storage(graphId: Int, contextId: String, operation: String, arguments: ContainerObjectGraph,
        scope: CoroutineScope): ContainerObjectGraph {
        require(arguments.services.isEmpty() && arguments.types.all { it.source == "host" }) {
            "Container storage requests may contain only storage facts"
        }
        val codec = ContainerGraphCodec(origins = LinkedHashMap(origins))
        @Suppress("UNCHECKED_CAST")
        val args = codec.decode(arguments) as List<Any?>
        if (operation.startsWith("artifact.")) return codec.encode(artifactRequest(graphId to contextId, operation, args, scope))
        val authority = authorities[graphId to contextId]?.invoke() ?: error("Captured Resource authority is missing or closed")
        val captures = revisions[graphId to contextId].orEmpty()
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

    private suspend fun artifactRequest(contextId: Pair<Int, String>, operation: String, args: List<Any?>,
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
        retained = emptyMap(); receivers = emptyMap(); callerContext = kotlin.coroutines.EmptyCoroutineContext
        authorities = emptyMap(); artifactAuthorities = emptyMap(); revisions = emptyMap(); origins = emptyMap()
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("Container content owners failed to close", failures)
    }
}

/** The service keeps its original Context alive without a process-wide object registry. */
internal interface CapturedContextService {
    val containerContext: ScopedPluginContext
    val containerModule: ScopedPluginModule? get() = null
    val containerServiceKind: String
    val containerServiceArgument: String? get() = null

    fun containerBinding(): ContainerGraphServiceBinding {
        val context = containerContext
        val paths = containerModule?.containerServicePaths
        return ContainerGraphServiceBinding(0, context.containerContextId, context.containerExactKey,
            containerServiceKind, containerServiceArgument, paths?.settingsFile?.toString().orEmpty(), paths?.storage?.dataRoot?.toString().orEmpty(),
            paths?.storage?.cacheRoot?.toString().orEmpty(), paths?.storage?.temporaryRoot?.toString().orEmpty(), context.containerResourceRoot.toString(),
            moduleLocation = containerModule?.location)
    }
}

internal class CapturedOperations(
    override val containerContext: ScopedPluginContext,
    internal val delegate: Operations,
) : Operations by delegate, CapturedContextService {
    override val containerServiceKind = "operations"
}

internal class CapturedExtensions(
    override val containerContext: ScopedPluginContext,
    internal val delegate: ExtensionArea,
) : ExtensionArea by delegate, CapturedContextService {
    override val containerServiceKind = "extensions"
}

internal class CapturedLocalization(
    override val containerContext: ScopedPluginContext,
    internal val delegate: PluginLocalization,
) : PluginLocalization by delegate, CapturedContextService {
    override val containerServiceKind = "localization"
}

internal class CapturedStorage(
    override val containerModule: ScopedPluginModule,
    internal val delegate: PluginStorage,
) : PluginStorage by delegate, CapturedContextService {
    override val containerContext get() = containerModule.containerContext
    override val containerServiceKind = "storage"
}

internal class CapturedFiles(
    override val containerContext: ScopedPluginContext,
    internal val delegate: PluginFiles,
) : PluginFiles by delegate, CapturedContextService {
    override val containerServiceKind = "files"
}

internal class CapturedSettings(
    override val containerModule: ScopedPluginModule,
    internal val delegate: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>,
) : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> by delegate, CapturedContextService {
    override val containerContext get() = containerModule.containerContext
    override val containerServiceKind = "settings"
}

internal class CapturedResource(
    override val containerContext: ScopedPluginContext,
    internal val delegate: ResourceLibrary,
) : HostManagedResourceLibrary by (delegate as HostManagedResourceLibrary),
    HostResourceExportSnapshots by (delegate as HostResourceExportSnapshots), CapturedContextService {
    override val containerServiceKind = "resource"
}

internal class CapturedArtifacts(
    override val containerContext: ScopedPluginContext,
    internal val delegate: ArtifactStore,
) : ArtifactStore by delegate, CapturedContextService {
    override val containerServiceKind = "artifacts"
}

internal class CapturedLogger(
    override val containerModule: ScopedPluginModule,
    internal val delegate: org.apache.logging.log4j.Logger,
    override val containerServiceArgument: String,
) : org.apache.logging.log4j.Logger by delegate, CapturedContextService {
    override val containerContext get() = containerModule.containerContext
    override val containerServiceKind = "logger"
}
