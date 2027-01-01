package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ArtifactReader
import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import java.nio.file.Files
import java.nio.file.Path

/** Invocation data transported beside, but not inside, the physical run descriptor. */
data class PreparedPluginRunInvocation(
    val graph: ContainerObjectGraph,
)

/** One byte source named by the physical descriptor's stable input facts. */
data class PreparedPluginRunInput(
    val id: String,
    val size: Long,
    val sha256: String,
    val payload: ReadablePayload,
)

/**
 * Host integration object for launching one already-frozen run in another execution owner.
 * The descriptor contains physical closure only; [invocation] carries the captured callable graph.
 * All input readers must be fully copied and closed before this object is closed, because closing
 * it releases the frozen installed-directory and artifact owners and prevents opening more inputs.
 */
class PreparedPluginRun private constructor(
    val runId: String,
    descriptorBytes: ByteArray,
    invocation: PreparedPluginRunInvocation,
    inputs: List<PreparedPluginRunInput>,
    private val physicalOwners: AutoCloseable,
    private var executionServiceOwner: ContainerCapturedServiceOwner?,
) : AutoCloseable {
    private val encodedDescriptor = descriptorBytes.copyOf()
    private val frozenInvocation = invocation.snapshot()
    val invocation: PreparedPluginRunInvocation get() = frozenInvocation.snapshot()

    private var physicalClosed = false

    val descriptorBytes: ByteArray
        get() = encodedDescriptor.copyOf()

    val inputs: List<PreparedPluginRunInput> = java.util.List.copyOf(
        inputs.map { input ->
            input.copy(payload = guardedPayload(input.payload))
        },
    )

    private fun guardedPayload(delegate: ReadablePayload): ReadablePayload = object : ReadablePayload {
        override fun open(): ArtifactReader {
            synchronized(this@PreparedPluginRun) { check(!physicalClosed) { "prepared plugin run is closed" } }
            return delegate.open()
        }
    }

    internal suspend fun resourceStorage(graphId: Int, contextId: String, operation: String, arguments: ContainerObjectGraph,
        scope: kotlinx.coroutines.CoroutineScope): ContainerObjectGraph =
        requireNotNull(executionServiceOwner) { "Container service owner has ended" }.storage(graphId, contextId, operation, arguments, scope)

    internal fun cancelStorageWork() { executionServiceOwner?.cancelStorageWork() }

    internal suspend fun transfer(target: ContainerTransferTarget, arguments: ContainerObjectGraph): ContainerExecutionResult =
        requireNotNull(executionServiceOwner) { "Container Transfer owner has ended" }.transfer(target, arguments)

    @Synchronized
    fun closePhysical() {
        if (physicalClosed) return
        physicalClosed = true
        physicalOwners.close()
    }

    @Synchronized
    fun closeExecutionServices() {
        val owner = executionServiceOwner ?: return
        executionServiceOwner = null
        owner.close()
    }

    @Synchronized
    fun detachExecutionServiceOwner(): AutoCloseable? =
        executionServiceOwner.also { executionServiceOwner = null }

    override fun close() {
        var failure: Throwable? = null
        try { closePhysical() } catch (error: Throwable) { failure = error }
        try { closeExecutionServices() } catch (error: Throwable) {
            if (failure == null) failure = error else failure!!.addSuppressed(error)
        }
        failure?.let { throw it }
    }

    internal companion object {
        fun create(
            runId: String,
            descriptorBytes: ByteArray,
            invocation: PreparedPluginRunInvocation,
            inputs: List<PreparedPluginRunInput>,
            physicalOwners: AutoCloseable,
            executionServiceOwner: ContainerCapturedServiceOwner?,
        ): PreparedPluginRun = PreparedPluginRun(runId, descriptorBytes, invocation, inputs, physicalOwners, executionServiceOwner)
    }
}

internal fun preparePluginRun(snapshot: FrozenRunSnapshot): PreparedPluginRun {
    val parts = snapshot.split()
    try {
        val preparation = parts.physical
        val descriptorBytes = PhysicalRunCarrierCodec.encode(preparation)
        val descriptor = PhysicalRunCarrierCodec.decode(descriptorBytes)
        val facts = descriptor.inputFacts()
        val inputs = facts.map { (id, fact) ->
            PreparedPluginRunInput(id, fact.first, fact.second,
                preparation.payloads[id] ?: pathPayload(preparation.sources.getValue(id)))
        }
        require(inputs.map { it.id }.toSet().size == inputs.size) { "prepared run has duplicate input ids" }
        require(facts.keys == inputs.mapTo(linkedSetOf()) { it.id }) {
            "prepared input set differs from the physical descriptor"
        }
        inputs.forEach { input ->
            val fact = facts.getValue(input.id)
            require(fact.first == input.size && fact.second == input.sha256) {
                "prepared input facts differ from the physical descriptor: ${input.id}"
            }
        }
        val invocation = PreparedPluginRunInvocation(
            parts.invocation.graph,
        )
        return PreparedPluginRun.create(preparation.runId, descriptorBytes, invocation, inputs, preparation,
            parts.invocation.serviceOwner)
    } catch (failure: Throwable) {
        try {
            parts.physical.close()
        } catch (cleanup: Throwable) {
            failure.addSuppressed(cleanup)
        }
        try { parts.invocation.serviceOwner?.close() } catch (cleanup: Throwable) {
            failure.addSuppressed(cleanup)
        }
        throw failure
    }
}

private fun pathPayload(path: Path): ReadablePayload = object : ReadablePayload {
    override fun open(): ArtifactReader {
        val input = Files.newInputStream(path)
        return object : ArtifactReader {
            override val size: Long = Files.size(path)
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = input.read(buffer, offset, length)
            override fun close() = input.close()
        }
    }
}

private fun PreparedPluginRunInvocation.snapshot() = copy(graph = graph.copy(types = graph.types.toList(), bytes = graph.bytes.copyOf(), services = graph.services.toList()))
