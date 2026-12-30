package org.lsposed.lsprivilege.plugin.host.distribution

import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import org.lsposed.lsprivilege.plugin.host.PluginStoreTransactionLock
import org.lsposed.lsprivilege.plugin.host.atomicWrite
import org.lsposed.lsprivilege.plugin.host.deleteTree

internal enum class PluginArchiveSourceKind {
    BUNDLED,
    LOCAL_USER,
    REPOSITORY,
}

@kotlinx.serialization.Serializable
internal data class PluginArchiveSourceFact(
    val kind: PluginArchiveSourceKind,
    val repositoryId: String? = null,
    val catalogGeneration: Long? = null,
    val verifiedKeyId: String? = null,
) {
    init {
        require((kind == PluginArchiveSourceKind.REPOSITORY) == (repositoryId != null)) {
            "only repository archives carry a repository ID"
        }
        require(repositoryId == null || repositoryId.matches(Regex("[A-Za-z0-9._-]+"))) {
            "invalid repository ID"
        }
        require(catalogGeneration == null || catalogGeneration >= 0) { "invalid catalog generation" }
        require(verifiedKeyId == null || verifiedKeyId.isNotBlank()) { "invalid verified key ID" }
        if (kind == PluginArchiveSourceKind.REPOSITORY) {
            require(catalogGeneration != null) { "repository archives require a catalog generation" }
            require(verifiedKeyId != null) { "repository archives require a verified key ID" }
        } else {
            require(catalogGeneration == null) { "only repository archives carry a catalog generation" }
            require(verifiedKeyId == null) { "only repository archives carry a verified key ID" }
        }
    }
}

internal interface PluginArchiveSource {
    val fact: PluginArchiveSourceFact
    val expectedLength: Long?
    val expectedSha256: String?
    fun openStream(): InputStream
}

internal class PathPluginArchiveSource(
    private val path: Path,
    override val fact: PluginArchiveSourceFact,
    override val expectedLength: Long? = null,
    override val expectedSha256: String? = null,
) : PluginArchiveSource {
    override fun openStream(): InputStream {
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
            "plugin archive source is not a regular file"
        }
        return Files.newInputStream(path)
    }
}

internal enum class PluginArchiveStagingFailureCode {
    SOURCE_READ,
    LENGTH_LIMIT,
    LENGTH_MISMATCH,
    DIGEST_MISMATCH,
    CANCELED,
    FIXED_OBJECT_INVALID,
}

internal class PluginArchiveStagingException(
    val code: PluginArchiveStagingFailureCode,
    message: String,
    cause: Throwable? = null,
) : IllegalStateException(message, cause)

internal class FixedPluginArchive internal constructor(
    val path: Path,
    val length: Long,
    val sha256: String,
    val source: PluginArchiveSourceFact,
    internal val token: String,
    private val owner: PluginArchiveStager,
) : AutoCloseable {
    internal fun requireValid() {
        if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) {
            throw PluginArchiveStagingException(
                PluginArchiveStagingFailureCode.FIXED_OBJECT_INVALID,
                "fixed plugin archive is not a regular file",
            )
        }
        if (Files.size(path) != length) {
            throw PluginArchiveStagingException(
                PluginArchiveStagingFailureCode.FIXED_OBJECT_INVALID,
                "fixed plugin archive length changed",
            )
        }
    }

    override fun close() = owner.release(this)
}

internal class PluginArchiveStager(private val root: Path) {
    private val stagingRoot = root.resolve("plugin-archive-staging")
    private val normalizedRoot = stagingRoot.toAbsolutePath().normalize()

    fun stage(
        source: PluginArchiveSource,
        maximumLength: Long,
        isCanceled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
    ): FixedPluginArchive {
        require(maximumLength >= 0) { "plugin archive length limit must not be negative" }
        source.expectedLength?.let { expected ->
            require(expected >= 0) { "expected plugin archive length must not be negative" }
            if (expected > maximumLength) {
                throw PluginArchiveStagingException(
                    PluginArchiveStagingFailureCode.LENGTH_LIMIT,
                    "plugin archive exceeds the configured length limit",
                )
            }
        }
        source.expectedSha256?.let(::requireSha256)
        val token = UUID.randomUUID().toString()
        val transactionRoot = PluginStoreTransactionLock.withLock(root) {
            recoverAbandonedUnlocked()
            Files.createDirectories(stagingRoot)
            Files.createDirectory(stagingRoot.resolve(token)).also {
                activeTokens.computeIfAbsent(normalizedRoot) { ConcurrentHashMap.newKeySet() }.add(token)
            }
        }
        val archive = transactionRoot.resolve("archive.glplugin.zip")
        try {
            atomicWrite(transactionRoot.resolve("state"), "WRITING\n".encodeToByteArray())
            val digest = MessageDigest.getInstance("SHA-256")
            var length = 0L
            try {
                source.openStream().use { input ->
                    FileChannel.open(
                        archive,
                        StandardOpenOption.CREATE_NEW,
                        StandardOpenOption.WRITE,
                    ).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            if (isCanceled()) {
                                throw PluginArchiveStagingException(
                                    PluginArchiveStagingFailureCode.CANCELED,
                                    "plugin archive staging was canceled",
                                )
                            }
                            val count = input.read(buffer)
                            if (count < 0) break
                            if (count == 0) continue
                            length += count
                            if (length > maximumLength) {
                                throw PluginArchiveStagingException(
                                    PluginArchiveStagingFailureCode.LENGTH_LIMIT,
                                    "plugin archive exceeds the configured length limit",
                                )
                            }
                            digest.update(buffer, 0, count)
                            onProgress(length)
                            var bytes = ByteBuffer.wrap(buffer, 0, count)
                            while (bytes.hasRemaining()) output.write(bytes)
                        }
                        output.force(true)
                    }
                }
            } catch (error: PluginArchiveStagingException) {
                throw error
            } catch (error: Throwable) {
                throw PluginArchiveStagingException(
                    PluginArchiveStagingFailureCode.SOURCE_READ,
                    "plugin archive source could not be fixed",
                    error,
                )
            }
            source.expectedLength?.let { expected ->
                if (length != expected) {
                    throw PluginArchiveStagingException(
                        PluginArchiveStagingFailureCode.LENGTH_MISMATCH,
                        "plugin archive length differs from the source fact",
                    )
                }
            }
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            source.expectedSha256?.let { expected ->
                if (sha256 != expected) {
                    throw PluginArchiveStagingException(
                        PluginArchiveStagingFailureCode.DIGEST_MISMATCH,
                        "plugin archive digest differs from the source fact",
                    )
                }
            }
            atomicWrite(
                transactionRoot.resolve("state"),
                "READY\nlength=$length\nsha256=$sha256\n".encodeToByteArray(),
            )
            FileChannel.open(transactionRoot, StandardOpenOption.READ).use { it.force(true) }
            return FixedPluginArchive(archive, length, sha256, source.fact, token, this)
        } catch (error: Throwable) {
            PluginStoreTransactionLock.withLock(root) {
                activeTokens[normalizedRoot]?.remove(token)
                if (Files.exists(transactionRoot)) deleteTree(transactionRoot)
            }
            throw error
        }
    }

    fun recoverAbandoned() = PluginStoreTransactionLock.withLock(root) { recoverAbandonedUnlocked() }

    internal fun release(fixed: FixedPluginArchive) = PluginStoreTransactionLock.withLock(root) {
        activeTokens[normalizedRoot]?.remove(fixed.token)
        val transactionRoot = stagingRoot.resolve(fixed.token).normalize()
        require(transactionRoot.parent == stagingRoot) { "fixed archive token escapes staging root" }
        if (Files.exists(transactionRoot)) deleteTree(transactionRoot)
    }

    private fun recoverAbandonedUnlocked() {
        if (!Files.isDirectory(stagingRoot, LinkOption.NOFOLLOW_LINKS)) return
        val active = activeTokens[normalizedRoot].orEmpty()
        Files.list(stagingRoot).use { entries ->
            entries.filter { it.fileName.toString() !in active }.forEach(::deleteTree)
        }
    }

    private fun requireSha256(value: String) {
        require(value.matches(Regex("[0-9a-f]{64}"))) { "invalid expected plugin archive SHA-256" }
    }

    private companion object {
        val activeTokens = ConcurrentHashMap<Path, MutableSet<String>>()
    }
}
