package org.lsposed.lsprivilege.plugin.host

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonElement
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
            if (Files.exists(selectionsRoot, LinkOption.NOFOLLOW_LINKS)) require(Files.isDirectory(selectionsRoot, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(selectionsRoot))
            if (Files.notExists(featureStatePath, LinkOption.NOFOLLOW_LINKS)) return@withLock FeatureManagementDiagnostic.Missing
            require(Files.isRegularFile(featureStatePath, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(featureStatePath))
            val document = json.parseToJsonElement(featureStatePath.readUtf8Text()).jsonObject
            val version = document.getValue("schemaVersion").jsonPrimitive.int
            require(version in 1..4) { "unsupported plugin management state version" }
            val required = setOf("schemaVersion", "enabled", "withdrawn")
            require(document.keys == required || document.keys == required + "revision" ||
                version == 3 && document.keys == required + setOf("revision", "materials", "diagnostics") ||
                version == 4 && document.keys == required + setOf("revision", "materials", "diagnostics", "unavailableEntries")) { "unexpected plugin management fields" }
            fun identity(value: JsonObject): InstalledFeatureIdentity = InstalledFeatureIdentity(projectReleaseFromStored(
                value.getValue(if (version == 1) "featureId" else "release").jsonPrimitive.content))
            val unavailable = document["unavailableEntries"]?.jsonArray.orEmpty().map(::decodeUnavailablePluginEntry).toMutableList()
            fun identities(field: String) = document.getValue(field).jsonArray.mapNotNull { raw ->
                retainLegacyPluginEntry(field, raw, unavailable) { identity(raw.jsonObject) }
            }.toSet()
            val enabled = identities("enabled")
            val withdrawn = identities("withdrawn")
            val diagnostics = document["diagnostics"]?.jsonArray.orEmpty().mapNotNull { value ->
                retainLegacyPluginEntry("diagnostics", value, unavailable) {
                val item = value.jsonObject
                identity(item) to item.getValue("detail").jsonPrimitive.content
                }
            }.toMap().toMutableMap()
            val conflicts = enabled intersect withdrawn
            conflicts.forEach { diagnostics[it] = "Old installation records disagree about enablement and withdrawal for ${it.release}; choose the installed material again" }
            val materials = document["materials"]?.jsonArray.orEmpty().mapNotNull { value ->
                retainLegacyPluginEntry("materials", value, unavailable) {
                val item = value.jsonObject
                identity(item) to PluginMaterialSource(item.getValue("archiveSha256").jsonPrimitive.content,
                    item.getValue("relativePath").jsonPrimitive.content, item.getValue("sha256").jsonPrimitive.content,
                    item.getValue("size").jsonPrimitive.long)
                }
            }.toMap()
            FeatureManagementDiagnostic.Valid(FeatureManagementState(enabled - conflicts, withdrawn - conflicts,
                document["revision"]?.jsonPrimitive?.long ?: 0, materials, diagnostics, unavailable.distinct()))
        } catch (error: Exception) {
            FeatureManagementDiagnostic.Corrupt(error.message ?: error::class.java.simpleName)
        }
    }

    fun featureManagementForMutation(): FeatureManagementState = when (val diagnostic = readFeatureManagementDiagnostic()) {
        is FeatureManagementDiagnostic.Valid -> diagnostic.state
        FeatureManagementDiagnostic.Missing -> FeatureManagementState()
        is FeatureManagementDiagnostic.Corrupt -> error("Plugin management state is corrupt: ${diagnostic.reason}")
    }

    fun updateFeatureManagement(transform: (FeatureManagementState) -> FeatureManagementState) = PluginStoreTransactionLock.withLock(root) {
        val previous = featureManagementForMutation()
        val next = transform(previous)
        if (next == previous) return@withLock
        fun identity(value: InstalledFeatureIdentity) = mapOf("release" to JsonPrimitive(value.release.storedReleaseKey()))
        fun entries(values: Set<InstalledFeatureIdentity>) = JsonArray(values.sortedBy { it.release.toString() }.map { JsonObject(identity(it)) })
        atomicWrite(featureStatePath, JsonObject(mapOf(
            "schemaVersion" to JsonPrimitive(4), "revision" to JsonPrimitive(Math.addExact(previous.revision, 1)),
            "enabled" to entries(next.enabled), "withdrawn" to entries(next.withdrawn),
            "materials" to JsonArray(next.materials.entries.sortedBy { it.key.release.toString() }.map { (plugin, source) ->
                JsonObject(identity(plugin) + mapOf("archiveSha256" to JsonPrimitive(source.archiveSha256),
                    "relativePath" to JsonPrimitive(source.relativePath), "sha256" to JsonPrimitive(source.sha256), "size" to JsonPrimitive(source.size)))
            }),
            "diagnostics" to JsonArray(next.diagnostics.map { (plugin, detail) -> JsonObject(identity(plugin) + ("detail" to JsonPrimitive(detail))) }),
            "unavailableEntries" to JsonArray((previous.unavailableEntries + next.unavailableEntries).distinct().map(::encodeUnavailablePluginEntry)),
        )).toString().encodeToByteArray())
    }

    fun setFeatureEnabled(identity: InstalledFeatureIdentity, enabled: Boolean) = updateFeatureManagement { state ->
        require(!enabled || identity !in state.withdrawn) { "cannot enable a withdrawn plugin; explicitly reinstall it" }
        state.copy(enabled = if (enabled) state.enabled + identity else state.enabled - identity)
    }
}

internal fun <T> retainLegacyPluginEntry(section: String, raw: JsonElement,
    unavailable: MutableList<StoredPluginEntryDiagnostic>, decode: () -> T): T? = try { decode() }
catch (failure: LegacyPluginIdentityException) {
    unavailable += StoredPluginEntryDiagnostic(section, raw, failure.message.orEmpty())
    null
}

internal fun decodeUnavailablePluginEntry(value: JsonElement): StoredPluginEntryDiagnostic {
    val item = value.jsonObject
    require(item.keys == setOf("section", "raw", "detail")) { "Unexpected unavailable plugin entry fields" }
    return StoredPluginEntryDiagnostic(item.getValue("section").jsonPrimitive.content,
        item.getValue("raw"), item.getValue("detail").jsonPrimitive.content)
}

internal fun encodeUnavailablePluginEntry(value: StoredPluginEntryDiagnostic) = JsonObject(mapOf(
    "section" to JsonPrimitive(value.section), "raw" to value.raw, "detail" to JsonPrimitive(value.detail)))
