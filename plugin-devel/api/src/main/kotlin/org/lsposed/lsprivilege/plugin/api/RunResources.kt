package org.lsposed.lsprivilege.plugin.api

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

data class ExactExtensionRef(
    val module: ModuleIdentity,
    val extensionPointId: String,
    val extensionId: String,
) {
    val plugin: PluginIdentity get() = module.plugin
    init {
        ApiValidation.manifestId(extensionPointId, "extensionPointId")
        ApiValidation.manifestId(extensionId, "extensionId")
    }
}

data class PluginResourceRef(val module: ModuleIdentity, val resourceId: String) {
    val plugin: PluginIdentity get() = module.plugin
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
    val available: Boolean,
) {
    init {
        ApiValidation.text(displayName, "displayName")
        ApiValidation.stableCode(mediaType, "mediaType")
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

interface ArtifactManager {
    fun observe(kind: String): Flow<List<ArtifactRecord>>

    suspend fun import(kind: String): ArtifactRef?

    suspend fun ingest(
        kind: String,
        displayName: String,
        mediaType: String,
        payload: ReadablePayload,
    ): ArtifactIngestResult

    suspend fun open(ref: ArtifactRef): ArtifactReader

    suspend fun export(ref: ArtifactRef): Boolean

    suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot

    suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult
}

sealed interface ArtifactIngestResult {
    data class Committed(val ref: ArtifactRef) : ArtifactIngestResult
    data class Failed(val code: String) : ArtifactIngestResult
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
