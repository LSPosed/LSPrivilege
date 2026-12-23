package org.lsposed.lsprivilege.plugin.host.distribution

import com.ctc.wstx.stax.WstxInputFactory
import java.io.ByteArrayInputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.ServiceLoader
import java.util.UUID
import java.util.jar.JarFile
import java.util.zip.ZipInputStream
import java.util.zip.ZipFile
import java.util.zip.ZipEntry
import javax.xml.stream.XMLInputFactory
import javax.xml.stream.XMLStreamConstants
import javax.xml.stream.XMLStreamException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.apache.felix.utils.repository.StaxParser
import org.lsposed.lsprivilege.plugin.host.atomicWrite
import org.lsposed.lsprivilege.plugin.host.deleteTree
import org.lsposed.lsprivilege.plugin.host.requireArchivePath
import org.osgi.framework.Version
import org.osgi.resource.Resource
import org.osgi.service.feature.Feature
import org.osgi.service.feature.FeatureService
import org.osgi.service.feature.ID

internal data class DistributionBundle(
    val path: String,
    val sha256: String,
    val size: Long,
    val resource: Resource,
    internal val declarationProjection: ByteArray?,
)

internal sealed interface DistributionOriginDiagnostic {
    data class Valid(val source: PluginArchiveSourceFact, val installedAtEpochMillis: Long) : DistributionOriginDiagnostic
    data object Missing : DistributionOriginDiagnostic
    data class Corrupt(val reason: String) : DistributionOriginDiagnostic
}

/** Static standard models and declaration diagnostics; no activated plugin set or Ready instance. */
internal data class InstalledPluginDistribution(
    val directory: Path,
    val archiveSha256: String,
    val archiveLength: Long,
    val origin: DistributionOriginDiagnostic,
    val features: List<Feature>,
    val bundles: List<DistributionBundle>,
) {
    val source: PluginArchiveSourceFact? get() = (origin as? DistributionOriginDiagnostic.Valid)?.source
    val installedAtEpochMillis: Long? get() = (origin as? DistributionOriginDiagnostic.Valid)?.installedAtEpochMillis
    val declarationCatalog: List<FeatureDeclarationCatalog> get() = PluginDeclarationCatalog.read(this)

    fun bundleFor(id: ID): DistributionBundle = bundles.single { it.path == distributionBundlePath(id) }
    fun bundleFile(bundle: DistributionBundle): Path {
        require(bundle in bundles) { "Bundle is not in this distribution" }
        return directory.resolve("content").resolve(requireArchivePath(bundle.path))
    }
}

internal enum class DistributionReclamationStatus { RETAINED, RETIRE_FAILED, PENDING_DELETE, RECLAIMED }
internal data class DistributionReclamationResult(
    val archiveSha256: String,
    val directory: Path,
    val status: DistributionReclamationStatus,
    val detail: String? = null,
)

/** Called under the Manager's existing store transaction lock. */
internal class PluginDistributionStorage(private val root: Path) {
    private val published = root.resolve("distributions")
    private val staging = root.resolve("distribution-staging")
    private val pendingDelete = root.resolve("distribution-pending-delete")
    private val json = Json { ignoreUnknownKeys = false }

    fun install(archive: FixedPluginArchive): InstalledPluginDistribution {
        archive.requireValid()
        Files.createDirectories(published)
        val destination = published.resolve(archive.sha256)
        if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) return read(destination).also {
            require(it.archiveSha256 == archive.sha256 && it.archiveLength == archive.length) { "Distribution content identity differs" }
        }
        Files.createDirectories(staging)
        Files.list(staging).use { entries -> entries.forEach(::deleteTree) }
        val candidate = Files.createTempDirectory(staging, "install-")
        try {
            val content = Files.createDirectory(candidate.resolve("content"))
            extract(archive.path, content)
            val models = readContent(archive.path, content)
            Files.copy(archive.path, candidate.resolve("archive.zip"))
            val record = DistributionOrigin(archive.sha256, archive.length, System.currentTimeMillis(),
                archive.source.kind.name, archive.source.repositoryId, archive.source.catalogGeneration, archive.source.verifiedKeyId)
            atomicWrite(candidate.resolve("origin.json"), json.encodeToString(DistributionOrigin.serializer(), record).toByteArray(Charsets.UTF_8))
            Files.move(candidate, destination, StandardCopyOption.ATOMIC_MOVE)
            return record.installed(destination, models.first, models.second)
        } catch (failure: Throwable) {
            runCatching { if (Files.exists(candidate)) deleteTree(candidate) }.onFailure(failure::addSuppressed)
            throw failure
        }
    }

    fun inventory(): List<InstalledPluginDistribution> {
        if (Files.notExists(published, LinkOption.NOFOLLOW_LINKS)) return emptyList()
        return Files.list(published).use { entries ->
            entries.iterator().asSequence().sortedBy { it.fileName.toString() }.map(::read).toList()
        }
    }

    /** Transfers the exact complete installation out of inventory; the Manager has checked every Feature. */
    fun retire(installed: InstalledPluginDistribution): Path {
        val expected = published.resolve(installed.archiveSha256).toAbsolutePath().normalize()
        require(installed.directory.toAbsolutePath().normalize() == expected) { "Retirement source differs from the installed directory" }
        require(Files.isDirectory(expected, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(expected)) { "Retirement source is missing or invalid" }
        Files.createDirectories(pendingDelete)
        require(Files.isDirectory(pendingDelete, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(pendingDelete)) { "Invalid pending-delete root" }
        val destination = pendingDelete.resolve("${installed.archiveSha256}-${UUID.randomUUID()}")
        require(Files.notExists(destination, LinkOption.NOFOLLOW_LINKS)) { "Pending-delete destination already exists" }
        Files.move(expected, destination, StandardCopyOption.ATOMIC_MOVE)
        return destination
    }

    /** Recovers actual retired paths, including partial deletes. Never derives a published target from SHA. */
    fun reclaimPending(): List<DistributionReclamationResult> {
        if (Files.notExists(pendingDelete, LinkOption.NOFOLLOW_LINKS)) return emptyList()
        require(Files.isDirectory(pendingDelete, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(pendingDelete)) { "Invalid pending-delete root" }
        val owned = Files.list(pendingDelete).use { entries -> entries.iterator().asSequence().sortedBy { it.fileName.toString() }.map { path ->
            require(Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) { "Invalid pending-delete directory: $path" }
            val name = path.fileName.toString()
            require(name.matches(Regex("[0-9a-f]{64}-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))) { "Invalid pending-delete identity: $path" }
            path to name.take(64)
        }.toList() }
        return owned.map { (path, sha) ->
            try {
                Files.walk(path).use { entries -> entries.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
                DistributionReclamationResult(sha, path, DistributionReclamationStatus.RECLAIMED)
            } catch (failure: Exception) {
                DistributionReclamationResult(sha, path, DistributionReclamationStatus.PENDING_DELETE, failure.message ?: failure::class.java.simpleName)
            }
        }
    }

    private fun read(directory: Path): InstalledPluginDistribution {
        require(Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(directory)) { "Distribution is not an immutable directory" }
        val sha = directory.fileName.toString()
        require(sha.matches(Regex("[0-9a-f]{64}"))) { "Invalid distribution content address" }
        val archive = directory.resolve("archive.zip")
        requireRegular(archive)
        val length = Files.size(archive)
        require(digest(archive) == sha) { "Installed distribution archive identity changed" }
        val (features, bundles) = readContent(archive, directory.resolve("content"))
        val originPath = directory.resolve("origin.json")
        val origin = if (Files.notExists(originPath, LinkOption.NOFOLLOW_LINKS)) DistributionOriginDiagnostic.Missing else try {
            requireRegular(originPath)
            val record = Files.newBufferedReader(originPath, Charsets.UTF_8).use { json.decodeFromString(DistributionOrigin.serializer(), it.readText()) }
            require(record.sha256 == sha && record.length == length && record.installedAt >= 0) { "Distribution provenance differs from its content address" }
            record.diagnostic()
        } catch (error: Exception) {
            DistributionOriginDiagnostic.Corrupt(error.message ?: error::class.java.simpleName)
        }
        return InstalledPluginDistribution(directory, sha, length, origin, features, bundles)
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

    private fun readContent(archive: Path, content: Path): Pair<List<Feature>, List<DistributionBundle>> = ZipFile(archive.toFile()).use { zip ->
        require(Files.isDirectory(content, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(content)) { "Distribution content directory is missing" }
        fun metadata(entry: ZipEntry): ByteArray {
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            val extracted = content.resolve(requireArchivePath(entry.name))
            requireRegular(extracted)
            require(Files.readAllBytes(extracted).contentEquals(bytes)) { "Installed metadata differs from its original archive: ${entry.name}" }
            return bytes
        }
        val bytes = metadata(requireNotNull(zip.getEntry("repository.xml")) { "Distribution Repository is missing" })
        val parsed = parsePluginRepositoryXml(bytes)
        require(parsed.referrals.isEmpty()) { "Offline Repository referrals are not implemented by this bounded importer" }
        val bundles = parsed.resources.map { resource ->
            val contentCapability = resource.getCapabilities("osgi.content").single()
            val attributes = contentCapability.attributes
            val relative = relativeContentPath(attributes["url"] as String)
            val sha256 = (attributes["osgi.content"] as String).lowercase()
            val size = (attributes["size"] as Number).toLong()
            require(sha256.matches(Regex("[0-9a-f]{64}")) && size >= 0) { "Invalid Repository content identity" }
            val file = content.resolve(relative)
            requireRegular(file)
            require(Files.size(file) == size && digest(file) == sha256) { "Repository content digest/size mismatch: $relative" }
            val identity = resource.getCapabilities("osgi.identity").single().attributes
            require(identity["type"] in setOf("osgi.bundle", "osgi.fragment")) { "Repository content is not a bundle: $relative" }
            val projection = JarFile(file.toFile()).use { jar ->
                val manifest = requireNotNull(jar.manifest) { "Bundle manifest is missing: $relative" }.mainAttributes
                require(manifest.getValue("Bundle-SymbolicName")?.substringBefore(';')?.trim() == identity["osgi.identity"] &&
                    Version.parseVersion(manifest.getValue("Bundle-Version")) == identity["version"]) {
                    "Bundle manifest differs from Repository identity: $relative"
                }
                jar.getJarEntry(DECLARATION_RESOURCE)?.let { entry -> jar.getInputStream(entry).use { it.readBytes() } }
            }
            DistributionBundle(relative, sha256, size, resource, projection)
        }
        require(bundles.map { it.path }.distinct().size == bundles.size) { "Repository repeats a content path" }
        val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
        val features = zip.entries().asSequence().filter { !it.isDirectory && it.name.endsWith(".osgifeature") }.sortedBy { it.name }
            .map { metadata(it).toString(Charsets.UTF_8).reader().use(service::readFeature) }.toList()
        require(features.isNotEmpty() && features.map { it.id }.distinct().size == features.size) { "Distribution needs distinct standard Features" }
        val indexed = bundles.associateBy { it.path }
        features.forEach { feature -> feature.bundles.forEach { bundle ->
            require(distributionBundlePath(bundle.id) in indexed) { "Feature bundle is not in this Repository: ${bundle.id}" }
        } }
        features to bundles
    }

    fun requireFeatureContent(installed: InstalledPluginDistribution, id: ID, expectedSha256: String) {
        require(sha256(featureContent(installed, id)) == expectedSha256) { "Feature JSON differs from its verified Repository content identity" }
    }

    fun featureContent(installed: InstalledPluginDistribution, id: ID): ByteArray =
        distributionFeatureContent(installed.directory.resolve("archive.zip"), id)

    private fun relativeContentPath(value: String): String {
        val uri = URI(value)
        require(!uri.isAbsolute && uri.rawAuthority == null && uri.rawQuery == null && uri.rawFragment == null) { "Offline content URL must be relative: $value" }
        return requireArchivePath(requireNotNull(uri.normalize().path)).toString().replace('\\', '/')
    }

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
        fun installed(directory: Path, features: List<Feature>, bundles: List<DistributionBundle>) = InstalledPluginDistribution(
            directory, sha256, length, diagnostic(), features, bundles,
        )
        fun diagnostic() = DistributionOriginDiagnostic.Valid(
            PluginArchiveSourceFact(PluginArchiveSourceKind.valueOf(sourceKind), repositoryId, catalogGeneration, verifiedKeyId), installedAt,
        )
    }
}

/** Maven2 layout is projected from the standard ID, never inferred from a filename. */
private fun distributionBundlePath(id: ID): String {
    val classifier = id.classifier.orElse("").let { if (it.isEmpty()) "" else "-$it" }
    val uri = URI("${id.groupId.replace('.', '/')}/${id.artifactId}/${id.version}/${id.artifactId}-${id.version}$classifier.${id.type.orElse("jar")}")
    require(!uri.isAbsolute && uri.rawAuthority == null && uri.rawQuery == null && uri.rawFragment == null) { "Offline bundle ID must have a relative Maven path" }
    return requireArchivePath(requireNotNull(uri.normalize().path)).toString().replace('\\', '/')
}

internal fun parsePluginRepositoryXml(bytes: ByteArray): StaxParser.XmlRepository {
    // Felix caches an unconfigurable default factory; validate the exact bytes before that parser sees them.
    val factory = WstxInputFactory().apply {
        setProperty(XMLInputFactory.SUPPORT_DTD, false)
        setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false)
        xmlResolver = javax.xml.stream.XMLResolver { _, _, _, _ -> throw XMLStreamException("External XML input is not part of an offline distribution") }
    }
    val reader = factory.createXMLStreamReader(ByteArrayInputStream(bytes))
    try {
        while (reader.hasNext()) {
            require(reader.next() != XMLStreamConstants.DTD) { "Repository DTD is not part of an offline distribution" }
        }
    } finally { reader.close() }
    return StaxParser.parse(null, ByteArrayInputStream(bytes))
}

/** Reads exact original Feature bytes from a fixed archive, without installed-source metadata. */
internal fun distributionFeatureContent(archive: Path, id: ID): ByteArray {
    val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
    val matching = ZipFile(archive.toFile()).use { zip ->
        zip.entries().asSequence().filter { !it.isDirectory && it.name.endsWith(".osgifeature") }.mapNotNull { entry ->
            val bytes = zip.getInputStream(entry).use { it.readBytes() }
            if (bytes.toString(Charsets.UTF_8).reader().use(service::readFeature).id == id) bytes else null
        }.toList()
    }
    require(matching.size == 1) { "Distribution does not contain the exact requested Feature" }
    return matching.single()
}
