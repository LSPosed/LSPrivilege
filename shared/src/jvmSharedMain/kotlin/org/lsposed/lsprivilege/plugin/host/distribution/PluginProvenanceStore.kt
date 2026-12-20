package org.lsposed.lsprivilege.plugin.host.distribution

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.TargetModel
import org.lsposed.lsprivilege.plugin.host.PluginPackageIdentity
import org.lsposed.lsprivilege.plugin.host.PluginStoreTransactionLock
import org.lsposed.lsprivilege.plugin.host.atomicWrite
import org.lsposed.lsprivilege.plugin.host.deleteTree

internal data class PluginProvenanceRecord(
    val identity: PluginPackageIdentity,
    val source: PluginArchiveSourceFact,
    val archiveLength: Long,
    val archiveSha256: String,
    val installedAtEpochMillis: Long,
) {
    init {
        require(archiveLength >= 0) { "invalid provenance archive length" }
        require(archiveSha256.matches(Regex("[0-9a-f]{64}"))) { "invalid provenance archive digest" }
        require(installedAtEpochMillis >= 0) { "invalid provenance install time" }
    }

    val automaticUpdateEligible: Boolean
        get() = source.kind == PluginArchiveSourceKind.REPOSITORY
}

internal sealed interface PluginProvenanceDiagnostic {
    val automaticUpdateEligible: Boolean

    data class Valid(val record: PluginProvenanceRecord) : PluginProvenanceDiagnostic {
        override val automaticUpdateEligible: Boolean = record.automaticUpdateEligible
    }

    data object Missing : PluginProvenanceDiagnostic {
        override val automaticUpdateEligible: Boolean = false
    }

    data class Corrupt(val reason: String) : PluginProvenanceDiagnostic {
        override val automaticUpdateEligible: Boolean = false
    }
}

internal class PluginProvenanceStore(private val root: Path) {
    private val storeRoot = root.resolve("plugin-provenance")
    private val json = Json { ignoreUnknownKeys = false }

    fun read(identity: PluginPackageIdentity): PluginProvenanceDiagnostic = PluginStoreTransactionLock.withLock(root) {
        val path = pathFor(identity)
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return@withLock PluginProvenanceDiagnostic.Missing
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) {
            return@withLock PluginProvenanceDiagnostic.Corrupt("provenance is not a regular file")
        }
        try {
            val record = decode(Files.readString(path))
            require(record.identity == identity) { "provenance identity differs from its storage key" }
            PluginProvenanceDiagnostic.Valid(record)
        } catch (error: Exception) {
            PluginProvenanceDiagnostic.Corrupt(error.message ?: error::class.java.simpleName)
        }
    }

    fun write(record: PluginProvenanceRecord) = PluginStoreTransactionLock.withLock(root) {
        atomicWrite(pathFor(record.identity), encode(record).toString().encodeToByteArray())
    }

    fun delete(identity: PluginPackageIdentity): Boolean = PluginStoreTransactionLock.withLock(root) {
        Files.deleteIfExists(pathFor(identity))
    }

    internal fun encode(record: PluginProvenanceRecord): JsonObject = JsonObject(
        linkedMapOf(
            "identity" to encodeIdentity(record.identity),
            "sourceKind" to JsonPrimitive(record.source.kind.name),
            "repositoryId" to (record.source.repositoryId?.let(::JsonPrimitive) ?: JsonNull),
            "catalogGeneration" to (record.source.catalogGeneration?.let(::JsonPrimitive) ?: JsonNull),
            "verifiedKeyId" to (record.source.verifiedKeyId?.let(::JsonPrimitive) ?: JsonNull),
            "archiveLength" to JsonPrimitive(record.archiveLength),
            "archiveSha256" to JsonPrimitive(record.archiveSha256),
            "installedAtEpochMillis" to JsonPrimitive(record.installedAtEpochMillis),
        ),
    )

    internal fun decode(source: String): PluginProvenanceRecord {
        val value = json.parseToJsonElement(source).jsonObject
        require(
            value.keys == setOf(
                "identity", "sourceKind", "repositoryId", "catalogGeneration", "verifiedKeyId",
                "archiveLength", "archiveSha256", "installedAtEpochMillis",
            ),
        ) { "provenance has missing or unknown fields" }
        val sourceFact = PluginArchiveSourceFact(
            kind = PluginArchiveSourceKind.valueOf(value.requiredString("sourceKind")),
            repositoryId = value.optionalString("repositoryId"),
            catalogGeneration = value.optionalLong("catalogGeneration"),
            verifiedKeyId = value.optionalString("verifiedKeyId"),
        )
        return PluginProvenanceRecord(
            identity = decodeIdentity(value.getValue("identity").jsonObject),
            source = sourceFact,
            archiveLength = value.getValue("archiveLength").jsonPrimitive.long,
            archiveSha256 = value.requiredString("archiveSha256"),
            installedAtEpochMillis = value.getValue("installedAtEpochMillis").jsonPrimitive.long,
        )
    }

    private fun pathFor(identity: PluginPackageIdentity): Path = storeRoot
        .resolve(identity.coordinate.groupId)
        .resolve(identity.coordinate.pluginId)
        .resolve("${identity.directoryName}.json")

    private fun encodeIdentity(identity: PluginPackageIdentity): JsonObject = JsonObject(
        linkedMapOf(
            "groupId" to JsonPrimitive(identity.coordinate.groupId),
            "pluginId" to JsonPrimitive(identity.coordinate.pluginId),
            "versionCode" to JsonPrimitive(identity.versionCode),
            "platform" to JsonPrimitive(identity.target.platform.name),
            "architecture" to JsonPrimitive(identity.target.architecture.name),
            "minimumPlatformVersion" to (
                identity.target.minimumPlatformVersion?.let(::JsonPrimitive) ?: JsonNull
                ),
        ),
    )

    private fun decodeIdentity(value: JsonObject): PluginPackageIdentity {
        require(
            value.keys == setOf(
                "groupId", "pluginId", "versionCode", "platform", "architecture", "minimumPlatformVersion",
            ),
        ) { "provenance identity has missing or unknown fields" }
        return PluginPackageIdentity(
            coordinate = PluginCoordinate(value.requiredString("groupId"), value.requiredString("pluginId")),
            versionCode = value.getValue("versionCode").jsonPrimitive.long,
            target = TargetModel(
                platform = PlatformModel.valueOf(value.requiredString("platform")),
                architecture = ArchitectureModel.valueOf(value.requiredString("architecture")),
                minimumPlatformVersion = value.optionalLong("minimumPlatformVersion")?.toInt(),
            ),
        )
    }
}

internal class PluginInstallTransactionStore(
    private val root: Path,
    private val provenance: PluginProvenanceStore,
) {
    private val transactionRoot = root.resolve("plugin-install-transactions")

    fun begin(record: PluginProvenanceRecord): String = PluginStoreTransactionLock.withLock(root) {
        val token = UUID.randomUUID().toString()
        atomicWrite(transactionRoot.resolve("$token.json"), provenance.encode(record).toString().encodeToByteArray())
        token
    }

    fun complete(token: String) = PluginStoreTransactionLock.withLock(root) {
        requireToken(token)
        Files.deleteIfExists(transactionRoot.resolve("$token.json"))
    }

    fun recover(): List<String> = PluginStoreTransactionLock.withLock(root) {
        if (Files.notExists(transactionRoot, LinkOption.NOFOLLOW_LINKS)) return@withLock emptyList()
        require(Files.isDirectory(transactionRoot, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(transactionRoot)) {
            "plugin install transaction root is not a regular directory"
        }
        val failures = arrayListOf<String>()
        Files.list(transactionRoot).use { entries ->
            entries.sorted().forEach { transaction ->
                try {
                    require(Files.isRegularFile(transaction, LinkOption.NOFOLLOW_LINKS) &&
                        !Files.isSymbolicLink(transaction)) {
                        "install transaction is not a regular file"
                    }
                    if (!FORMAL_TRANSACTION_NAME.matches(transaction.fileName.toString())) {
                        Files.delete(transaction)
                        return@forEach
                    }
                    val record = provenance.decode(Files.readString(transaction))
                    val destination = installationDirectory(record.identity)
                    val committed = (provenance.read(record.identity) as? PluginProvenanceDiagnostic.Valid)
                        ?.record == record
                    val destinationExists = Files.exists(destination, LinkOption.NOFOLLOW_LINKS)
                    if (!committed && destinationExists) deleteTree(destination)
                    if (committed && !destinationExists) provenance.delete(record.identity)
                    Files.delete(transaction)
                } catch (error: Throwable) {
                    failures += "${transaction.fileName}: ${error.message ?: error::class.java.simpleName}"
                }
            }
        }
        failures
    }

    private fun installationDirectory(identity: PluginPackageIdentity): Path = root.resolve("plugins")
        .resolve(identity.coordinate.groupId)
        .resolve(identity.coordinate.pluginId)
        .resolve(identity.directoryName)

    private fun requireToken(token: String) {
        require(token.matches(Regex("[0-9a-fA-F-]{36}"))) { "invalid install transaction token" }
    }

    private companion object {
        val FORMAL_TRANSACTION_NAME = Regex(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}\\.json",
        )
    }
}

private fun JsonObject.requiredString(name: String): String =
    getValue(name).jsonPrimitive.content

private fun JsonObject.optionalString(name: String): String? =
    getValue(name).takeUnless { it is JsonNull }?.jsonPrimitive?.content

private fun JsonObject.optionalLong(name: String): Long? =
    getValue(name).takeUnless { it is JsonNull }?.jsonPrimitive?.long
