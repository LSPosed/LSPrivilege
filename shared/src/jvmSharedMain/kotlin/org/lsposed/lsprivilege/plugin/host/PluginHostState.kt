package org.lsposed.lsprivilege.plugin.host

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.int

internal class PluginSelectionStore(private val root: Path) {
    private val selectionsRoot = root.resolve("selections")
    private val featureStatePath = selectionsRoot.resolve("feature-state.json")
    private val json = Json { ignoreUnknownKeys = false }

    fun readFeatureManagementDiagnostic(): FeatureManagementDiagnostic = PluginStoreTransactionLock.withLock(root) {
        try {
            if (Files.exists(selectionsRoot, LinkOption.NOFOLLOW_LINKS)) {
                require(Files.isDirectory(selectionsRoot, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(selectionsRoot)) {
                    "selection root is not a regular directory"
                }
            }
            if (Files.notExists(featureStatePath, LinkOption.NOFOLLOW_LINKS)) {
                return@withLock FeatureManagementDiagnostic.Missing
            }
            require(Files.isRegularFile(featureStatePath, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(featureStatePath)) {
                "Feature management state is not a regular file"
            }
            val document = json.parseToJsonElement(featureStatePath.readUtf8Text()).jsonObject
            require(document.keys == setOf("schemaVersion", "enabled", "withdrawn") || document.keys == setOf("schemaVersion", "enabled", "withdrawn", "revision")) { "unexpected Feature management state fields" }
            val version = document.getValue("schemaVersion").jsonPrimitive
            require(!version.isString && version.int in 1..2) { "unsupported Feature management state version" }
            fun identities(field: String): Set<InstalledFeatureIdentity> {
                val identities = document.getValue(field).jsonArray.map { element ->
                    val entry = element.jsonObject
                    val identityField = if (version.int == 1) "featureId" else "release"
                    require(entry.keys == setOf("archiveSha256", identityField)) { "unexpected plugin release installation fields" }
                    require(entry.getValue("archiveSha256").jsonPrimitive.isString && entry.getValue(identityField).jsonPrimitive.isString) {
                        "Plugin release installation fields must be strings"
                    }
                    InstalledFeatureIdentity(
                        entry.getValue("archiveSha256").jsonPrimitive.content,
                        projectReleaseFromStored(entry.getValue(identityField).jsonPrimitive.content),
                    )
                }
                require(identities.distinct().size == identities.size) { "duplicate Feature installation in $field" }
                return identities.toSet()
            }
            FeatureManagementDiagnostic.Valid(FeatureManagementState(identities("enabled"), identities("withdrawn"), document["revision"]?.jsonPrimitive?.long ?: 0))
        } catch (error: Exception) {
            FeatureManagementDiagnostic.Corrupt(error.message ?: error::class.java.simpleName)
        }
    }

    fun featureManagementForMutation(): FeatureManagementState = when (val diagnostic = readFeatureManagementDiagnostic()) {
        is FeatureManagementDiagnostic.Valid -> diagnostic.state
        FeatureManagementDiagnostic.Missing -> FeatureManagementState()
        is FeatureManagementDiagnostic.Corrupt -> error("Feature management state is corrupt: ${diagnostic.reason}")
    }

    fun updateFeatureManagement(transform: (FeatureManagementState) -> FeatureManagementState) = PluginStoreTransactionLock.withLock(root) {
        val previous = featureManagementForMutation()
        val next = transform(previous)
        if (next == previous) return@withLock
        fun entries(identities: Set<InstalledFeatureIdentity>): JsonArray = JsonArray(
            identities.sortedWith(compareBy<InstalledFeatureIdentity> { it.archiveSha256 }.thenBy { it.featureId.toString() })
                .map { entry -> JsonObject(mapOf(
                    "archiveSha256" to JsonPrimitive(entry.archiveSha256),
                    "release" to JsonPrimitive(entry.release.storedReleaseKey()),
                )) },
        )
        atomicWrite(featureStatePath, JsonObject(mapOf(
            "schemaVersion" to JsonPrimitive(2),
            "revision" to JsonPrimitive(Math.addExact(previous.revision, 1)),
            "enabled" to entries(next.enabled),
            "withdrawn" to entries(next.withdrawn),
        )).toString().encodeToByteArray())
    }

    fun setFeatureEnabled(identity: InstalledFeatureIdentity, enabled: Boolean) = updateFeatureManagement { state ->
        require(!enabled || identity !in state.withdrawn) { "cannot enable a withdrawn Feature installation; explicitly reinstall it" }
        state.copy(enabled = if (enabled) state.enabled + identity else state.enabled - identity)
    }


}
