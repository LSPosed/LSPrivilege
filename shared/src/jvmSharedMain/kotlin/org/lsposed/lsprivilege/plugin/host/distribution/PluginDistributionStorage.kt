package org.lsposed.lsprivilege.plugin.host.distribution

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.jar.JarFile
import java.util.jar.JarInputStream
import java.io.InputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipInputStream
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.lsposed.lsprivilege.plugin.host.pluginMaterialPlatform
import org.lsposed.lsprivilege.plugin.host.atomicWrite
import org.lsposed.lsprivilege.plugin.host.deleteTree
import org.lsposed.lsprivilege.plugin.host.requireArchivePath
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity

internal data class DistributionBundle(
    val path: String,
    val sha256: String,
    val size: Long,
    val moduleId: String,
    val module: PluginModuleDescription,
    val description: PluginDescription,
)

internal data class InstalledPluginRelease(
    val identity: PluginReleaseIdentity,
    val moduleIds: List<String>,
    val pluginConfBytes: ByteArray,
    val contentSha256: String,
)

@Serializable internal sealed interface DistributionOriginDiagnostic {
    @Serializable data class Valid(val source: PluginArchiveSourceFact, val installedAtEpochMillis: Long) : DistributionOriginDiagnostic
    @Serializable data object Missing : DistributionOriginDiagnostic
    @Serializable data class Corrupt(val reason: String) : DistributionOriginDiagnostic
}

/** Static standard models and declaration diagnostics; no activated plugin set or Ready instance. */
internal data class InstalledPluginDistribution(
    val directory: Path,
    val archiveSha256: String,
    val archiveLength: Long,
    val origin: DistributionOriginDiagnostic,
    val releases: List<InstalledPluginRelease>,
    val bundles: List<DistributionBundle>,
) {
    val source: PluginArchiveSourceFact? get() = (origin as? DistributionOriginDiagnostic.Valid)?.source
    val installedAtEpochMillis: Long? get() = (origin as? DistributionOriginDiagnostic.Valid)?.installedAtEpochMillis
    val declarationCatalog: List<PluginReleaseDeclarationCatalog> get() = PluginDeclarationCatalog.read(this)

    fun platformView(): InstalledPluginDistribution {
        val selected = bundles.filter { it.description.target.platform == pluginMaterialPlatform() }
        val applicable = releases.filter { release -> selected.any { it.description.release == release.identity && it.sha256 == release.contentSha256 } }
        return if (selected.size == bundles.size && applicable.size == releases.size) this else copy(releases = applicable, bundles = selected)
    }

    fun bundleFor(release: PluginReleaseIdentity, moduleId: String): DistributionBundle = bundles.single {
        it.moduleId == moduleId && it.description.release == release
    }
    fun bundleFile(bundle: DistributionBundle): Path {
        require(bundle in bundles) { "Bundle is not in this distribution" }
        return directory.resolve("content").resolve(requireArchivePath(bundle.path))
    }
}

internal class PreparedPluginDistribution internal constructor(
    content: InstalledPluginDistribution,
    private val dispose: () -> Unit,
) : AutoCloseable {
    var content: InstalledPluginDistribution = content
        internal set
    private var closed = false
    internal fun requireOpen() { check(!closed) { "Prepared distribution is closed" } }
    override fun close() {
        if (closed) return
        closed = true
        dispose()
    }
}

internal data class PluginDistributionInventory(
    val installed: List<InstalledPluginDistribution>,
    val invalid: Map<String, RejectedPluginDistribution>,
)

/** Prepares private immutable content; publication uses the Manager's existing transaction lock. */
internal class PluginDistributionStorage(private val root: Path) {
    private val published = root.resolve("distributions")
    private val staging = root.resolve("distribution-staging")
    private val json = Json { ignoreUnknownKeys = false }

    fun install(archive: FixedPluginArchive, validate: (InstalledPluginDistribution) -> Unit = {}): InstalledPluginDistribution =
        prepare(archive).use { prepared -> validate(prepared.content); publish(prepared) }

    /** Imports verified built-in content without changing Feature selection or withdrawal state. */
    fun importBundled(
        archive: FixedPluginArchive,
        withdrawnReleases: Set<org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity>,
    ): InstalledPluginDistribution? {
        require(archive.source.kind == PluginArchiveSourceKind.BUNDLED) {
            "bundled import requires BUNDLED source provenance"
        }
        return prepare(archive).use { prepared ->
            if (prepared.content.releases.all { org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity( it.identity) in withdrawnReleases }) null else publish(prepared)
        }
    }

    fun prepare(archive: FixedPluginArchive): PreparedPluginDistribution {
        archive.requireValid()
        val destination = published.resolve(archive.sha256)
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) return PreparedPluginDistribution(read(destination).also {
            require(it.archiveSha256 == archive.sha256 && it.archiveLength == archive.length) { "Distribution content identity differs" }
        }, {})
        Files.createDirectories(staging)
        val candidate = Files.createTempDirectory(staging, "install-")
        var failure: Throwable? = null
        var preparedCandidate = false
        try {
            val content = Files.createDirectory(candidate.resolve("content"))
            extract(archive.path, content)
            val models = readContent(archive.path, content)
            Files.copy(archive.path, candidate.resolve("archive.zip"))
            verifyPreparationArchive(candidate.resolve("archive.zip"), archive.length, archive.sha256)
            val record = DistributionOrigin(
                archive.sha256,
                archive.length,
                System.currentTimeMillis(),
                archive.source.kind.name,
                archive.source.repositoryId,
                archive.source.catalogGeneration,
                archive.source.verifiedKeyId,
            )
            atomicWrite(
                candidate.resolve("origin.json"),
                json.encodeToString(DistributionOrigin.serializer(), record).toByteArray(Charsets.UTF_8),
            )
            preparedCandidate = true
            return PreparedPluginDistribution(record.installed(candidate, models.first, models.second)) {
                if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) deleteTree(candidate)
            }
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            if (!preparedCandidate && Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
                try {
                    deleteTree(candidate)
                } catch (cleanup: Throwable) {
                    failure?.addSuppressed(cleanup) ?: throw cleanup
                }
            }
        }
    }

    fun publish(prepared: PreparedPluginDistribution): InstalledPluginDistribution {
        prepared.requireOpen()
        val content = prepared.content
        verifyPreparationArchive(content.directory.resolve("archive.zip"), content.archiveLength, content.archiveSha256)
        Files.createDirectories(published)
        val destination = published.resolve(content.archiveSha256)
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) return read(destination).also {
            require(it.archiveLength == content.archiveLength) { "Distribution content identity differs" }
        }
        require(content.directory.parent == staging) { "Prepared distribution is not owned by this store" }
        Files.move(content.directory, destination, StandardCopyOption.ATOMIC_MOVE)
        return content.copy(directory = destination).also { prepared.content = it }
    }

    private fun verifyPreparationArchive(path: Path, length: Long, sha256: String) {
        requireRegular(path)
        require(Files.size(path) == length && digest(path) == sha256) { "Prepared distribution content identity changed" }
    }

    fun inventory(): List<InstalledPluginDistribution> = inventoryDiagnostic().installed

    fun inventoryDiagnostic(): PluginDistributionInventory {
        if (Files.notExists(published, LinkOption.NOFOLLOW_LINKS)) return PluginDistributionInventory(emptyList(), emptyMap())
        val installed = arrayListOf<InstalledPluginDistribution>()
        val invalid = linkedMapOf<String, RejectedPluginDistribution>()
        Files.list(published).use { entries ->
            entries.iterator().asSequence().sortedBy { it.fileName.toString() }.forEach { directory ->
                try {
                    installed += read(directory)
                } catch (cancelled: java.util.concurrent.CancellationException) {
                    throw cancelled
                } catch (interrupted: java.io.InterruptedIOException) {
                    throw interrupted
                } catch (interrupted: java.nio.channels.ClosedByInterruptException) {
                    throw interrupted
                } catch (failure: Exception) {
                    // A rejected package must not hide unrelated installations. Keep its files and diagnosis.
                    invalid[directory.fileName.toString()] = RejectedPluginDistribution(
                        failure.message ?: failure.javaClass.simpleName, preview(directory))
                }
            }
        }
        return PluginDistributionInventory(installed, invalid)
    }

    private fun preview(directory: Path): List<RejectedPluginDistribution.Release> {
        val result = arrayListOf<RejectedPluginDistribution.Release>()
        // A display-only scan must stay cheap even when strict loading rejected the archive early.
        var remaining = 4 * 1024 * 1024
        try {
            require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(directory))
            val archive = directory.resolve("archive.zip")
            requireRegular(archive)
            ZipFile(archive.toFile()).use { zip ->
                zip.entries().asSequence().filter { !it.isDirectory && it.name.endsWith(".jar") }.forEach { entry ->
                    try {
                        val conf = zip.getInputStream(entry).use { input ->
                            readPluginConf(input, entry.name) { count ->
                                remaining -= count
                                require(remaining >= 0) { "Plugin preview read budget exhausted" }
                            }
                        }
                        result += PluginDescriptionCodec.preview(conf)
                    } catch (failure: Exception) {
                        rethrowInterruptedRead(failure)
                        if (remaining < 0) return result
                        // Other releases in this same archive can still supply display fields.
                    }
                }
            }
        } catch (failure: Exception) {
            rethrowInterruptedRead(failure)
        }
        return result
    }

    private fun rethrowInterruptedRead(failure: Exception) {
        if (failure is java.util.concurrent.CancellationException || failure is java.io.InterruptedIOException ||
            failure is java.nio.channels.ClosedByInterruptException) throw failure
    }

    /** Called under the original Manager lock; a repaired package must not be removed from a stale row. */
    fun removeRejected(address: String) {
        require(Files.isDirectory(published, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(published))
        val directory = published.resolve(address).normalize()
        require(address.isNotBlank() && directory.parent == published && directory.fileName.toString() == address) {
            "Invalid installation directory"
        }
        require(address in inventoryDiagnostic().invalid) { "This plugin package is no longer rejected; refresh the list" }
        if (Files.isSymbolicLink(directory)) Files.delete(directory) else deleteTree(directory)
    }

    private fun read(directory: Path): InstalledPluginDistribution {
        require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(directory)) { "Distribution is not an immutable directory" }
        val sha = directory.fileName.toString()
        require(sha.matches(Regex("[0-9a-f]{64}"))) { "Invalid distribution content address" }
        val archive = directory.resolve("archive.zip")
        requireRegular(archive)
        val length = Files.size(archive)
        require(digest(archive) == sha) { "Installed distribution archive identity changed" }
        val (releases, bundles) = readContent(archive, directory.resolve("content"))
        val originPath = directory.resolve("origin.json")
        val origin = if (Files.notExists(originPath, LinkOption.NOFOLLOW_LINKS)) DistributionOriginDiagnostic.Missing else try {
            requireRegular(originPath)
            val record = Files.newBufferedReader(originPath, Charsets.UTF_8).use { json.decodeFromString(DistributionOrigin.serializer(), it.readText()) }
            require(record.sha256 == sha && record.length == length && record.installedAt >= 0) { "Distribution provenance differs from its content address" }
            record.diagnostic()
        } catch (error: Exception) {
            DistributionOriginDiagnostic.Corrupt(error.message ?: error::class.java.simpleName)
        }
        return InstalledPluginDistribution(directory, sha, length, origin, releases, bundles)
    }

    private fun extract(archive: Path, content: Path) {
        val seen = hashSetOf<String>()
        ZipInputStream(Files.newInputStream(archive)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                val relative = requireArchivePath(entry.name)
                require(seen.add(entry.name)) { "Duplicate distribution ZIP entry ${entry.name}" }
                val target = content.resolve(relative).normalize()
                require(target.startsWith(content)) { "Distribution entry escapes its directory" }
                if (entry.isDirectory) Files.createDirectories(target) else {
                    Files.createDirectories(target.parent)
                    Files.newOutputStream(target, StandardOpenOption.CREATE_NEW).use(zip::copyTo)
                }
                zip.closeEntry()
            }
        }
    }

    private fun readContent(archive: Path, content: Path): Pair<List<InstalledPluginRelease>, List<DistributionBundle>> = ZipFile(archive.toFile()).use { zip ->
        require(Files.isDirectory(content, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(content)) { "Distribution content directory is missing" }
        val jarEntries = zip.entries().asSequence().filter { !it.isDirectory && it.name.endsWith(".jar") }
            .sortedBy { it.name }.toList()
        require(jarEntries.isNotEmpty()) { "Plugin distribution has no release JARs" }
        val releases = arrayListOf<InstalledPluginRelease>()
        val bundles = arrayListOf<DistributionBundle>()
        val releaseIds = hashSetOf<Pair<PluginReleaseIdentity, String>>()
        jarEntries.forEach { entry ->
            val relative = requireArchivePath(entry.name).toString().replace('\\', '/')
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            val installed = content.resolve(relative)
            requireRegular(installed)
            require(Files.readAllBytes(installed).contentEquals(bytes)) { "Installed release bytes differ from the fixed archive: $relative" }
            val pluginConf = readPluginConf(bytes, relative)
            val description = PluginDescriptionCodec.decode(pluginConf, relative)
            require(description.target.platform in setOf("android", "jvm")) { "Unsupported plugin platform in $relative: ${description.target.platform}" }
            val release = description.release
            require(relative == distributionReleasePath(release, description.target.platform)) { "Release path differs from plugin.conf identity: $relative" }
            val identity = release
            require(releaseIds.add(identity to description.target.platform)) { "Distribution repeats plugin release identity: $identity" }
            if (description.target.platform != pluginMaterialPlatform()) return@forEach
            val contentSha256 = digest(installed)
            description.modules.forEach { module ->
                bundles += DistributionBundle(relative, contentSha256, Files.size(installed), module.id, module, description)
            }
            releases += InstalledPluginRelease(identity, description.modules.map(PluginModuleDescription::id), pluginConf, contentSha256)
        }
        require(releases.isNotEmpty()) { "IncompatiblePlatformPayload: distribution has no ${pluginMaterialPlatform()} material" }
        require(bundles.map { it.description.release to it.moduleId }.distinct().size == bundles.size) {
            "Distribution repeats plugin module identity"
        }
        releases to bundles
    }

    fun requireReleaseContent(installed: InstalledPluginDistribution, identity: PluginReleaseIdentity, expectedSha256: String) {
        require(sha256(releaseContent(installed, identity)) == expectedSha256) { "plugin.conf differs from its captured release identity" }
    }

    fun releaseContent(installed: InstalledPluginDistribution, identity: PluginReleaseIdentity): ByteArray =
        installed.releases.single { it.identity == identity }.pluginConfBytes.copyOf()

    private fun requireRegular(path: Path) {
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) { "Distribution input is not a regular file: $path" }
    }

    private fun digest(path: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    @Serializable
    private data class DistributionOrigin(
        val sha256: String, val length: Long, val installedAt: Long, val sourceKind: String,
        val repositoryId: String?, val catalogGeneration: Long?, val verifiedKeyId: String?,
    ) {
        fun installed(directory: Path, releases: List<InstalledPluginRelease>, bundles: List<DistributionBundle>) = InstalledPluginDistribution(
            directory, sha256, length, diagnostic(), releases, bundles,
        )
        fun diagnostic() = DistributionOriginDiagnostic.Valid(
            PluginArchiveSourceFact(PluginArchiveSourceKind.valueOf(sourceKind), repositoryId, catalogGeneration, verifiedKeyId), installedAt,
        )
    }
}

private fun distributionReleasePath(release: PluginReleaseDescription, target: String): String = requireArchivePath(
    "${release.authorPackage.replace('.', '/')}/@group/${release.groupPackage.replace('.', '/')}/@plugin/${release.id}/${release.versionCode}/${release.contractHash}/${release.id}-$target.jar",
).toString().replace('\\', '/')

/** Reads the exact plugin.conf bytes from the release path already validated by readContent. */
internal fun distributionReleaseContent(archive: Path, identity: PluginReleaseIdentity, relativePath: String): ByteArray =
    ZipFile(archive.toFile()).use { zip ->
        requireArchivePath(relativePath)
        val entry = requireNotNull(zip.getEntry(relativePath)) { "Captured plugin material is missing: $relativePath" }
        require(!entry.isDirectory) { "Captured plugin material is a directory: $relativePath" }
        val pluginConf = readPluginConf(zip.getInputStream(entry).use { it.readBytes() }, relativePath)
        val description = PluginDescriptionCodec.decode(pluginConf, relativePath)
        require(description.release == identity && relativePath == distributionReleasePath(identity, description.target.platform)) {
            "Captured plugin material differs from its fixed identity/path: $identity/$relativePath"
        }
        pluginConf
    }

private fun readPluginConf(jarBytes: ByteArray, where: String): ByteArray =
    readPluginConf(jarBytes.inputStream(), where)

private fun readPluginConf(input: InputStream, where: String, consumePreviewBytes: ((Int) -> Unit)? = null): ByteArray =
    (if (consumePreviewBytes == null) JarInputStream(input) else ZipInputStream(input)).use { jar ->
        var pluginConf: ByteArray? = null
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val entry = jar.nextEntry ?: break
            val isConf = entry.name == "META-INF/lsprivilege/plugin.conf"
            if (isConf) require(pluginConf == null) { "Android release JAR repeats plugin.conf: $where" }
            if (consumePreviewBytes == null) {
                if (isConf) pluginConf = jar.readBytes()
            } else {
                val content = if (isConf) ByteArrayOutputStream() else null
                while (true) {
                    val count = jar.read(buffer)
                    if (count < 0) break
                    consumePreviewBytes(count)
                    content?.write(buffer, 0, count)
                }
                if (isConf) pluginConf = requireNotNull(content).toByteArray()
            }
        }
        requireNotNull(pluginConf) { "Android release JAR has no plugin.conf: $where" }
    }
