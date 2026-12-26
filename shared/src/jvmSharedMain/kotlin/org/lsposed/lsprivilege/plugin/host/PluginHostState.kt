package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.PluginMetadataCodec
import org.lsposed.lsprivilege.plugin.core.TargetModel
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import java.nio.charset.StandardCharsets
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.ServiceLoader
import org.osgi.service.feature.FeatureService
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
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
    private val enabledInstallationsPath = selectionsRoot.resolve("enabled-installations.json")
    private val featureStatePath = selectionsRoot.resolve("feature-state.json")
    private val json = Json { ignoreUnknownKeys = false }

    fun readAll(): SelectionSnapshot = PluginStoreTransactionLock.withLock(root) {
        val diagnostic = readDiagnosticUnlocked()
        val enabled = when (val state = diagnostic.globalEnable) {
            is GlobalEnableDiagnostic.Valid -> state.installations
            GlobalEnableDiagnostic.Missing -> {
                check(!diagnostic.hasSelectionEntries) {
                    "global installation enable state is missing while selection records exist"
                }
                emptySet()
            }
            is GlobalEnableDiagnostic.Corrupt -> error(
                "global installation enable state is corrupt: ${state.reason}",
            )
        }
        SelectionSnapshot(
            selections = diagnostic.selections,
            corruptCoordinates = diagnostic.corruptRecords.mapNotNullTo(linkedSetOf()) { it.coordinate },
            globallyEnabledInstallations = enabled,
        )
    }

    fun readDiagnostic(): PluginSelectionDiagnosticSnapshot = PluginStoreTransactionLock.withLock(root) {
        readDiagnosticUnlocked()
    }

    private fun readDiagnosticUnlocked(): PluginSelectionDiagnosticSnapshot {
        val selections = LinkedHashMap<PluginCoordinate, PluginSelection>()
        val corrupt = ArrayList<CorruptSelectionRecord>()
        if (Files.notExists(selectionsRoot, LinkOption.NOFOLLOW_LINKS)) {
            return PluginSelectionDiagnosticSnapshot(selections, corrupt, GlobalEnableDiagnostic.Missing)
        }
        if (!Files.isDirectory(selectionsRoot, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(selectionsRoot)) {
            return PluginSelectionDiagnosticSnapshot(
                selections,
                listOf(CorruptSelectionRecord(".", null, "selection root is not a regular directory")),
                GlobalEnableDiagnostic.Corrupt("selection root is not a regular directory"),
            )
        }
        val groupDirectories = try {
            Files.list(selectionsRoot).use { it.sorted().iterator().asSequence().toList() }
        } catch (error: Exception) {
            return PluginSelectionDiagnosticSnapshot(
                selections,
                listOf(CorruptSelectionRecord(".", null, error.message ?: "selection root cannot be listed")),
                GlobalEnableDiagnostic.Corrupt(error.message ?: "selection root cannot be listed"),
            )
        }
        for (groupDirectory in groupDirectories) {
            if (!Files.isDirectory(groupDirectory, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(groupDirectory)) {
                if (groupDirectory != enabledInstallationsPath && groupDirectory != featureStatePath) {
                    corrupt += CorruptSelectionRecord(
                        groupDirectory.fileName.toString(),
                        null,
                        "selection group is not a regular directory",
                    )
                }
                continue
            }
            val files = try {
                Files.list(groupDirectory).use { it.sorted().iterator().asSequence().toList() }
            } catch (error: Exception) {
                corrupt += CorruptSelectionRecord(
                    groupDirectory.fileName.toString(),
                    null,
                    error.message ?: "selection group cannot be listed",
                )
                continue
            }
            for (file in files) {
                val pluginId = file.fileName.toString().removeSuffix(".json")
                val coordinate = runCatching { PluginCoordinate(groupDirectory.fileName.toString(), pluginId) }.getOrNull()
                try {
                    require(coordinate != null) { "selection path is not a plugin coordinate" }
                    require(file.fileName.toString().endsWith(".json"))
                    require(Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
                        "selection is not a regular file"
                    }
                    val selection = decode(file.readUtf8Text())
                    require(selection.coordinate == coordinate) { "selection filename differs from plugin coordinate" }
                    selections[coordinate] = selection
                } catch (error: Exception) {
                    corrupt += CorruptSelectionRecord(
                        selectionsRoot.relativize(file).joinToString("/"),
                        coordinate,
                        error.message ?: error::class.java.simpleName,
                    )
                }
            }
        }
        return PluginSelectionDiagnosticSnapshot(
            selections = selections.toMap(),
            corruptRecords = corrupt.toList(),
            globalEnable = readEnabledInstallationsDiagnostic(),
        )
    }

    fun write(selection: PluginSelection) = PluginStoreTransactionLock.withLock(root) {
        val diagnostic = readDiagnosticUnlocked()
        val previousEnabled = enabledForMutation(diagnostic)
        val nextEnabled = selection.selected?.let(previousEnabled::plus) ?: previousEnabled
        writeEnabledInstallations(nextEnabled)
        atomicWrite(
            selectionsRoot.resolve(selection.coordinate.groupId).resolve("${selection.coordinate.pluginId}.json"),
            encode(selection).toString().encodeToByteArray(),
        )
    }

    fun writeRecordOnly(selection: PluginSelection) = PluginStoreTransactionLock.withLock(root) {
        val diagnostic = readDiagnosticUnlocked()
        enabledForMutation(diagnostic)
        atomicWrite(
            selectionsRoot.resolve(selection.coordinate.groupId).resolve("${selection.coordinate.pluginId}.json"),
            encode(selection).toString().encodeToByteArray(),
        )
    }

    private fun enabledForMutation(diagnostic: PluginSelectionDiagnosticSnapshot): Set<PluginPackageIdentity> =
        when (val state = diagnostic.globalEnable) {
            is GlobalEnableDiagnostic.Valid -> state.installations
            GlobalEnableDiagnostic.Missing -> {
                check(!diagnostic.hasSelectionEntries) {
                    "global installation enable state is missing while selection records exist"
                }
                emptySet()
            }
            is GlobalEnableDiagnostic.Corrupt -> error(
                "global installation enable state is corrupt: ${state.reason}",
            )
        }

    fun enable(identity: PluginPackageIdentity) = PluginStoreTransactionLock.withLock(root) {
        writeEnabledInstallations(readAll().globallyEnabledInstallations + identity)
    }

    fun disable(identity: PluginPackageIdentity) = PluginStoreTransactionLock.withLock(root) {
        writeEnabledInstallations(readAll().globallyEnabledInstallations - identity)
    }

    fun disablePlugin(coordinate: PluginCoordinate) = PluginStoreTransactionLock.withLock(root) {
        writeEnabledInstallations(readAll().globallyEnabledInstallations.filterNot { it.coordinate == coordinate }.toSet())
    }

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
            require(!version.isString && version.int == 1) { "unsupported Feature management state version" }
            val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
            fun identities(field: String): Set<InstalledFeatureIdentity> {
                val identities = document.getValue(field).jsonArray.map { element ->
                    val entry = element.jsonObject
                    require(entry.keys == setOf("archiveSha256", "featureId")) { "unexpected Feature installation fields" }
                    require(entry.getValue("archiveSha256").jsonPrimitive.isString && entry.getValue("featureId").jsonPrimitive.isString) {
                        "Feature installation fields must be strings"
                    }
                    InstalledFeatureIdentity(
                        entry.getValue("archiveSha256").jsonPrimitive.content,
                        service.getIDfromMavenCoordinates(entry.getValue("featureId").jsonPrimitive.content),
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
                    "featureId" to JsonPrimitive(entry.featureId.toString()),
                )) },
        )
        atomicWrite(featureStatePath, JsonObject(mapOf(
            "schemaVersion" to JsonPrimitive(1),
            "revision" to JsonPrimitive(Math.addExact(previous.revision, 1)),
            "enabled" to entries(next.enabled),
            "withdrawn" to entries(next.withdrawn),
        )).toString().encodeToByteArray())
    }

    fun setFeatureEnabled(identity: InstalledFeatureIdentity, enabled: Boolean) = updateFeatureManagement { state ->
        require(!enabled || identity !in state.withdrawn) { "cannot enable a withdrawn Feature installation; explicitly reinstall it" }
        state.copy(enabled = if (enabled) state.enabled + identity else state.enabled - identity)
    }

    fun deleteCorruptRecord(relativePath: String): Boolean = PluginStoreTransactionLock.withLock(root) {
        require('\\' !in relativePath && '\u0000' !in relativePath) { "invalid corrupt selection path" }
        val parts = relativePath.split('/')
        require(parts.size == 2 && parts.none { it.isEmpty() || it == "." || it == ".." }) {
            "corrupt selection repair requires one exact record"
        }
        require(parts[1].endsWith(".json")) { "corrupt selection record must be JSON" }
        val parent = selectionsRoot.resolve(parts[0])
        require(Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(parent)) {
            "corrupt selection parent is not a regular directory"
        }
        val target = parent.resolve(parts[1])
        require(target != enabledInstallationsPath && target != featureStatePath) { "global enable state has a different repair command" }
        Files.deleteIfExists(target)
    }

    fun reconcileBundled(
        inventory: InstalledInventory,
        bundledIdentities: Set<PluginPackageIdentity>,
        compatibility: HostCompatibility,
        disabled: DisabledPluginsSnapshot,
    ): List<PluginSelection> = PluginStoreTransactionLock.withLock(root) {
        if (disabled is DisabledPluginsSnapshot.FailSafe) return@withLock emptyList()
        val current = readAll()
        val created = ArrayList<PluginSelection>()
        inventory.packages
            .filter { it.identity in bundledIdentities && compatibility.accepts(it.admitted) }
            .groupBy { it.identity.coordinate }
            .forEach { (coordinate, packages) ->
                if (coordinate in current.selections || coordinate in current.corruptCoordinates) return@forEach
                val selected = packages.maxWithOrNull(
                    compareBy<InstalledPluginPackage> { it.identity.versionCode }
                        .thenBy { it.identity.target.platform.name }
                        .thenBy { it.identity.target.architecture.name }
                        .thenBy { it.identity.target.minimumPlatformVersion ?: -1 },
                ) ?: return@forEach
                val selection = PluginSelection(
                    coordinate = coordinate,
                    selected = selected.identity,
                    lastKnownGood = null,
                    source = PluginSelectionSource.BUNDLED,
                )
                write(selection)
                created += selection
            }
        created
    }

    private fun encode(selection: PluginSelection): JsonObject = JsonObject(
        linkedMapOf(
            "groupId" to JsonPrimitive(selection.coordinate.groupId),
            "pluginId" to JsonPrimitive(selection.coordinate.pluginId),
            "selected" to (selection.selected?.let(::encodeIdentity) ?: JsonNull),
            "lastKnownGood" to (selection.lastKnownGood?.let(::encodeIdentity) ?: JsonNull),
            "source" to JsonPrimitive(selection.source.name),
        ),
    )

    private fun decode(source: String): PluginSelection {
        val root = json.parseToJsonElement(source).jsonObject
        require(root.keys == setOf("groupId", "pluginId", "selected", "lastKnownGood", "source")) {
            "selection has missing or unknown fields"
        }
        return PluginSelection(
            coordinate = PluginCoordinate(
                PluginMetadataCodec.requireIdentifier(root.requiredString("groupId")),
                PluginMetadataCodec.requireIdentifier(root.requiredString("pluginId")),
            ),
            selected = root["selected"].identityOrNull(),
            lastKnownGood = root["lastKnownGood"].identityOrNull(),
            source = PluginSelectionSource.valueOf(root.requiredString("source")),
        )
    }

    private fun readEnabledInstallationsDiagnostic(): GlobalEnableDiagnostic {
        if (Files.notExists(enabledInstallationsPath, LinkOption.NOFOLLOW_LINKS)) {
            return GlobalEnableDiagnostic.Missing
        }
        return try {
            require(Files.isRegularFile(enabledInstallationsPath, LinkOption.NOFOLLOW_LINKS)) {
                "global installation enable state is not a regular file"
            }
            val identities = json.parseToJsonElement(
                enabledInstallationsPath.readUtf8Text(),
            ).jsonArray.map { element ->
                requireNotNull(element.identityOrNull()) { "global enable identity cannot be null" }
            }
            require(identities.size == identities.toSet().size) { "duplicate globally enabled installation" }
            GlobalEnableDiagnostic.Valid(identities.toSet())
        } catch (error: Exception) {
            GlobalEnableDiagnostic.Corrupt(error.message ?: error::class.java.simpleName)
        }
    }

    private fun writeEnabledInstallations(identities: Set<PluginPackageIdentity>) {
        val canonical = identities.sortedWith(
            compareBy<PluginPackageIdentity> { it.coordinate.groupId }.thenBy { it.coordinate.pluginId }
                .thenBy { it.versionCode }
                .thenBy { it.target.platform.name }
                .thenBy { it.target.architecture.name }
                .thenBy { it.target.minimumPlatformVersion ?: -1 },
        )
        atomicWrite(
            enabledInstallationsPath,
            JsonArray(canonical.map(::encodeIdentity)).toString().encodeToByteArray(),
        )
    }
}

internal class DisabledPluginsStore(private val root: Path) {
    private val path = root.resolve("disabled-plugins.txt")
    private val repairMarker = root.resolve("disabled-plugins.repair-in-progress")

    fun read(): DisabledPluginsSnapshot {
        if (Files.exists(repairMarker, LinkOption.NOFOLLOW_LINKS)) {
            return DisabledPluginsSnapshot.FailSafe("disabled state repair did not complete")
        }
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            return DisabledPluginsSnapshot.Available(emptySet())
        }
        return try {
            require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                "disabled state is not a regular file"
            }
            val coordinates = Json.parseToJsonElement(path.readUtf8Text()).jsonArray.map { item ->
                val coordinate = item.jsonObject
                require(coordinate.keys == setOf("groupId", "pluginId"))
                PluginCoordinate(
                    PluginMetadataCodec.requireIdentifier(coordinate.requiredString("groupId")),
                    PluginMetadataCodec.requireIdentifier(coordinate.requiredString("pluginId")),
                )
            }
            require(coordinates.size == coordinates.toSet().size) { "duplicate disabled plugin coordinate" }
            DisabledPluginsSnapshot.Available(coordinates.toSet())
        } catch (error: Exception) {
            DisabledPluginsSnapshot.FailSafe(error.message ?: "disabled state is unreadable")
        }
    }

    fun replace(coordinates: Set<PluginCoordinate>) {
        val content = encodeCoordinates(coordinates)
        require(
            Files.notExists(path, LinkOption.NOFOLLOW_LINKS) ||
                Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS),
        ) { "abnormal disabled state requires explicit repair" }
        atomicWrite(path, content)
    }

    fun repair(coordinates: Set<PluginCoordinate>) {
        val content = encodeCoordinates(coordinates)
        atomicWrite(repairMarker, byteArrayOf())
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            Files.move(
                path,
                root.resolve("disabled-plugins.txt.corrupt-${java.util.UUID.randomUUID()}"),
                StandardCopyOption.ATOMIC_MOVE,
            )
        }
        atomicWrite(path, content)
        Files.delete(repairMarker)
        FileChannel.open(root, StandardOpenOption.READ).use { it.force(true) }
    }
}

private fun encodeCoordinates(coordinates: Set<PluginCoordinate>): ByteArray = JsonArray(
    coordinates.sortedWith(compareBy<PluginCoordinate> { it.groupId }.thenBy { it.pluginId }).map {
        JsonObject(mapOf("groupId" to JsonPrimitive(it.groupId), "pluginId" to JsonPrimitive(it.pluginId)))
    },
).toString().encodeToByteArray()

private fun encodeIdentity(identity: PluginPackageIdentity): JsonObject = JsonObject(
    linkedMapOf(
        "pluginId" to JsonPrimitive(identity.coordinate.pluginId),
        "groupId" to JsonPrimitive(identity.coordinate.groupId),
        "versionCode" to JsonPrimitive(identity.versionCode),
        "target" to JsonObject(
            linkedMapOf(
                "platform" to JsonPrimitive(identity.target.platform.name),
                "architecture" to JsonPrimitive(identity.target.architecture.name),
                "minimumPlatformVersion" to (
                    identity.target.minimumPlatformVersion?.let(::JsonPrimitive) ?: JsonNull
                    ),
            ),
        ),
    ),
)

private fun kotlinx.serialization.json.JsonElement?.identityOrNull(): PluginPackageIdentity? {
    if (this == null || this is JsonNull) return null
    val root = jsonObject
    require(root.keys == setOf("groupId", "pluginId", "versionCode", "target"))
    val target = root.getValue("target").jsonObject
    require(target.keys == setOf("platform", "architecture", "minimumPlatformVersion"))
    val minimum = target.getValue("minimumPlatformVersion").let {
        if (it is JsonNull) null else it.jsonPrimitive.content.toInt()
    }
    return PluginPackageIdentity(
        coordinate = PluginCoordinate(
            PluginMetadataCodec.requireIdentifier(root.requiredString("groupId")),
            PluginMetadataCodec.requireIdentifier(root.requiredString("pluginId")),
        ),
        versionCode = root.getValue("versionCode").jsonPrimitive.long,
        target = TargetModel(
            platform = PlatformModel.valueOf(target.requiredString("platform")),
            architecture = ArchitectureModel.valueOf(target.requiredString("architecture")),
            minimumPlatformVersion = minimum,
        ),
    )
}

private fun JsonObject.requiredString(name: String): String =
    getValue(name).jsonPrimitive.content
