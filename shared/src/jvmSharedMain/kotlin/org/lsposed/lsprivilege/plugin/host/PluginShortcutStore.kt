package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.TargetModel

internal class PluginShortcutStore(private val root: Path) {
    private val path = root.resolve("plugin-shortcuts.json")
    private val json = Json { ignoreUnknownKeys = false }

    fun readAll(): List<PluginShortcutRecord> = PluginStoreTransactionLock.withLock(root) {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return@withLock emptyList()
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
            "plugin shortcut state is not a regular file"
        }
        val records = json.parseToJsonElement(path.readUtf8Text()).jsonArray.map(::decode)
        require(records.map(PluginShortcutRecord::shortcutId).distinct().size == records.size) {
            "plugin shortcut state contains duplicate IDs"
        }
        records.sortedBy(PluginShortcutRecord::shortcutId)
    }

    fun write(record: PluginShortcutRecord) = PluginStoreTransactionLock.withLock(root) {
        val next = readAll().associateByTo(linkedMapOf(), PluginShortcutRecord::shortcutId)
        next[record.shortcutId] = record
        persist(next.values)
    }

    fun delete(shortcutId: String): Boolean = PluginStoreTransactionLock.withLock(root) {
        require(shortcutId.matches(Regex("[A-Za-z0-9._-]+"))) { "invalid shortcut ID" }
        val next = readAll().associateByTo(linkedMapOf(), PluginShortcutRecord::shortcutId)
        val changed = next.remove(shortcutId) != null
        if (changed) persist(next.values)
        changed
    }

    private fun persist(records: Collection<PluginShortcutRecord>) {
        atomicWrite(
            path,
            JsonArray(records.sortedBy(PluginShortcutRecord::shortcutId).map(::encode)).toString().encodeToByteArray(),
        )
    }

    private fun encode(record: PluginShortcutRecord): JsonObject = JsonObject(
        linkedMapOf(
            "shortcutId" to JsonPrimitive(record.shortcutId),
            "actionId" to JsonPrimitive(record.action.actionId),
            "owner" to encodeRef(record.action.exactOwner),
            "kind" to JsonPrimitive(record.action.kind.name),
            "dispatchKey" to (record.action.dispatchKey?.let(::JsonPrimitive) ?: JsonNull),
        ),
    )

    private fun decode(value: JsonElement): PluginShortcutRecord {
        val item = value.jsonObject
        require(item.keys == setOf("shortcutId", "actionId", "owner", "kind", "dispatchKey")) {
            "plugin shortcut record has missing or unknown fields"
        }
        return PluginShortcutRecord(
            shortcutId = item.requiredString("shortcutId"),
            action = PluginActionReference(
                actionId = item.requiredString("actionId"),
                exactOwner = decodeRef(item.getValue("owner")),
                kind = PluginActionKind.valueOf(item.requiredString("kind")),
                dispatchKey = item.getValue("dispatchKey").let {
                    if (it is JsonNull) null else it.jsonPrimitive.content
                },
            ),
        )
    }

    private fun encodeRef(ref: ExactExtensionRef): JsonObject = JsonObject(mapOf(
        "feature" to JsonPrimitive(ref.module.plugin.feature.toString()),
        "archiveSha256" to JsonPrimitive(ref.module.plugin.archiveSha256),
        "artifact" to JsonPrimitive(ref.module.artifact.toString()),
        "contentSha256" to JsonPrimitive(ref.module.contentSha256),
        "extensionPointId" to JsonPrimitive(ref.extensionPointId),
        "extensionId" to JsonPrimitive(ref.extensionId),
    ))

    private fun decodeRef(value: JsonElement): ExactExtensionRef {
        val item = value.jsonObject
        require(item.keys == setOf("feature", "archiveSha256", "artifact", "contentSha256", "extensionPointId", "extensionId"))
        val plugin = org.lsposed.lsprivilege.plugin.api.PluginIdentity(standardId(item.requiredString("feature")), item.requiredString("archiveSha256"))
        val module = org.lsposed.lsprivilege.plugin.api.ModuleIdentity(plugin, standardId(item.requiredString("artifact")), item.requiredString("contentSha256"))
        return ExactExtensionRef(module, item.requiredString("extensionPointId"), item.requiredString("extensionId"))
    }

    private fun JsonObject.requiredString(name: String): String = getValue(name).jsonPrimitive.content
}
