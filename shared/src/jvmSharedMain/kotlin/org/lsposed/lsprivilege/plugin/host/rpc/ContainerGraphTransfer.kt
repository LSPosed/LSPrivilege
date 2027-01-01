package org.lsposed.lsprivilege.plugin.host.rpc

import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.lsposed.lsprivilege.plugin.host.ContainerGraphServiceBinding
import org.lsposed.lsprivilege.plugin.host.ContainerGraphType
import org.lsposed.lsprivilege.plugin.host.ContainerObjectGraph

@Serializable
internal data class ContainerGraphPart(
    val sequence: Int,
    val headerLength: Int,
    val bodyLength: Int,
    val header: Boolean,
    val bytes: ByteArray,
    val last: Boolean,
)

@Serializable
private data class ContainerGraphHeader(
    val types: List<ContainerGraphType>,
    val services: List<ContainerGraphServiceBinding>,
)

/** Per-execution transport state. Acknowledgement bounds queued data to one part per graph. */
internal class ContainerGraphTransfer(
    private val sendPart: suspend (Long, ContainerGraphPart) -> Unit,
    private val sendAcknowledgement: suspend (Long, Int) -> Unit,
) : AutoCloseable {
    private val acknowledgements = ConcurrentHashMap<Pair<Long, Int>, CompletableDeferred<Unit>>()
    private val receiving = ConcurrentHashMap<Long, Assembly>()
    private val cancelled = ConcurrentHashMap.newKeySet<Long>()
    @Volatile private var closed = false

    suspend fun send(id: Long, graph: ContainerObjectGraph) {
        val header = Json.encodeToString(ContainerGraphHeader(graph.types, graph.services)).encodeToByteArray()
        var sequence = 0
        suspend fun part(bytes: ByteArray, isHeader: Boolean, last: Boolean) {
            checkActive(id)
            val key = id to sequence
            val acknowledgement = CompletableDeferred<Unit>()
            check(acknowledgements.putIfAbsent(key, acknowledgement) == null) { "Duplicate outgoing graph part" }
            try {
                checkActive(id)
                sendPart(id, ContainerGraphPart(sequence++, header.size, graph.bytes.size, isHeader, bytes, last))
                acknowledgement.await()
            } finally { acknowledgements.remove(key) }
        }
        var offset = 0
        while (offset < header.size) {
            val end = minOf(offset + PART_BYTES, header.size)
            part(header.copyOfRange(offset, end), true, false)
            offset = end
        }
        offset = 0
        do {
            val end = minOf(offset + PART_BYTES, graph.bytes.size)
            part(graph.bytes.copyOfRange(offset, end), false, end == graph.bytes.size)
            offset = end
        } while (offset < graph.bytes.size)
    }

    fun acknowledge(id: Long, sequence: Int) {
        acknowledgements[id to sequence]?.complete(Unit)
    }

    suspend fun receive(id: Long, part: ContainerGraphPart) {
        require(part.bytes.size <= PART_BYTES) { "Oversized Container graph part" }
        synchronized(receiving) {
            if (!closed && id !in cancelled) {
                val assembly = receiving.getOrPut(id) {
                    require(part.sequence == 0 && part.headerLength > 0 && part.bodyLength >= 0)
                    Assembly(part.headerLength, part.bodyLength)
                }
                assembly.accept(part)
            }
        }
        sendAcknowledgement(id, part.sequence)
    }

    fun take(id: Long): ContainerObjectGraph = synchronized(receiving) {
        val assembly = checkNotNull(receiving.remove(id)) { "Missing received Container graph" }
        check(assembly.complete) { "Container graph is incomplete" }
        val header = Json.decodeFromString<ContainerGraphHeader>(assembly.header.decodeToString())
        ContainerObjectGraph(header.types, assembly.body, header.services)
    }

    fun discard(id: Long) { synchronized(receiving) { receiving.remove(id) } }

    fun cancel(id: Long) {
        synchronized(receiving) { cancelled += id; receiving.remove(id) }
        acknowledgements.filterKeys { it.first == id }.values.forEach { it.cancel() }
    }

    fun isCancelled(id: Long): Boolean = id in cancelled

    private fun checkActive(id: Long) {
        if (closed || id in cancelled) throw kotlinx.coroutines.CancellationException("Container graph request cancelled: $id")
    }

    override fun close() {
        closed = true
        acknowledgements.values.forEach { it.cancel() }
        acknowledgements.clear()
        synchronized(receiving) { receiving.clear() }
        cancelled.clear()
    }

    private class Assembly(headerLength: Int, bodyLength: Int) {
        val header = ByteArray(headerLength)
        val body = ByteArray(bodyLength)
        var complete = false
        private var sequence = 0
        private var headerOffset = 0
        private var bodyOffset = 0

        fun accept(part: ContainerGraphPart) {
            check(!complete && part.sequence == sequence++) { "Out-of-order Container graph part" }
            require(part.headerLength == header.size && part.bodyLength == body.size)
            if (part.header) {
                require(bodyOffset == 0 && !part.last && part.bytes.isNotEmpty())
                require(part.bytes.size <= header.size - headerOffset)
                part.bytes.copyInto(header, headerOffset)
                headerOffset += part.bytes.size
            } else {
                require(headerOffset == header.size && part.bytes.size <= body.size - bodyOffset)
                part.bytes.copyInto(body, bodyOffset)
                bodyOffset += part.bytes.size
                require(part.last == (bodyOffset == body.size))
                complete = part.last
            }
        }
    }

    private companion object {
        // JSON encodes signed bytes as numbers; leave room for its envelope and UTF-16 Parcel text.
        // The existing Android transport still measures and enforces every actual encoded parcel.
        const val PART_BYTES = 1024
    }
}
