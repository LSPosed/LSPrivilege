package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import org.lsposed.lsprivilege.plugin.api.ArtifactRef
import org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot
import org.lsposed.lsprivilege.plugin.api.ArtifactReader
import java.nio.file.Files
import java.nio.file.Path
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ResourceExportView
import org.lsposed.lsprivilege.plugin.api.ResourceContractId

/** Only SDK-frozen content implements this; arbitrary plugin payload code remains ordinary code. */
internal interface ContainerFrozenPayload : ReadablePayload, AutoCloseable {
    val length: Long
    val digest: String
    fun retainForContainer(): ContainerFrozenPayload
}

internal data class CapturedContainerPayload(
    val id: String,
    val payload: ContainerFrozenPayload,
) {
    fun physicalFact() = PhysicalPayloadDescriptor(id, payload.length, payload.digest)
}

internal class ContainerArtifactSnapshot(
    override val ref: ArtifactRef,
    override val mediaType: String,
    override val source: ContainerFrozenPayload,
) : ArtifactSnapshot {
    override val size get() = source.length
    override val digest get() = source.digest
    override fun close() = source.close()
}

internal sealed interface ContainerFrozenExportSource {
    val payload: ContainerFrozenPayload
}

internal class ContainerResourceExportSource(
    override val ref: ResourceRef<*>,
    override val view: ResourceExportView,
    override val contract: ResourceContractId,
    override val mediaType: String,
    override val suggestedName: String,
    override val payload: ContainerFrozenPayload,
) : ContainerFrozenExportSource, FrozenExportSource.Resource {
    override val length get() = payload.length
    override val digest get() = payload.digest
    override fun close() = payload.close()
}

internal class ContainerArtifactExportSource(
    override val ref: ArtifactRef,
    override val mediaType: String,
    override val suggestedName: String,
    override val payload: ContainerFrozenPayload,
) : ContainerFrozenExportSource, FrozenExportSource.Artifact {
    override fun close() = payload.close()
}

internal class ContainerRunResultExportSource(
    override val runId: String,
    override val descriptor: String,
    override val mediaType: String,
    override val suggestedName: String,
    override val payload: ContainerFrozenPayload,
) : ContainerFrozenExportSource, FrozenExportSource.RunResult {
    override fun close() = payload.close()
}

/** A verified input in the existing physical workspace, not a second content repository. */
internal class MaterializedContainerPayload(
    private val id: String,
    private val path: Path,
    override val length: Long,
    override val digest: String,
    private val materialOwner: Any,
) : ContainerFrozenPayload {
    private var closed = false

    @Synchronized
    internal fun identityForContainer(): String {
        check(!closed) { "frozen payload is closed" }
        return id
    }

    @Synchronized
    override fun open(): ArtifactReader {
        check(!closed) { "frozen payload is closed" }
        val input = Files.newInputStream(path)
        val owner = materialOwner
        return object : ArtifactReader {
            override val size = length
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                try { input.read(buffer, offset, length) } finally { java.lang.ref.Reference.reachabilityFence(owner) }
            override fun close() = input.close()
        }
    }

    @Synchronized
    override fun retainForContainer(): ContainerFrozenPayload {
        check(!closed) { "frozen payload is closed" }
        return MaterializedContainerPayload(id, path, length, digest, materialOwner)
    }

    @Synchronized override fun close() { closed = true }
}
