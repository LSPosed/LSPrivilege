package org.lsposed.lsprivilege.plugin.host.distribution

import java.io.InputStream
import java.util.concurrent.atomic.AtomicLong
import org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity

internal data class PluginRepositoryPinnedKey(
    val keyId: String,
    val x509PublicKeyBase64: String,
) {
    init {
        require(keyId.matches(Regex("[A-Za-z0-9._-]+"))) { "invalid repository key ID" }
        require(x509PublicKeyBase64.isNotBlank()) { "empty repository public key" }
    }
}

internal data class PluginRepositoryConfig(
    val repositoryId: String,
    val baseUrl: String,
    val enabled: Boolean = true,
    val refreshIntervalMillis: Long = 6L * 60L * 60L * 1000L,
    val maximumCatalogLifetimeMillis: Long = 30L * 24L * 60L * 60L * 1000L,
    val maximumCatalogBytes: Long = 4L * 1024L * 1024L,
    val connectTimeoutMillis: Int = 15_000,
    val readTimeoutMillis: Int = 30_000,
    val pinnedKeys: List<PluginRepositoryPinnedKey>,
) {
    init {
        require(repositoryId.matches(Regex("[A-Za-z0-9._-]+"))) { "invalid repository ID" }
        require(baseUrl.isNotBlank()) { "empty repository base URL" }
        require(refreshIntervalMillis > 0) { "repository refresh interval must be positive" }
        require(maximumCatalogLifetimeMillis > 0) { "repository catalog lifetime must be positive" }
        require(maximumCatalogBytes > 0) { "repository catalog byte limit must be positive" }
        require(connectTimeoutMillis > 0) { "repository connect timeout must be positive" }
        require(readTimeoutMillis > 0) { "repository read timeout must be positive" }
        require(pinnedKeys.map(PluginRepositoryPinnedKey::keyId).distinct().size == pinnedKeys.size) {
            "duplicate repository key ID"
        }
    }
}

internal sealed interface PluginRepositoryConfigDiagnostic {
    val repositoryId: String

    data class Valid(
        override val repositoryId: String,
        val config: PluginRepositoryConfig,
        val revision: Long,
    ) : PluginRepositoryConfigDiagnostic

    data class Invalid(
        override val repositoryId: String,
        val diagnostic: String,
        val revision: Long? = null,
    ) : PluginRepositoryConfigDiagnostic
}

internal data class RepositoryReleaseIdentity(val release: PluginReleaseIdentity, val descriptionSha256: String, val archiveSha256: String) {
    init {
        require(listOf(descriptionSha256, archiveSha256).all { it.matches(Regex("[0-9a-f]{64}")) }) { "invalid Repository content identity" }
    }
    val installation: InstalledFeatureIdentity get() = InstalledFeatureIdentity(archiveSha256, release)
}

/** A candidate from the signed catalog; the package remains the loading authority. */
internal data class PluginRepositoryCatalogEntry(
    val identity: RepositoryReleaseIdentity,
    val locations: Set<String>,
    val archiveLength: Long,
    val presentation: PluginPresentationDescription,
    val rawPresentation: kotlinx.serialization.json.JsonObject,
) {
    val archiveSha256: String get() = identity.archiveSha256
    init {
        require(locations.isNotEmpty() && locations.none(String::isBlank)) { "Repository content needs locations" }
        require(archiveLength >= 0) { "invalid repository archive length" }
    }
}

internal data class VerifiedPluginRepositoryCatalog(
    val schemaVersion: Int,
    val repositoryId: String,
    val generation: Long,
    val issuedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
    val verifiedKeyId: String,
    val rawSha256: String,
    val entries: List<PluginRepositoryCatalogEntry>,
    val verifiedAtEpochMillis: Long,
) {
    init {
        require(schemaVersion == 1) { "unsupported repository catalog schema" }
        require(repositoryId.matches(Regex("[A-Za-z0-9._-]+"))) { "invalid repository ID" }
        require(generation >= 0) { "invalid repository catalog generation" }
        require(issuedAtEpochMillis >= 0) { "invalid repository catalog issue time" }
        require(expiresAtEpochMillis >= issuedAtEpochMillis) { "invalid repository catalog expiry" }
        require(verifiedKeyId.matches(Regex("[A-Za-z0-9._-]+"))) { "invalid verified key ID" }
        require(rawSha256.matches(Regex("[0-9a-f]{64}"))) { "invalid catalog digest" }
        require(entries.map(PluginRepositoryCatalogEntry::identity).distinct().size == entries.size) {
            "duplicate exact Feature content identity in repository catalog"
        }
    }
}

internal enum class PluginRepositoryFailureCode {
    CONFIG_INVALID,
    DISABLED,
    TRANSPORT,
    HTTP_STATUS,
    LENGTH_LIMIT,
    DOWNLOAD_LIMIT,
    DOWNLOAD_OWNED,
    CANCELED,
    SIGNATURE_MISSING,
    UNKNOWN_KEY,
    SIGNATURE_INVALID,
    CATALOG_INVALID,
    CATALOG_EXPIRED,
    CATALOG_GENERATION_ROLLBACK,
    CONFIG_CHANGED,
    PACKAGE_DIGEST_MISMATCH,
    DOWNGRADE_NOT_ALLOWED,
    AUTOMATIC_DOWNLOAD_DISABLED,
    EXPLICIT_REPLACEMENT_REQUIRED,
    PROVENANCE_UNKNOWN,
    CANDIDATE_STALE,
    INCOMPATIBLE,
}

internal data class PluginRepositoryFailure(
    val code: PluginRepositoryFailureCode,
    val message: String,
    val observedAtEpochMillis: Long,
)

internal data class PluginRepositoryManagementRecord(
    val repositoryId: String,
    val config: PluginRepositoryConfigDiagnostic,
    val catalog: VerifiedPluginRepositoryCatalog?,
    val stale: Boolean,
    val lastFailure: PluginRepositoryFailure?,
)

internal enum class PluginUpdateCandidateKind {
    NOT_INSTALLED,
    UPDATE,
    DOWNGRADE,
    SAME_VERSION,
    INSTALLED,
    INCOMPATIBLE,
    AMBIGUOUS_CURRENT,
    STATE_INVALID,
}

internal data class PluginUpdateCandidate(
    val repositoryId: String,
    val catalogGeneration: Long,
    val entry: PluginRepositoryCatalogEntry,
    val currentIdentity: InstalledFeatureIdentity?,
    val kind: PluginUpdateCandidateKind,
    val diagnostic: String? = null,
)

internal data class PluginUpdatePolicy(
    val revision: Long = 0,
    val automaticDownload: Boolean = false,
    val automaticSelection: Boolean = false,
    val allowDowngrade: Boolean = false,
)

internal data class PluginRepositoryInstallRequest(
    val repositoryId: String,
    val catalogGeneration: Long,
    val identity: RepositoryReleaseIdentity,
    val explicit: Boolean,
    val allowDowngrade: Boolean,
    val archiveUrl: String,
    val replaceFrom: InstalledFeatureIdentity? = null,
)

internal data class PluginUpdateDecisionFact(
    val decisionId: String,
    val repositoryId: String,
    val catalogGeneration: Long,
    val candidate: RepositoryReleaseIdentity,
    val currentIdentity: InstalledFeatureIdentity?,
    val accepted: Boolean,
    val reason: String,
    val decidedAtEpochMillis: Long,
)

internal data class PluginRepositoryAuditFact(
    val kind: String,
    val fields: Map<String, String?>,
    val atEpochMillis: Long,
)

internal enum class PluginDownloadStatus { PREPARED, DOWNLOADING, COMPLETED, CANCELED, FAILED }

internal data class PluginDownloadSnapshot(
    val downloadId: String,
    val repositoryId: String,
    val identity: RepositoryReleaseIdentity,
    val status: PluginDownloadStatus,
    val bytesRead: Long,
    val totalBytes: Long,
    val diagnostic: String? = null,
    val versionName: String,
    val versionCode: Long,
)

internal data class PluginDownloadTicket(
    val downloadId: String,
    val repositoryId: String,
    val catalogGeneration: Long,
    val entry: PluginRepositoryCatalogEntry,
    val archiveUrl: String,
    val replaceFrom: InstalledFeatureIdentity? = null,
)

internal data class PluginRepositoryHttpRequest(
    val url: String,
    val connectTimeoutMillis: Int,
    val readTimeoutMillis: Int,
    val cancellation: PluginRepositoryCancellation = PluginRepositoryCancellation(),
)

internal class PluginRepositoryCancellation(
    private val externalIsCanceled: () -> Boolean = { false },
) {
    private val lock = Any()
    private val callbackIds = AtomicLong()
    private val callbacks = linkedMapOf<Long, () -> Unit>()
    private var canceled = false

    fun isCanceled(): Boolean = synchronized(lock) { canceled } || externalIsCanceled()

    fun cancel() {
        val toInvoke = synchronized(lock) {
            if (canceled) return
            canceled = true
            callbacks.values.toList().also { callbacks.clear() }
        }
        toInvoke.forEach { callback ->
            try {
                callback()
            } catch (_: Throwable) {
                // Cancellation remains terminal even if a transport close hook fails.
            }
        }
    }

    fun invokeOnCancel(callback: () -> Unit): AutoCloseable {
        val id = callbackIds.incrementAndGet()
        val invokeImmediately = synchronized(lock) {
            if (canceled || externalIsCanceled()) {
                true
            } else {
                callbacks[id] = callback
                false
            }
        }
        if (invokeImmediately) callback()
        return AutoCloseable { synchronized(lock) { callbacks.remove(id) } }
    }
}

internal interface PluginRepositoryHttpResponse : AutoCloseable {
    val statusCode: Int
    val contentLength: Long?
    val body: InputStream
}

internal fun interface PluginRepositoryTransport {
    fun open(request: PluginRepositoryHttpRequest): PluginRepositoryHttpResponse
}

internal class PluginRepositoryException(
    val code: PluginRepositoryFailureCode,
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)
