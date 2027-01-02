package org.lsposed.lsprivilege.plugin.host

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
internal data class StoredPluginIdentity(val feature: String)

@Serializable
internal data class StoredModuleIdentity(val plugin: StoredPluginIdentity, val artifact: String)

@Serializable
internal data class StoredExactRef(
    val module: StoredModuleIdentity,
    val extensionPointId: String,
    val extensionId: String,
)

@Serializable
internal data class StoredResourceRef(val module: StoredModuleIdentity, val resourceId: String)

internal fun StoredArtifact.requireRunEligible(ref: org.lsposed.lsprivilege.plugin.api.ArtifactRef) {
    require(!deleted && artifactId == ref.id && kind == ref.kind && payloadDigest == ref.digest) {
        "artifact ref does not match the stored record"
    }
}

@Serializable
@androidx.room3.Entity(tableName = "artifacts")
@androidx.room3.ColumnTypeConverters(ArtifactReferenceConverters::class)
internal data class StoredArtifact(
    @androidx.room3.PrimaryKey val artifactId: String,
    val kind: String,
    val payloadDigest: String,
    val displayName: String,
    val mediaType: String,
    val originKind: String,
    val originExtension: StoredExactRef? = null,
    val originResource: StoredResourceRef? = null,
    val originArtifactId: String? = null,
    val objectKey: String? = null,
    val payloadSize: Long = -1,
    val ownerAuthorPackage: String? = null,
    val ownerGroupId: String? = null,
    val ownerPluginId: String? = null,
    val retention: String = "persistent",
    val deleted: Boolean = false,
)


internal class ArtifactReferenceConverters {
    private val json = Json { ignoreUnknownKeys = true }
    @androidx.room3.ColumnTypeConverter
    fun extension(value: String?): StoredExactRef? = value?.let { json.decodeFromString<StoredExactRef>(it) }
    @androidx.room3.ColumnTypeConverter
    fun extension(value: StoredExactRef?): String? = value?.let { json.encodeToString(it) }
    @androidx.room3.ColumnTypeConverter
    fun resource(value: String?): StoredResourceRef? = value?.let { json.decodeFromString<StoredResourceRef>(it) }
    @androidx.room3.ColumnTypeConverter
    fun resource(value: StoredResourceRef?): String? = value?.let { json.encodeToString(it) }
}
