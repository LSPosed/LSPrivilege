package org.lsposed.lsprivilege.firstparty.diagnose

import android.os.Process
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.first
import java.nio.file.Files
import kotlin.reflect.typeOf
import org.lsposed.lsprivilege.plugin.api.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import org.lsposed.lsprivilege.plugin.api.Container
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.container", domains = [ExecutionDomain.APP_UID])
class DiagnoseContainer(private val context: PluginContext) {
    class Codec(private val expectedPid: Int = Process.myPid()) : ResourceCodec<DiagnoseContainerDocument> {
        override fun encode(value: DiagnoseContainerDocument): ByteArray {
            check(Process.myPid() == expectedPid)
            return "${value.containerStamp}|${value.workerPid}".encodeToByteArray()
        }
        override fun decode(bytes: ByteArray): DiagnoseContainerDocument {
            check(Process.myPid() == expectedPid)
            val parts = bytes.decodeToString().split('|')
            return DiagnoseContainerDocument(parts[0], parts[1].toInt())
        }
    }
    private var capturedReference: ResourceRef<DiagnoseContainerDocument>? = null
    private var frozenDocument: ResourceSnapshot<DiagnoseContainerDocument>? = null

    suspend fun prepareFrozenServices(): String {
        context.settings.edit { it[stringPreferencesKey("diagnose.domain.marker")] = "old" }
        Files.write(context.storage.resolveData("domain-marker.txt"), "old".encodeToByteArray())
        val type = ResourceType("diagnose.container.document", typeOf<DiagnoseContainerDocument>(), codec = Codec())
        val value = DiagnoseContainerDocument("before-delete", Process.myPid())
        check(requireNotNull(type.codec).encode(type.defaultContract, value).isNotEmpty())
        val created = context.resourceLibrary.create(type, ResourceCreateRequest(value))
        check(created is ResourceMutationResult.Committed) { "Resource preparation failed: $created" }
        val record = created.record
        frozenDocument = (context.resourceLibrary.snapshot<DiagnoseContainerDocument>(typeOf<DiagnoseContainerDocument>(), record.ref) as ResourceReadResult.Value).value
        check(context.resourceLibrary.delete(record.ref, record.ref.revision) == ResourceDeleteResult.Deleted)
        capturedReference = (context.resourceLibrary.create(type,
            ResourceCreateRequest(DiagnoseContainerDocument("captured-reference", Process.myPid()))) as ResourceMutationResult.Committed).record.ref
        return context.storage.dataRoot.toString()
    }

    suspend fun deleteCapturedResource() {
        val ref = requireNotNull(capturedReference)
        check(context.resourceLibrary.delete(ref, ref.revision) == ResourceDeleteResult.Deleted)
    }

    suspend fun checkNewGeneration() {
        check(context.settings.data.first()[stringPreferencesKey("diagnose.domain.marker")] == "migrated:old")
        check(Files.readAllBytes(context.storage.resolveData("domain-marker.txt")).decodeToString() == "migrated:old")
    }

    suspend fun verifyFrozenServices(container: Container): List<Int> {
        val capturedContext = context
        val settings = context.settings
        val storage = context.storage
        val resources = context.resourceLibrary
        val snapshot = requireNotNull(frozenDocument)
        val reference = requireNotNull(capturedReference)
        val host = Process.myPid()
        val worker = container.execute {
            val pid = Process.myPid()
            check(pid != host)
            val key = stringPreferencesKey("diagnose.domain.marker")
            check(settings === capturedContext.settings)
            check(storage === capturedContext.storage)
            check(settings.data.first()[key] == "old")
            check(Files.readAllBytes(storage.resolveData("domain-marker.txt")).decodeToString() == "old")
            settings.edit { it[key] = "old-written-by-worker" }
            Files.write(storage.resolveData("domain-marker.txt"), "old-written-by-worker".encodeToByteArray())
            check(snapshot.read().containerStamp == "before-delete")
            check((resources.read<DiagnoseContainerDocument>(typeOf<DiagnoseContainerDocument>(), reference)
                as ResourceReadResult.Value).value.containerStamp == "captured-reference")
            check(resources.freeze(reference).bytes.decodeToString().startsWith("captured-reference|"))
            val type = ResourceType("diagnose.container.document", typeOf<DiagnoseContainerDocument>(), codec = Codec(pid))
            val created = (resources.create(type, ResourceCreateRequest(DiagnoseContainerDocument("worker-created", pid))) as ResourceMutationResult.Committed).record
            check((resources.read(type, created.ref, created.ref.revision) as ResourceReadResult.Value).value.workerPid == pid)
            val updated = (resources.update(type, ResourceUpdateRequest(created.ref, created.ref.revision,
                DiagnoseContainerDocument("worker-updated", pid))) as ResourceMutationResult.Committed).record
            check((resources.read<DiagnoseContainerDocument>(typeOf<DiagnoseContainerDocument>(), updated.ref) as ResourceReadResult.Value).value.containerStamp == "worker-updated")
            val fromReader = (resources.read<DiagnoseContainerDocument>(typeOf<DiagnoseContainerDocument>(), 42) as ResourceReadResult.Value).value
            check(fromReader.containerStamp == "reader:42" && fromReader.workerPid == pid)
            check(resources.delete(updated.ref, updated.ref.revision) == ResourceDeleteResult.Deleted)
            pid
        }
        check(context.settings.data.first()[stringPreferencesKey("diagnose.domain.marker")] == "old-written-by-worker")
        check(Files.readAllBytes(context.storage.resolveData("domain-marker.txt")).decodeToString() == "old-written-by-worker")
        check(snapshot.read().containerStamp == "before-delete")
        return listOf(host, worker)
    }

    private var capturedArtifact: ArtifactSnapshot? = null
    private var returnedArtifact: ArtifactSnapshot? = null
    private var capturedPackage: ArtifactSnapshot? = null

    suspend fun prepareFrozenPayloads() {
        val bytes = ByteArray(128 * 1024) { (it % 251).toByte() }
        val input = object : ReadablePayload {
            override fun open(): ArtifactReader {
                val stream = bytes.inputStream()
                return object : ArtifactReader {
                    override val size = bytes.size.toLong()
                    override fun read(buffer: ByteArray, offset: Int, length: Int) = stream.read(buffer, offset, length)
                    override fun close() = stream.close()
                }
            }
        }
        val ref = (context.artifacts.ingest("diagnose.container.frozen", "Frozen", "application/octet-stream", input)
            as ArtifactIngestResult.Committed).ref
        capturedArtifact = context.artifacts.snapshot(ref)
        returnedArtifact = context.artifacts.snapshot(ref)
        check(context.artifacts.delete(ref) == ArtifactDeleteResult.Deleted)
        val packaged = context.artifacts.observe("diagnose.packaged").first().single()
        capturedPackage = context.artifacts.snapshot(packaged.ref)
    }

    suspend fun closeCapturedPayloads() {
        capturedArtifact?.close()
        returnedArtifact?.close()
        capturedPackage?.close()
    }

    data class PayloadReply(val pid: Int, val artifact: ArtifactSnapshot, val packaged: ArtifactSnapshot)

    suspend fun verifyFrozenPayloads(container: Container): List<Int> {
        val original = requireNotNull(capturedArtifact)
        val raw = original.source
        val forReturn = requireNotNull(returnedArtifact)
        val packaged = requireNotNull(capturedPackage)
        val caller = Process.myPid()
        val reply = container.execute {
            check(Process.myPid() != caller)
            check(original.source === raw)
            val first = raw.open()
            val second = raw.open()
            try {
                val a = ByteArray(31)
                val b = ByteArray(31)
                check(first.read(a, 0, a.size) == a.size)
                check(second.read(b, 0, b.size) == b.size && a.contentEquals(b))
                original.close()
                var position = a.size
                val buffer = ByteArray(8192)
                while (true) {
                    val count = first.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    repeat(count) { index -> check(buffer[index] == ((position + index) % 251).toByte()) }
                    position += count
                }
                check(position == 128 * 1024)
            } finally { first.close(); second.close() }
            packaged.source.open().use { check(it.read(ByteArray(1), 0, 1) == 1) }
            PayloadReply(Process.myPid(), forReturn, packaged)
        }
        val gone = runCatching { android.system.Os.kill(reply.pid, 0) }.exceptionOrNull()
        check(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
        reply.artifact.use { snapshot ->
            snapshot.source.open().use { input ->
                var position = 0
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer, 0, buffer.size)
                    if (count < 0) break
                    repeat(count) { index -> check(buffer[index] == ((position + index) % 251).toByte()) }
                    position += count
                }
                check(position.toLong() == snapshot.size)
            }
        }
        reply.packaged.use { snapshot -> snapshot.source.open().use { check(it.read(ByteArray(1), 0, 1) == 1) } }
        return listOf(caller, reply.pid)
    }

    data class LargeReply(val pid: Int, val bytes: ByteArray)

    suspend fun verifyLargeGraph(container: Container): List<Int> {
        val input = ByteArray(android.os.IBinder.getSuggestedMaxIpcSizeBytes() * 4) { (it % 256).toByte() }
        val resources = context.resourceLibrary
        val host = Process.myPid()
        val result = container.execute {
            val pid = Process.myPid()
            check(pid != host)
            input.forEachIndexed { index, value -> check(value == (index % 256).toByte()) }
            coroutineScope {
                List(2) { index -> async {
                    val stamp = "x".repeat(input.size) + index
                    val type = ResourceType("diagnose.container.large-document", typeOf<DiagnoseContainerDocument>(), codec = Codec(pid))
                    val record = (resources.create(type, ResourceCreateRequest(DiagnoseContainerDocument(stamp, pid)))
                        as ResourceMutationResult.Committed).record
                    check(resources.freeze(record.ref).bytes.decodeToString() == "$stamp|$pid")
                    check(resources.delete(record.ref, record.ref.revision) == ResourceDeleteResult.Deleted)
                } }.awaitAll()
            }
            LargeReply(pid, input.reversedArray())
        }
        check(result.bytes.contentEquals(input.reversedArray()))
        return listOf(host, result.pid)
    }

    suspend fun verifyCapturedContext(container: Container): List<Int> {
        val captured = context
        return container.execute {
            captured.settings.data.first()
            listOf(Process.myPid())
        }
    }

    class Node(val text: String, var next: Node? = null)
    data class Reply(val pid: Int, val first: Node, val alias: Node, val optional: String?)

    class Failure(val pid: Int) : IllegalArgumentException("diagnose-remote-failure")

    suspend fun verifyFailure(container: Container): List<Int> {
        val caller = Process.myPid()
        try {
            container.execute { throw Failure(Process.myPid()) }
        } catch (failure: Failure) {
            check(failure.message == "diagnose-remote-failure")
            check(failure.pid != caller)
            check(failure.stackTrace.any { it.className.contains("DiagnoseContainer") })
            return listOf(caller, failure.pid)
        }
    }

    suspend fun verify(container: Container): List<Int> {
        val node = Node("captured")
        node.next = node
        val callerPid = Process.myPid()
        val function: suspend () -> Reply = {
            delay(1)
            check(node.next === node)
            Reply(Process.myPid(), node, node, null)
        }
        val result = container.execute(function)
        check(result.pid != callerPid)
        check(result.first === result.alias && result.first.next === result.first)
        check(result.first !== node && result.first.text == "captured" && result.optional == null)
        return listOf(callerPid, result.pid)
    }
}
