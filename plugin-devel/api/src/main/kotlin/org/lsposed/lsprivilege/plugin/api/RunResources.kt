package org.lsposed.lsprivilege.plugin.api

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

data class ExactExtensionRef(
    val module: ModuleIdentity,
    val extensionPointId: String,
    val extensionId: String,
) {
    init {
        ApiValidation.manifestId(extensionPointId, "extensionPointId")
        ApiValidation.manifestId(extensionId, "extensionId")
    }
}

data class StableExtensionRef(
    val plugin: PluginCoordinate,
    val moduleId: String,
    val extensionPointId: String,
    val extensionId: String,
) {
    init {
        ApiValidation.manifestId(moduleId, "moduleId")
        ApiValidation.manifestId(extensionPointId, "extensionPointId")
        ApiValidation.manifestId(extensionId, "extensionId")
    }
}

data class PluginResourceRef(
    val module: ModuleIdentity,
    val resourceId: String,
) {
    init { ApiValidation.manifestId(resourceId, "resourceId") }
}

@Serializable
data class ArtifactRef(
    val id: String,
    val kind: String,
    val digest: String,
) {
    init {
        ApiValidation.stableCode(id, "id")
        ApiValidation.stableCode(kind, "kind")
        ApiValidation.sha256(digest)
    }
}

sealed interface ArtifactOrigin {
    data class Package(val resource: PluginResourceRef) : ArtifactOrigin
    data class UserImport(val importer: ExactExtensionRef?) : ArtifactOrigin
    data class UserCreated(val owner: ExactExtensionRef?) : ArtifactOrigin
    data class Derived(
        val source: ArtifactRef,
        val producer: ExactExtensionRef,
    ) : ArtifactOrigin
}

data class ArtifactRecord(
    val ref: ArtifactRef,
    val origin: ArtifactOrigin,
    val displayName: String,
    val mediaType: String,
    val size: Long,
    val owner: PluginCoordinate?,
    val retention: ArtifactRetention,
    val availability: ArtifactAvailability,
) {
    init {
        ApiValidation.text(displayName, "displayName")
        ApiValidation.stableCode(mediaType, "mediaType")
        require(size >= 0) { "artifact size must not be negative" }
    }

    val available: Boolean get() = availability is ArtifactAvailability.Available
}

enum class ArtifactRetention {
    PACKAGE,
    PERSISTENT,
    PINNED,
}

sealed interface ArtifactAvailability {
    data object Available : ArtifactAvailability

    data class Unavailable(val reason: String) : ArtifactAvailability {
        init {
            ApiValidation.technicalDetail(reason)
        }
    }
}

sealed interface ArtifactDeleteResult {
    data object Deleted : ArtifactDeleteResult

    data class Conflict(val reason: String) : ArtifactDeleteResult {
        init {
            ApiValidation.technicalDetail(reason)
        }
    }

    data class Missing(val artifactId: String) : ArtifactDeleteResult {
        init {
            ApiValidation.stableCode(artifactId, "artifactId")
        }
    }
}

interface ArtifactReader : AutoCloseable {
    val size: Long

    fun read(buffer: ByteArray, offset: Int, length: Int): Int
}

interface ArtifactWriter : AutoCloseable {
    fun write(buffer: ByteArray, offset: Int, length: Int)

    fun finish(): Long
}

interface ReadablePayload {
    fun open(): ArtifactReader
}

interface ArtifactSnapshot : AutoCloseable {
    val ref: ArtifactRef
    val mediaType: String
    val size: Long
    val digest: String
    val source: ReadablePayload
}

interface ArtifactStore {
    fun observe(kind: String): Flow<List<ArtifactRecord>>

    suspend fun ingest(
        kind: String,
        displayName: String,
        mediaType: String,
        payload: ReadablePayload,
    ): ArtifactIngestResult

    suspend fun open(ref: ArtifactRef): ArtifactReader

    suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot

    suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult

    suspend fun pin(ref: ArtifactRef, pinned: Boolean): ArtifactPinResult
}

sealed interface ArtifactIngestResult {
    data class Committed(val ref: ArtifactRef) : ArtifactIngestResult
    data class Failed(val code: String) : ArtifactIngestResult
}

sealed interface ArtifactPinResult {
    data class Updated(val record: ArtifactRecord) : ArtifactPinResult
    data class Missing(val artifactId: String) : ArtifactPinResult
    data class Conflict(val reason: String) : ArtifactPinResult
}

enum class ResourceExportView { CURRENT_CONTENT, ORIGINAL_SOURCE }

sealed interface FrozenExportSource : AutoCloseable {
    val mediaType: String
    val suggestedName: String
    val payload: ReadablePayload

    interface Resource : FrozenExportSource {
        val ref: ResourceRef<*>
        val view: ResourceExportView
        val contract: ResourceContractId
        val digest: String
        val length: Long
    }

    interface Artifact : FrozenExportSource {
        val ref: ArtifactRef
    }

    interface RunResult : FrozenExportSource {
        val runId: String
        val descriptor: String
    }
}

interface ExportSink : AutoCloseable {
    val destinationFact: String
    fun writer(): ArtifactWriter
}

@ExtensionPoint(id = "lsprivilege.exporter", cardinality = ExtensionCardinality.MULTIPLE)
interface Exporter {
    suspend fun export(source: FrozenExportSource, sink: ExportSink): ExportWriteResult
}

sealed interface ExportWriteResult {
    data class Completed(val bytesWritten: Long) : ExportWriteResult
    data class Failed(val code: String, val partial: Boolean) : ExportWriteResult
}

interface RunArtifact {
    val ref: ArtifactRef
    val verifiedPath: String
}

enum class FrozenRefStatus {
    MATCH,
    MISSING,
    TYPE_MISMATCH,
    REVISION_MISMATCH,
    DIGEST_MISMATCH,
}

interface RunResources {
    val executionDomain: ExecutionDomain

    fun checkArtifact(ref: ArtifactRef): FrozenRefStatus

    fun checkResource(ref: ResourceRef<*>): FrozenRefStatus

    fun artifact(ref: ArtifactRef): RunArtifact

    fun <T : Any> resource(ref: ResourceRef<T>, decode: (ByteArray) -> T): T
}

interface RunSessionStopHandler {
    fun requestStop()
}
