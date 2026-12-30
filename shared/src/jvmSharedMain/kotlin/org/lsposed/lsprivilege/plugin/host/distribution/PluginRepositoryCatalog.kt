package org.lsposed.lsprivilege.plugin.host.distribution

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URI
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.long

internal class PluginRepositoryCatalogCoordinator(
    private val configStore: PluginRepositoryConfigStore,
    private val catalogStore: PluginRepositoryCatalogStore,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = false }

    fun putConfig(
        config: PluginRepositoryConfig,
        expectedRevision: Long? = null,
    ): PluginRepositoryConfigDiagnostic = configStore.put(config, expectedRevision)

    fun deleteConfig(repositoryId: String, expectedRevision: Long? = null): Boolean =
        configStore.delete(repositoryId, expectedRevision)

    fun refresh(
        repositoryId: String,
        transport: PluginRepositoryTransport,
        isCanceled: () -> Boolean = { false },
    ): VerifiedPluginRepositoryCatalog {
        val startedAt = clock()
        val diagnostic = configStore.read(repositoryId)
        val valid = diagnostic as? PluginRepositoryConfigDiagnostic.Valid
            ?: fail(
                repositoryId,
                PluginRepositoryFailureCode.CONFIG_INVALID,
                (diagnostic as? PluginRepositoryConfigDiagnostic.Invalid)?.diagnostic
                    ?: "repository configuration is missing",
                startedAt,
            )
        val config = valid.config
        if (!config.enabled) fail(repositoryId, PluginRepositoryFailureCode.DISABLED, "repository is disabled", startedAt)
        if (config.pinnedKeys.isEmpty()) {
            fail(repositoryId, PluginRepositoryFailureCode.CONFIG_INVALID, "repository has no pinned key", startedAt)
        }
        try {
            val rawCatalog = get(
                transport,
                config,
                resolveUrl(config.baseUrl, "repository-catalog.json"),
                config.maximumCatalogBytes,
                isCanceled = isCanceled,
            )
            val rawSignature = get(
                transport,
                config,
                resolveUrl(config.baseUrl, "repository-catalog.json.sig"),
                MAXIMUM_SIGNATURE_DOCUMENT_BYTES,
                missingCode = PluginRepositoryFailureCode.SIGNATURE_MISSING,
                isCanceled = isCanceled,
            )
            val signatureDocument = decodeSignatureDocument(rawSignature)
            val key = config.pinnedKeys.singleOrNull { it.keyId == signatureDocument.keyId }
                ?: throw PluginRepositoryException(
                    PluginRepositoryFailureCode.UNKNOWN_KEY,
                    "catalog signature names an unpinned repository key",
                )
            verify(rawCatalog, signatureDocument.signature, key)
            val parsed = decodeCatalog(rawCatalog, URI(resolveUrl(config.baseUrl, "repository-catalog.json")), key.keyId, clock())
            return configStore.transaction {
                val completedAt = clock()
                val latest = configStore.read(repositoryId) as? PluginRepositoryConfigDiagnostic.Valid
                if (latest?.revision != valid.revision || latest.config != config) {
                    throw PluginRepositoryException(
                        PluginRepositoryFailureCode.CONFIG_CHANGED,
                        "repository configuration changed during refresh",
                    )
                }
                val catalog = parsed.copy(verifiedAtEpochMillis = completedAt)
                requireCatalogPolicy(config, catalog, completedAt)
                val stored = try {
                    catalogStore.read(repositoryId)
                } catch (error: Throwable) {
                    throw PluginRepositoryException(
                        PluginRepositoryFailureCode.CATALOG_INVALID,
                        "verified catalog storage is corrupt",
                        error,
                    )
                }
                if (stored != null && catalog.generation < stored.generation) {
                    throw PluginRepositoryException(
                        PluginRepositoryFailureCode.CATALOG_GENERATION_ROLLBACK,
                        "repository catalog generation moved backwards",
                    )
                }
                if (stored != null && catalog.generation == stored.generation && catalog.rawSha256 != stored.rawSha256) {
                    throw PluginRepositoryException(
                        PluginRepositoryFailureCode.CATALOG_INVALID,
                        "repository changed bytes without advancing catalog generation",
                    )
                }
                catalogStore.publish(
                    repositoryId,
                    StoredRepositoryCatalogEnvelope(
                        rawCatalog = rawCatalog,
                        keyId = key.keyId,
                        signature = signatureDocument.signature,
                        verifiedAtEpochMillis = completedAt,
                        generation = catalog.generation,
                        rawSha256 = catalog.rawSha256,
                    ),
                )
                catalog
            }
        } catch (error: PluginRepositoryException) {
            catalogStore.recordFailure(
                repositoryId,
                PluginRepositoryFailure(error.code, error.message.orEmpty(), clock()),
            )
            throw error
        } catch (error: Throwable) {
            val wrapped = PluginRepositoryException(
                PluginRepositoryFailureCode.TRANSPORT,
                "repository refresh failed: ${error.message ?: error::class.java.simpleName}",
                error,
            )
            catalogStore.recordFailure(
                repositoryId,
                PluginRepositoryFailure(wrapped.code, wrapped.message.orEmpty(), clock()),
            )
            throw wrapped
        }
    }

    fun managementRecords(): List<PluginRepositoryManagementRecord> {
        val now = clock()
        return configStore.readAll().map { diagnostic ->
            val valid = diagnostic as? PluginRepositoryConfigDiagnostic.Valid
            var storageFailure: PluginRepositoryFailure? = null
            val envelope = valid?.let { config ->
                runCatching { catalogStore.read(config.repositoryId) }.getOrElse { error ->
                    storageFailure = PluginRepositoryFailure(
                        PluginRepositoryFailureCode.CATALOG_INVALID,
                        "verified catalog storage is corrupt: ${error.message ?: error::class.java.simpleName}",
                        now,
                    )
                    null
                }
            }
            val catalog = valid?.let { config ->
                envelope?.let { stored ->
                    runCatching { verifyEnvelope(config.config, stored, now, allowExpired = true) }.getOrElse { error ->
                        storageFailure = PluginRepositoryFailure(
                            (error as? PluginRepositoryException)?.code ?: PluginRepositoryFailureCode.CATALOG_INVALID,
                            error.message ?: error::class.java.simpleName,
                            now,
                        )
                        null
                    }
                }
            }
            val failure = storageFailure ?: catalogStore.readFailure(diagnostic.repositoryId)
            PluginRepositoryManagementRecord(
                repositoryId = diagnostic.repositoryId,
                config = diagnostic,
                catalog = catalog,
                stale = catalog == null ||
                    now > catalog.expiresAtEpochMillis ||
                    now - catalog.verifiedAtEpochMillis >=
                    valid.config.refreshIntervalMillis ||
                    failure != null,
                lastFailure = failure,
            )
        }.sortedBy(PluginRepositoryManagementRecord::repositoryId)
    }

    fun currentCatalog(repositoryId: String): VerifiedPluginRepositoryCatalog {
        val now = clock()
        val config = currentConfig(repositoryId)
        if (!config.enabled) throw PluginRepositoryException(PluginRepositoryFailureCode.DISABLED, "repository is disabled")
        val envelope = catalogStore.read(repositoryId)
            ?: throw PluginRepositoryException(PluginRepositoryFailureCode.CATALOG_INVALID, "repository has no verified catalog")
        return verifyEnvelope(config, envelope, now, allowExpired = false)
    }

    fun currentConfig(repositoryId: String): PluginRepositoryConfig =
        (configStore.read(repositoryId) as? PluginRepositoryConfigDiagnostic.Valid)?.config
            ?: throw PluginRepositoryException(PluginRepositoryFailureCode.CONFIG_INVALID, "repository is not valid")

    private fun verifyEnvelope(
        config: PluginRepositoryConfig,
        envelope: StoredRepositoryCatalogEnvelope,
        now: Long,
        allowExpired: Boolean,
    ): VerifiedPluginRepositoryCatalog {
        val key = config.pinnedKeys.singleOrNull { it.keyId == envelope.keyId }
            ?: throw PluginRepositoryException(
                PluginRepositoryFailureCode.UNKNOWN_KEY,
                "stored catalog was verified by a key that is no longer pinned",
            )
        verify(envelope.rawCatalog, envelope.signature, key)
        if (sha256(envelope.rawCatalog) != envelope.rawSha256) {
            throw PluginRepositoryException(
                PluginRepositoryFailureCode.CATALOG_INVALID,
                "stored catalog digest differs from its verified envelope",
            )
        }
        val catalog = decodeCatalog(envelope.rawCatalog, URI(resolveUrl(config.baseUrl, "repository-catalog.json")), key.keyId, envelope.verifiedAtEpochMillis)
        if (catalog.generation != envelope.generation || catalog.rawSha256 != envelope.rawSha256) {
            throw PluginRepositoryException(
                PluginRepositoryFailureCode.CATALOG_INVALID,
                "stored catalog facts differ from its verified envelope",
            )
        }
        require(catalog.repositoryId == config.repositoryId) { "stored catalog repository identity differs" }
        if (!allowExpired) requireCatalogPolicy(config, catalog, now)
        return catalog
    }

    private fun requireCatalogPolicy(
        config: PluginRepositoryConfig,
        catalog: VerifiedPluginRepositoryCatalog,
        now: Long,
    ) {
        if (catalog.repositoryId != config.repositoryId) {
            throw PluginRepositoryException(PluginRepositoryFailureCode.CATALOG_INVALID, "catalog repository identity differs")
        }
        if (catalog.expiresAtEpochMillis < now) {
            throw PluginRepositoryException(PluginRepositoryFailureCode.CATALOG_EXPIRED, "repository catalog is expired")
        }
        if (catalog.issuedAtEpochMillis > now) {
            throw PluginRepositoryException(
                PluginRepositoryFailureCode.CATALOG_INVALID,
                "repository catalog issue time is in the future",
            )
        }
        if (catalog.expiresAtEpochMillis - catalog.issuedAtEpochMillis > config.maximumCatalogLifetimeMillis) {
            throw PluginRepositoryException(
                PluginRepositoryFailureCode.CATALOG_INVALID,
                "repository catalog lifetime exceeds configured policy",
            )
        }
    }

    private fun decodeSignatureDocument(bytes: ByteArray): SignatureDocument {
        try {
            val value = json.parseToJsonElement(bytes.decodeToString()).jsonObject
            if (value.keys != setOf("keyId", "signature")) {
                throw PluginRepositoryException(
                    PluginRepositoryFailureCode.SIGNATURE_MISSING,
                    "detached signature document has missing or unknown fields",
                )
            }
            return SignatureDocument(
                keyId = value.requiredString("keyId"),
                signature = Base64.getDecoder().decode(value.requiredString("signature")),
            )
        } catch (error: PluginRepositoryException) {
            throw error
        } catch (error: Throwable) {
            throw PluginRepositoryException(
                PluginRepositoryFailureCode.SIGNATURE_MISSING,
                "detached signature document is invalid",
                error,
            )
        }
    }

    private fun verify(raw: ByteArray, signatureBytes: ByteArray, key: PluginRepositoryPinnedKey) {
        try {
            val publicKey = KeyFactory.getInstance("Ed25519", RepositorySignatureProvider.instance).generatePublic(
                X509EncodedKeySpec(Base64.getDecoder().decode(key.x509PublicKeyBase64)),
            )
            val verifier = Signature.getInstance("Ed25519", RepositorySignatureProvider.instance)
            verifier.initVerify(publicKey)
            verifier.update(raw)
            if (!verifier.verify(signatureBytes)) {
                throw PluginRepositoryException(
                    PluginRepositoryFailureCode.SIGNATURE_INVALID,
                    "repository catalog signature is invalid",
                )
            }
        } catch (error: PluginRepositoryException) {
            throw error
        } catch (error: Throwable) {
            throw PluginRepositoryException(
                PluginRepositoryFailureCode.SIGNATURE_INVALID,
                "repository catalog signature could not be verified",
                error,
            )
        }
    }

    private fun decodeCatalog(
        raw: ByteArray,
        catalogUri: URI,
        verifiedKeyId: String,
        verifiedAt: Long,
    ): VerifiedPluginRepositoryCatalog {
        try {
            val value = json.parseToJsonElement(raw.decodeToString()).jsonObject
            require(value.keys == setOf("schemaVersion", "repositoryId", "generation", "issuedAtEpochMillis",
                "expiresAtEpochMillis", "entries")) { "catalog has missing or unknown fields" }
            val entries = value.getValue("entries").jsonArray.map { element ->
                val entry = element.jsonObject
                require(entry.keys == setOf("release", "descriptionSha256", "archiveSha256", "archiveLength", "locations", "presentation"))
                val release = entry.getValue("release").jsonObject
                require(release.keys == setOf("group", "artifact", "version", "variant"))
                val identity = org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity(
                    release.requiredString("group"), release.requiredString("artifact"),
                    release.requiredString("version"), release.requiredString("variant"))
                val locations = entry.getValue("locations").jsonArray.map { location ->
                    require(location.jsonPrimitive.isString && location.jsonPrimitive.content.isNotBlank())
                    catalogUri.resolve(location.jsonPrimitive.content).also { uri ->
                        require(uri.scheme in setOf("http", "https") && uri.host != null && uri.userInfo == null && uri.fragment == null) {
                            "Invalid catalog archive location"
                        }
                    }.toString()
                }.toSet()
                val presentation = entry.getValue("presentation").jsonObject
                PluginRepositoryCatalogEntry(RepositoryReleaseIdentity(identity, entry.requiredString("descriptionSha256"),
                    entry.requiredString("archiveSha256")), locations, entry.getValue("archiveLength").jsonPrimitive.long,
                    PluginDescriptionCodec.decodePresentation(presentation, "repository catalog $identity"), presentation)
            }
            return VerifiedPluginRepositoryCatalog(
                schemaVersion = value.getValue("schemaVersion").jsonPrimitive.int,
                repositoryId = value.requiredString("repositoryId"),
                generation = value.getValue("generation").jsonPrimitive.long,
                issuedAtEpochMillis = value.getValue("issuedAtEpochMillis").jsonPrimitive.long,
                expiresAtEpochMillis = value.getValue("expiresAtEpochMillis").jsonPrimitive.long,
                verifiedKeyId = verifiedKeyId,
                rawSha256 = sha256(raw),
                entries = entries,
                verifiedAtEpochMillis = verifiedAt,
            )
        } catch (error: PluginRepositoryException) {
            throw error
        } catch (error: Throwable) {
            throw PluginRepositoryException(PluginRepositoryFailureCode.CATALOG_INVALID,
                "repository metadata is invalid: ${error.message ?: error::class.java.simpleName}", error)
        }
    }

    private fun get(
        transport: PluginRepositoryTransport,
        config: PluginRepositoryConfig,
        url: String,
        maximumLength: Long,
        missingCode: PluginRepositoryFailureCode = PluginRepositoryFailureCode.HTTP_STATUS,
        isCanceled: () -> Boolean = { false },
    ): ByteArray {
        try {
            if (isCanceled()) {
                throw PluginRepositoryException(PluginRepositoryFailureCode.CANCELED, "repository refresh was canceled")
            }
            transport.open(
                PluginRepositoryHttpRequest(
                    url,
                    config.connectTimeoutMillis,
                    config.readTimeoutMillis,
                    PluginRepositoryCancellation(isCanceled),
                ),
            ).use { response ->
                if (response.statusCode !in 200..299) {
                    throw PluginRepositoryException(
                        if (response.statusCode == 404) missingCode else PluginRepositoryFailureCode.HTTP_STATUS,
                        "repository returned HTTP ${response.statusCode}",
                    )
                }
                response.contentLength?.let { length ->
                    if (length < 0 || length > maximumLength) {
                        throw PluginRepositoryException(
                            PluginRepositoryFailureCode.LENGTH_LIMIT,
                            "repository response exceeds configured byte limit",
                        )
                    }
                }
                return response.body.readBounded(maximumLength, isCanceled)
            }
        } catch (error: PluginRepositoryException) {
            throw error
        } catch (error: Throwable) {
            if (isCanceled()) {
                throw PluginRepositoryException(
                    PluginRepositoryFailureCode.CANCELED,
                    "repository refresh was canceled",
                    error,
                )
            }
            throw PluginRepositoryException(
                PluginRepositoryFailureCode.TRANSPORT,
                "repository transport failed",
                error,
            )
        }
    }

    private fun fail(repositoryId: String, code: PluginRepositoryFailureCode, message: String, now: Long): Nothing {
        catalogStore.recordFailure(repositoryId, PluginRepositoryFailure(code, message, now))
        throw PluginRepositoryException(code, message)
    }

    private data class SignatureDocument(val keyId: String, val signature: ByteArray)

    private companion object {
        const val MAXIMUM_SIGNATURE_DOCUMENT_BYTES = 64L * 1024L
    }
}

private fun InputStream.readBounded(maximumLength: Long, isCanceled: () -> Boolean): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var total = 0L
    while (true) {
        if (isCanceled()) {
            throw PluginRepositoryException(PluginRepositoryFailureCode.CANCELED, "repository refresh was canceled")
        }
        val count = read(buffer)
        if (count < 0) break
        if (count == 0) continue
        total += count
        if (total > maximumLength) {
            throw PluginRepositoryException(
                PluginRepositoryFailureCode.LENGTH_LIMIT,
                "repository response exceeds configured byte limit",
            )
        }
        output.write(buffer, 0, count)
    }
    return output.toByteArray()
}

private fun resolveUrl(baseUrl: String, file: String): String = "${baseUrl.trimEnd('/')}/$file"

internal fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
    .digest(bytes)
    .joinToString("") { "%02x".format(it) }
