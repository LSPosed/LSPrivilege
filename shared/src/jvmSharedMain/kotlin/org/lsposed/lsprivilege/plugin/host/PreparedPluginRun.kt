package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ArtifactReader
import org.lsposed.lsprivilege.plugin.host.PackageExtensionRef as ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.OperationRef
import org.lsposed.lsprivilege.plugin.api.OperationValue
import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import java.nio.file.Files
import java.nio.file.Path

/** Invocation data transported beside, but not inside, the physical run descriptor. */
class PreparedPluginRunInvocation internal constructor(
    internal val caller: ExactExtensionRef,
    val operation: OperationRef<*, *>,
    val request: OperationValue,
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
 * The descriptor contains physical closure only; [invocation] carries the operation request.
 * All input readers must be fully copied and closed before this object is closed, because closing
 * it releases the frozen installed-directory and artifact owners and prevents opening more inputs.
 */
class PreparedPluginRun private constructor(
    val runId: String,
    descriptorBytes: ByteArray,
    val invocation: PreparedPluginRunInvocation,
    inputs: List<PreparedPluginRunInput>,
    private val physicalOwners: AutoCloseable,
) : AutoCloseable {
    private val encodedDescriptor = descriptorBytes.copyOf()
    private var closed = false

    val descriptorBytes: ByteArray
        get() = encodedDescriptor.copyOf()

    val inputs: List<PreparedPluginRunInput> = java.util.List.copyOf(
        inputs.map { input ->
            input.copy(payload = guardedPayload(input.payload))
        },
    )

    private fun guardedPayload(delegate: ReadablePayload): ReadablePayload = object : ReadablePayload {
        override fun open(): ArtifactReader {
            synchronized(this@PreparedPluginRun) { check(!closed) { "prepared plugin run is closed" } }
            return delegate.open()
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        physicalOwners.close()
    }

    internal companion object {
        fun create(
            runId: String,
            descriptorBytes: ByteArray,
            invocation: PreparedPluginRunInvocation,
            inputs: List<PreparedPluginRunInput>,
            physicalOwners: AutoCloseable,
        ): PreparedPluginRun = PreparedPluginRun(runId, descriptorBytes, invocation, inputs, physicalOwners)
    }
}

internal fun preparePluginRun(snapshot: FrozenRunSnapshot): PreparedPluginRun {
    val parts = snapshot.split()
    try {
        val preparation = parts.physical
        val descriptorBytes = PhysicalRunCarrierCodec.encode(preparation)
        val descriptor = PhysicalRunCarrierCodec.decode(descriptorBytes)
        val facts = descriptor.inputFacts()
        val inputs = buildList {
            preparation.files.forEach { file ->
                add(
                    PreparedPluginRunInput(
                        file.id,
                        file.size,
                        file.sha256,
                        pathPayload(file.source),
                    ),
                )
            }
            preparation.artifacts.forEachIndexed { index, artifact ->
                require(artifact.size >= 0) { "frozen artifact has a negative size" }
                require(artifact.digest == artifact.ref.digest) { "frozen artifact digest differs from its reference" }
                add(
                    PreparedPluginRunInput(
                        "artifact:$index",
                        artifact.size,
                        artifact.digest,
                        artifact.source,
                    ),
                )
            }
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
            parts.invocation.caller,
            parts.invocation.operation,
            parts.invocation.request,
        )
        return PreparedPluginRun.create(preparation.runId, descriptorBytes, invocation, inputs, preparation)
    } catch (failure: Throwable) {
        try {
            parts.physical.close()
        } catch (cleanup: Throwable) {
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

private fun bytesPayload(bytes: ByteArray): ReadablePayload = object : ReadablePayload {
    override fun open(): ArtifactReader {
        val input = bytes.inputStream()
        return object : ArtifactReader {
            override val size: Long = bytes.size.toLong()
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = input.read(buffer, offset, length)
            override fun close() = input.close()
        }
    }
}
