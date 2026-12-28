package org.lsposed.lsprivilege.plugin.host

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import org.lsposed.lsprivilege.plugin.api.*

internal data class ContainerArtifactFact(val ref: ArtifactRef, val mediaType: String, val payload: PhysicalPayloadDescriptor)

/** The captured Host store remains the authority; this adapter only transports its existing operations. */
internal class ContainerArtifactStore(
    private val request: suspend (String, List<Any?>) -> Any?,
    private val materialize: suspend (PhysicalPayloadDescriptor, suspend () -> ByteArray?) -> ContainerFrozenPayload,
) : ArtifactStore {
    override fun observe(kind: String): Flow<List<ArtifactRecord>> = flow {
        val id = request("artifact.observe", listOf(kind)) as String
        var primary: Throwable? = null
        try {
            while (true) {
                @Suppress("UNCHECKED_CAST")
                val records = request("artifact.next", listOf(id)) as List<ArtifactRecord>
                emit(records)
            }
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally { closeRequest("artifact.unsubscribe", id, primary) }
    }

    override suspend fun ingest(kind: String, displayName: String, mediaType: String,
        payload: ReadablePayload): ArtifactIngestResult {
        require(kind.isNotBlank() && displayName.isNotBlank() && mediaType.isNotBlank()) { "artifact ingest metadata must not be blank" }
        var id: String? = null
        var finishing = false
        try {
            payload.open().use { input ->
                val upload = request("artifact.ingest", listOf(kind, displayName, mediaType, input.size)) as String
                id = upload
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = input.read(buffer, 0, buffer.size)
                    currentCoroutineContext().ensureActive()
                    if (count < 0) break
                    if (count == 0) continue
                    require(count <= buffer.size) { "Artifact reader returned an invalid count" }
                    val early = request("artifact.chunk", listOf(upload, buffer.copyOf(count))) as ArtifactIngestResult?
                    if (early != null) break
                }
            }
            finishing = true
            return request("artifact.finish", listOf(requireNotNull(id), true)) as ArtifactIngestResult
        } catch (failure: Throwable) {
            val result = id?.takeUnless { finishing }?.let { upload ->
                try { withContext(NonCancellable) { request("artifact.finish", listOf(upload, false)) as ArtifactIngestResult } }
                catch (cleanup: Throwable) {
                    failure.addSuppressed(cleanup)
                    if (failure is CancellationException) throw failure
                    throw RunInfrastructureFailure("Artifact source failed and its Host outcome is unavailable", failure)
                }
            }
            if (failure is CancellationException || failure is RunInfrastructureFailure) throw failure
            return result ?: ArtifactIngestResult.Failed("ARTIFACT_INGEST_FAILED")
        }
    }

    override suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot {
        val fact = request("artifact.snapshot", listOf(ref)) as ContainerArtifactFact
        val reader = request("artifact.open", listOf(fact.payload.id)) as String
        var primary: Throwable? = null
        val source = try {
            materialize(fact.payload) { request("artifact.read", listOf(reader)) as ByteArray? }
        } catch (failure: Throwable) { primary = failure; throw failure }
        finally { closeRequest("artifact.close", reader, primary) }
        return ContainerArtifactSnapshot(fact.ref, fact.mediaType, source)
    }

    override suspend fun open(ref: ArtifactRef): ArtifactReader = snapshot(ref).use { it.source.open() }
    override suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult = request("artifact.delete", listOf(ref)) as ArtifactDeleteResult
    override suspend fun pin(ref: ArtifactRef, pinned: Boolean): ArtifactPinResult =
        request("artifact.pin", listOf(ref, pinned)) as ArtifactPinResult

    private suspend fun closeRequest(operation: String, id: String, primary: Throwable?) {
        try { withContext(NonCancellable) { request(operation, listOf(id)) } }
        catch (cleanup: Throwable) { if (primary == null) throw cleanup else primary.addSuppressed(cleanup) }
    }
}
