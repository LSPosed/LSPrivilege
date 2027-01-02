package org.lsposed.lsprivilege.plugin.host.distribution

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import org.lsposed.lsprivilege.plugin.host.PluginStoreTransactionLock
import org.lsposed.lsprivilege.plugin.host.atomicWrite
import org.lsposed.lsprivilege.plugin.host.projectReleaseFromStored
import org.lsposed.lsprivilege.plugin.host.storedReleaseKey

internal data class StoredRepositoryCatalogEnvelope(
    val rawCatalog: ByteArray,
    val keyId: String,
    val signature: ByteArray,
    val verifiedAtEpochMillis: Long,
    val generation: Long,
    val rawSha256: String,
) {
    init {
        require(verifiedAtEpochMillis >= 0) { "invalid verified catalog time" }
        require(generation >= 0) { "invalid verified catalog generation" }
        require(rawSha256.matches(Regex("[0-9a-f]{64}"))) { "invalid verified catalog digest" }
    }
}

internal class PluginRepositoryConfigStore(private val root: Path) {
    private val configRoot = root.resolve("plugin-repositories/config")
    private val json = Json { ignoreUnknownKeys = false }

    fun put(config: PluginRepositoryConfig, expectedRevision: Long? = null): PluginRepositoryConfigDiagnostic =
        PluginStoreTransactionLock.withLock(root) {
            val current = read(config.repositoryId)
            val currentRevision = when (current) {
                is PluginRepositoryConfigDiagnostic.Valid -> current.revision
                is PluginRepositoryConfigDiagnostic.Invalid -> current.revision ?: 0L
                null -> 0L
            }
            if (expectedRevision != null) {
                require(currentRevision == expectedRevision) {
                    "expected repository revision $expectedRevision but found $currentRevision"
                }
            }
            try {
                validate(config)
            } catch (error: Exception) {
                return@withLock PluginRepositoryConfigDiagnostic.Invalid(config.repositoryId,
                    error.message ?: error::class.java.simpleName, currentRevision)
            }
            val revision = currentRevision + 1
            atomicWrite(path(config.repositoryId), encode(config, revision).toString().encodeToByteArray())
            requireNotNull(read(config.repositoryId))
        }

    fun read(repositoryId: String): PluginRepositoryConfigDiagnostic? = PluginStoreTransactionLock.withLock(root) {
        requireRepositoryId(repositoryId)
        val path = path(repositoryId)
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return@withLock null
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) {
            return@withLock PluginRepositoryConfigDiagnostic.Invalid(repositoryId, "repository config is not a regular file")
        }
        var decodedRevision: Long? = null
        try {
            val (config, revision) = decode(Files.newBufferedReader(path).use { it.readText() })
            decodedRevision = revision
            require(config.repositoryId == repositoryId) { "repository config identity differs from storage key" }
            validate(config)
            PluginRepositoryConfigDiagnostic.Valid(repositoryId, config, revision)
        } catch (error: Exception) {
            PluginRepositoryConfigDiagnostic.Invalid(
                repositoryId,
                error.message ?: error::class.java.simpleName,
                decodedRevision,
            )
        }
    }

    fun readAll(): List<PluginRepositoryConfigDiagnostic> = PluginStoreTransactionLock.withLock(root) {
        if (Files.notExists(configRoot, LinkOption.NOFOLLOW_LINKS)) return@withLock emptyList()
        require(Files.isDirectory(configRoot, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(configRoot)) {
            "repository config root is not a regular directory"
        }
        Files.list(configRoot).use { entries ->
            entries.sorted().map { entry ->
                val name = entry.fileName.toString()
                if (!name.endsWith(".json")) {
                    PluginRepositoryConfigDiagnostic.Invalid(name, "unknown repository config entry")
                } else {
                    val id = name.removeSuffix(".json")
                    runCatching { read(id) }.getOrElse {
                        PluginRepositoryConfigDiagnostic.Invalid(id, it.message ?: it::class.java.simpleName)
                    } ?: PluginRepositoryConfigDiagnostic.Invalid(id, "repository config disappeared")
                }
            }.iterator().asSequence().toList()
        }
    }

    fun delete(repositoryId: String, expectedRevision: Long? = null): Boolean =
        PluginStoreTransactionLock.withLock(root) {
            val current = read(repositoryId)
            val revision = when (current) {
                is PluginRepositoryConfigDiagnostic.Valid -> current.revision
                is PluginRepositoryConfigDiagnostic.Invalid -> current.revision ?: 0L
                null -> 0L
            }
            if (expectedRevision != null) require(revision == expectedRevision) { "repository revision conflict" }
            Files.deleteIfExists(path(repositoryId))
        }

    fun <T> transaction(block: () -> T): T = PluginStoreTransactionLock.withLock(root, block)

    private fun validate(config: PluginRepositoryConfig) {
        require(config.pinnedKeys.isNotEmpty()) { "repository requires at least one pinned Ed25519 key" }
        config.pinnedKeys.forEach { key ->
            require(
                runCatching {
                    KeyFactory.getInstance("Ed25519", RepositorySignatureProvider.instance).generatePublic(
                        X509EncodedKeySpec(Base64.getDecoder().decode(key.x509PublicKeyBase64)),
                    )
                }.isSuccess,
            ) {
                "repository key ${key.keyId} is not a valid Ed25519 X.509 public key"
            }
        }
    }

    private fun path(repositoryId: String): Path = configRoot.resolve("${requireRepositoryId(repositoryId)}.json")

    private fun encode(config: PluginRepositoryConfig, revision: Long): JsonObject = JsonObject(
        linkedMapOf(
            "repositoryId" to JsonPrimitive(config.repositoryId),
            "revision" to JsonPrimitive(revision),
            "baseUrl" to JsonPrimitive(config.baseUrl),
            "enabled" to JsonPrimitive(config.enabled),
            "refreshIntervalMillis" to JsonPrimitive(config.refreshIntervalMillis),
            "maximumCatalogLifetimeMillis" to JsonPrimitive(config.maximumCatalogLifetimeMillis),
            "maximumCatalogBytes" to JsonPrimitive(config.maximumCatalogBytes),
            "connectTimeoutMillis" to JsonPrimitive(config.connectTimeoutMillis),
            "readTimeoutMillis" to JsonPrimitive(config.readTimeoutMillis),
            "pinnedKeys" to JsonArray(config.pinnedKeys.sortedBy(PluginRepositoryPinnedKey::keyId).map { key ->
                JsonObject(
                    linkedMapOf(
                        "keyId" to JsonPrimitive(key.keyId),
                        "x509PublicKeyBase64" to JsonPrimitive(key.x509PublicKeyBase64),
                    ),
                )
            }),
        ),
    )

    private fun decode(source: String): Pair<PluginRepositoryConfig, Long> {
        val value = json.parseToJsonElement(source).jsonObject
        require(
            value.keys == setOf(
                "repositoryId", "revision", "baseUrl", "enabled", "refreshIntervalMillis",
                "maximumCatalogLifetimeMillis", "maximumCatalogBytes", "connectTimeoutMillis",
                "readTimeoutMillis", "pinnedKeys",
            ),
        ) { "repository config has missing or unknown fields" }
        val config = PluginRepositoryConfig(
            repositoryId = value.requiredString("repositoryId"),
            baseUrl = value.requiredString("baseUrl"),
            enabled = value.getValue("enabled").jsonPrimitive.boolean,
            refreshIntervalMillis = value.getValue("refreshIntervalMillis").jsonPrimitive.long,
            maximumCatalogLifetimeMillis = value.getValue("maximumCatalogLifetimeMillis").jsonPrimitive.long,
            maximumCatalogBytes = value.getValue("maximumCatalogBytes").jsonPrimitive.long,
            connectTimeoutMillis = value.getValue("connectTimeoutMillis").jsonPrimitive.int,
            readTimeoutMillis = value.getValue("readTimeoutMillis").jsonPrimitive.int,
            pinnedKeys = value.getValue("pinnedKeys").jsonArray.map { element ->
                val key = element.jsonObject
                require(key.keys == setOf("keyId", "x509PublicKeyBase64")) { "invalid repository key record" }
                PluginRepositoryPinnedKey(
                    keyId = key.requiredString("keyId"),
                    x509PublicKeyBase64 = key.requiredString("x509PublicKeyBase64"),
                )
            },
        )
        val revision = value.getValue("revision").jsonPrimitive.long
        require(revision > 0) { "invalid repository config revision" }
        return config to revision
    }
}

internal class PluginRepositoryCatalogStore(private val root: Path) {
    private val catalogRoot = root.resolve("plugin-repositories/catalog")
    private val failureRoot = root.resolve("plugin-repositories/failures")
    private val json = Json { ignoreUnknownKeys = false }

    fun publish(repositoryId: String, envelope: StoredRepositoryCatalogEnvelope) =
        PluginStoreTransactionLock.withLock(root) {
            atomicWrite(catalogPath(repositoryId), encode(envelope).toString().encodeToByteArray())
            Files.deleteIfExists(failurePath(repositoryId))
        }

    fun read(repositoryId: String): StoredRepositoryCatalogEnvelope? = PluginStoreTransactionLock.withLock(root) {
        val path = catalogPath(repositoryId)
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return@withLock null
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
            "verified repository catalog is not a regular file"
        }
        decode(Files.newBufferedReader(path).use { it.readText() })
    }

    fun recordFailure(repositoryId: String, failure: PluginRepositoryFailure) =
        PluginStoreTransactionLock.withLock(root) {
            atomicWrite(
                failurePath(repositoryId),
                JsonObject(
                    linkedMapOf(
                        "code" to JsonPrimitive(failure.code.name),
                        "message" to JsonPrimitive(failure.message),
                        "observedAtEpochMillis" to JsonPrimitive(failure.observedAtEpochMillis),
                    ),
                ).toString().encodeToByteArray(),
            )
        }

    fun readFailure(repositoryId: String): PluginRepositoryFailure? = PluginStoreTransactionLock.withLock(root) {
        val path = failurePath(repositoryId)
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return@withLock null
        try {
            require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path))
            val value = json.parseToJsonElement(Files.newBufferedReader(path).use { it.readText() }).jsonObject
            require(value.keys == setOf("code", "message", "observedAtEpochMillis"))
            PluginRepositoryFailure(
                code = PluginRepositoryFailureCode.valueOf(value.requiredString("code")),
                message = value.requiredString("message"),
                observedAtEpochMillis = value.getValue("observedAtEpochMillis").jsonPrimitive.long,
            )
        } catch (error: Exception) {
            PluginRepositoryFailure(
                PluginRepositoryFailureCode.CATALOG_INVALID,
                "repository failure record is corrupt: ${error.message ?: error::class.java.simpleName}",
                0,
            )
        }
    }

    private fun catalogPath(repositoryId: String): Path = catalogRoot.resolve("${requireRepositoryId(repositoryId)}.json")
    private fun failurePath(repositoryId: String): Path = failureRoot.resolve("${requireRepositoryId(repositoryId)}.json")

    private fun encode(value: StoredRepositoryCatalogEnvelope): JsonObject = JsonObject(
        linkedMapOf(
            "rawCatalogBase64" to JsonPrimitive(Base64.getEncoder().encodeToString(value.rawCatalog)),
            "keyId" to JsonPrimitive(value.keyId),
            "signatureBase64" to JsonPrimitive(Base64.getEncoder().encodeToString(value.signature)),
            "verifiedAtEpochMillis" to JsonPrimitive(value.verifiedAtEpochMillis),
            "generation" to JsonPrimitive(value.generation),
            "rawSha256" to JsonPrimitive(value.rawSha256),
        ),
    )

    private fun decode(source: String): StoredRepositoryCatalogEnvelope {
        val value = json.parseToJsonElement(source).jsonObject
        require(
            value.keys == setOf(
                "rawCatalogBase64", "keyId", "signatureBase64", "verifiedAtEpochMillis", "generation", "rawSha256",
            ),
        ) {
            "verified catalog envelope has missing or unknown fields"
        }
        return StoredRepositoryCatalogEnvelope(
            rawCatalog = Base64.getDecoder().decode(value.requiredString("rawCatalogBase64")),
            keyId = value.requiredString("keyId"),
            signature = Base64.getDecoder().decode(value.requiredString("signatureBase64")),
            verifiedAtEpochMillis = value.getValue("verifiedAtEpochMillis").jsonPrimitive.long,
            generation = value.getValue("generation").jsonPrimitive.long,
            rawSha256 = value.requiredString("rawSha256"),
        )
    }
}

internal class PluginUpdatePolicyStore(private val root: Path) {
    private val path = root.resolve("plugin-repositories/update-policy.json")
    private val json = Json { ignoreUnknownKeys = false }

    fun read(): PluginUpdatePolicy = PluginStoreTransactionLock.withLock(root) { readState().policy }

    fun readAuditFacts(): List<PluginRepositoryAuditFact> =
        PluginStoreTransactionLock.withLock(root) { readState().auditFacts }

    fun write(
        value: PluginUpdatePolicy,
        expectedRevision: Long,
        atEpochMillis: Long,
    ): PluginUpdatePolicy = PluginStoreTransactionLock.withLock(root) {
        val current = readState()
        require(current.policy.revision == expectedRevision) { "plugin update policy revision conflict" }
        val updated = value.copy(revision = current.policy.revision + 1)
        val audit = PluginRepositoryAuditFact(
            kind = "update-policy",
            fields = mapOf(
                "revision" to updated.revision.toString(),
                "automaticDownload" to updated.automaticDownload.toString(),
                "automaticSelection" to updated.automaticSelection.toString(),
                "allowDowngrade" to updated.allowDowngrade.toString(),
            ),
            atEpochMillis = atEpochMillis,
        )
        atomicWrite(path, encode(StoredUpdatePolicy(updated, current.auditFacts + audit)).toString().encodeToByteArray())
        updated
    }

    private fun readState(): StoredUpdatePolicy {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return StoredUpdatePolicy(PluginUpdatePolicy(), emptyList())
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
            "plugin update policy is not a regular file"
        }
        val value = json.parseToJsonElement(Files.newBufferedReader(path).use { it.readText() }).jsonObject
        require(
            value.keys == setOf("revision", "automaticDownload", "automaticSelection", "allowDowngrade", "mutations"),
        ) {
            "plugin update policy has missing or unknown fields"
        }
        return StoredUpdatePolicy(
            policy = PluginUpdatePolicy(
                revision = value.getValue("revision").jsonPrimitive.long,
                automaticDownload = value.getValue("automaticDownload").jsonPrimitive.boolean,
                automaticSelection = value.getValue("automaticSelection").jsonPrimitive.boolean,
                allowDowngrade = value.getValue("allowDowngrade").jsonPrimitive.boolean,
            ),
            auditFacts = value.getValue("mutations").jsonArray.map { element ->
                val fact = element.jsonObject
                require(fact.keys == setOf("kind", "fields", "atEpochMillis")) {
                    "invalid update policy mutation fact"
                }
                PluginRepositoryAuditFact(
                    kind = fact.requiredString("kind"),
                    fields = fact.getValue("fields").jsonObject.mapValues { (_, field) ->
                        field.takeUnless { it is JsonNull }?.jsonPrimitive?.content
                    },
                    atEpochMillis = fact.getValue("atEpochMillis").jsonPrimitive.long,
                )
            },
        )
    }

    private fun encode(value: StoredUpdatePolicy): JsonObject = JsonObject(
        linkedMapOf(
            "revision" to JsonPrimitive(value.policy.revision),
            "automaticDownload" to JsonPrimitive(value.policy.automaticDownload),
            "automaticSelection" to JsonPrimitive(value.policy.automaticSelection),
            "allowDowngrade" to JsonPrimitive(value.policy.allowDowngrade),
            "mutations" to JsonArray(value.auditFacts.map { fact ->
                JsonObject(
                    linkedMapOf(
                        "kind" to JsonPrimitive(fact.kind),
                        "fields" to JsonObject(fact.fields.mapValues { (_, field) ->
                            field?.let(::JsonPrimitive) ?: JsonNull
                        }),
                        "atEpochMillis" to JsonPrimitive(fact.atEpochMillis),
                    ),
                )
            }),
        ),
    )

    private data class StoredUpdatePolicy(
        val policy: PluginUpdatePolicy,
        val auditFacts: List<PluginRepositoryAuditFact>,
    )
}

internal class PluginRepositoryAuditStore(private val root: Path) {
    private val auditRoot = root.resolve("plugin-repositories/audit")

    fun recordDecision(fact: PluginUpdateDecisionFact) = PluginStoreTransactionLock.withLock(root) {
        atomicWrite(
            auditRoot.resolve("${fact.decidedAtEpochMillis}-${fact.decisionId}.decision.json"),
            JsonObject(
                linkedMapOf(
                    "decisionId" to JsonPrimitive(fact.decisionId),
                    "repositoryId" to JsonPrimitive(fact.repositoryId),
                    "catalogGeneration" to JsonPrimitive(fact.catalogGeneration),
                    "candidate" to encodeRepositoryReleaseIdentity(fact.candidate),
                    "currentIdentity" to (fact.currentIdentity?.let(::encodeInstalledFeatureIdentity) ?: JsonNull),
                    "accepted" to JsonPrimitive(fact.accepted),
                    "reason" to JsonPrimitive(fact.reason),
                    "decidedAtEpochMillis" to JsonPrimitive(fact.decidedAtEpochMillis),
                ),
            ).toString().encodeToByteArray(),
        )
    }

    fun readDecisions(): List<PluginUpdateDecisionFact> = readDecisionsDiagnostic().first

    fun readDecisionsDiagnostic(): Pair<List<PluginUpdateDecisionFact>, List<PluginRepositoryAuditFact>> = PluginStoreTransactionLock.withLock(root) {
        if (Files.notExists(auditRoot, LinkOption.NOFOLLOW_LINKS)) return@withLock emptyList<PluginUpdateDecisionFact>() to emptyList()
        require(Files.isDirectory(auditRoot, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(auditRoot)) {
            "repository audit root is not a regular directory"
        }
        val unavailable = arrayListOf<PluginRepositoryAuditFact>()
        val records = Files.list(auditRoot).use { entries ->
            entries.filter { it.fileName.toString().endsWith(".decision.json") }.sorted().map { path ->
                val value = Json.parseToJsonElement(Files.newBufferedReader(path).use { it.readText() }).jsonObject
                require(
                    value.keys == setOf(
                        "decisionId", "repositoryId", "catalogGeneration", "candidate", "currentIdentity",
                        "accepted", "reason", "decidedAtEpochMillis",
                    ),
                ) { "invalid update decision audit record" }
                try { PluginUpdateDecisionFact(
                    decisionId = value.requiredString("decisionId"),
                    repositoryId = value.requiredString("repositoryId"),
                    catalogGeneration = value.getValue("catalogGeneration").jsonPrimitive.long,
                    candidate = decodeRepositoryReleaseIdentity(value.getValue("candidate").jsonObject),
                    currentIdentity = value["currentIdentity"]?.takeUnless { it is JsonNull }?.jsonObject
                        ?.let { decodeInstalledFeatureIdentity(it) },
                    accepted = value.getValue("accepted").jsonPrimitive.boolean,
                    reason = value.requiredString("reason"),
                    decidedAtEpochMillis = value.getValue("decidedAtEpochMillis").jsonPrimitive.long,
                ) } catch (failure: org.lsposed.lsprivilege.plugin.host.LegacyPluginIdentityException) {
                    unavailable += PluginRepositoryAuditFact("unavailable-update-decision",
                        mapOf("storageKey" to path.fileName.toString(), "reason" to failure.message),
                        value.getValue("decidedAtEpochMillis").jsonPrimitive.long)
                    null
                }
            }.iterator().asSequence().filterNotNull().toList()
        }
        records to unavailable
    }
}

internal fun requireRepositoryId(value: String): String {
    require(value.matches(Regex("[A-Za-z0-9._-]+"))) { "invalid repository ID" }
    return value
}

private fun encodeRepositoryReleaseIdentity(value: RepositoryReleaseIdentity) = JsonObject(mapOf(
    "release" to JsonPrimitive(value.release.storedReleaseKey()), "descriptionSha256" to JsonPrimitive(value.descriptionSha256),
    "archiveSha256" to JsonPrimitive(value.archiveSha256),
))
private fun decodeRepositoryReleaseIdentity(value: JsonObject): RepositoryReleaseIdentity {
    require(value.keys == setOf("release", "descriptionSha256", "archiveSha256"))
    return RepositoryReleaseIdentity(projectReleaseFromStored(value.requiredString("release")), value.requiredString("descriptionSha256"), value.requiredString("archiveSha256"))
}
private fun encodeInstalledFeatureIdentity(value: InstalledFeatureIdentity) = JsonObject(mapOf(
    "featureId" to JsonPrimitive(value.release.storedReleaseKey()),
))
private fun decodeInstalledFeatureIdentity(value: JsonObject): InstalledFeatureIdentity {
    require(value.keys == setOf("featureId") || value.keys == setOf("featureId", "archiveSha256"))
    return InstalledFeatureIdentity(projectReleaseFromStored(value.requiredString("featureId")))
}

internal fun JsonObject.requiredString(name: String): String = getValue(name).jsonPrimitive.content
