package org.lsposed.lsprivilege.plugin.host

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.lsposed.lsprivilege.plugin.core.PluginMetadataCodec

internal class PluginRegistry(private val root: Path) {
    private val pluginsRoot = root.resolve("plugins")
    private val cachePath = root.resolve("plugin-registry.json")
    private val json = Json { ignoreUnknownKeys = false }

    fun refresh(): PluginRegistrySnapshot = refresh(forceRebuild = false)

    fun rebuild(): PluginRegistrySnapshot = refresh(forceRebuild = true)

    private fun refresh(forceRebuild: Boolean): PluginRegistrySnapshot = PluginStoreTransactionLock.withLock(root) {
        val cached = if (forceRebuild) null else readCache()
        val candidates = discoverCandidates()
        var reusedAll = cached != null && cached.keys == candidates.mapTo(linkedSetOf(), Candidate::relativeDirectory)
        val records = ArrayList<PluginCatalogRecord>(candidates.size)

        candidates.forEach { candidate ->
            val result = readCandidate(candidate, cached?.get(candidate.relativeDirectory))
            records += result.record
            reusedAll = reusedAll && result.reused
        }
        validateRecords(records)

        if (reusedAll) {
            return@withLock PluginRegistrySnapshot(records, PluginRegistryCacheCondition.REUSED)
        }

        val persistenceFailure = runCatching { persist(records) }.exceptionOrNull()
        if (persistenceFailure == null) {
            PluginRegistrySnapshot(records, PluginRegistryCacheCondition.REBUILT)
        } else {
            PluginRegistrySnapshot(
                records = records,
                cacheCondition = PluginRegistryCacheCondition.REBUILT_NOT_PERSISTED,
                persistenceDiagnostic = persistenceFailure.message ?: persistenceFailure::class.java.simpleName,
            )
        }
    }

    private fun discoverCandidates(): List<Candidate> {
        if (Files.notExists(pluginsRoot, LinkOption.NOFOLLOW_LINKS)) return emptyList()
        require(!Files.isSymbolicLink(pluginsRoot) && Files.isDirectory(pluginsRoot, LinkOption.NOFOLLOW_LINKS)) {
            "plugin installation root is not a regular directory"
        }
        return try {
            val result = ArrayList<Candidate>()
            list(pluginsRoot).forEach { group ->
                if (!Files.isDirectory(group, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(group)) {
                    result += Candidate(relative(group), group)
                    return@forEach
                }
                list(group).forEach { plugin ->
                    if (!Files.isDirectory(plugin, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(plugin)) {
                        result += Candidate(relative(plugin), plugin)
                        return@forEach
                    }
                    list(plugin)
                        .filterNot { ".replace-" in it.fileName.toString() }
                        .forEach { version -> result += Candidate(relative(version), version) }
                }
            }
            result.sortedBy(Candidate::relativeDirectory)
        } catch (error: Exception) {
            throw IllegalStateException("plugin installation root cannot be listed", error)
        }
    }

    private fun list(directory: Path): List<Path> =
        Files.list(directory).use { paths -> paths.sorted().toList() }

    private fun relative(path: Path): String =
        pluginsRoot.relativize(path).joinToString("/").also(::requireRelativeDirectory)

    private fun readCandidate(candidate: Candidate, cached: CachedRecord?): CandidateResult {
        if (!Files.isDirectory(candidate.path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(candidate.path)) {
            return CandidateResult(
                PluginCatalogRecord.Invalid(candidate.relativeDirectory, null, "installation is not a regular directory"),
                reused = false,
            )
        }
        val bytes = try {
            PluginDirectoryReader.readCatalogManifestBytes(candidate.path)
        } catch (error: Exception) {
            return CandidateResult(
                PluginCatalogRecord.Invalid(
                    candidate.relativeDirectory,
                    null,
                    error.message ?: error::class.java.simpleName,
                ),
                reused = false,
            )
        }
        val digest = sha256Hex(bytes)
        if (cached != null && cached.record.manifestDigest == digest) {
            return CandidateResult(cached.record, reused = true)
        }
        return try {
            val manifest = PluginDirectoryReader.decodeCatalogManifest(bytes)
            val identity = PluginPackageIdentity(
                coordinate = manifest.plugin.coordinate,
                versionCode = manifest.plugin.versionCode,
                target = manifest.target,
            )
            require(candidate.relativeDirectory.split('/').size == 3) {
                "installation directory must be group/plugin/version"
            }
            require(candidate.relativeDirectory == listOf(
                identity.coordinate.groupId,
                identity.coordinate.pluginId,
                identity.directoryName,
            ).joinToString("/")) {
                "installation directory differs from manifest identity"
            }
            CandidateResult(
                PluginCatalogRecord.Valid(candidate.relativeDirectory, digest, identity, manifest),
                reused = false,
            )
        } catch (error: Exception) {
            CandidateResult(
                PluginCatalogRecord.Invalid(
                    candidate.relativeDirectory,
                    digest,
                    error.message ?: error::class.java.simpleName,
                ),
                reused = false,
            )
        }
    }

    private fun readCache(): Map<String, CachedRecord>? {
        if (Files.notExists(cachePath, LinkOption.NOFOLLOW_LINKS)) return null
        return runCatching {
            require(Files.isRegularFile(cachePath, LinkOption.NOFOLLOW_LINKS)) {
                "Registry cache is not a regular file"
            }
            val rootObject = json.parseToJsonElement(cachePath.readUtf8Text()).jsonObject
            require(rootObject.keys == setOf("schema", "records"))
            require(rootObject.getValue("schema").jsonPrimitive.int == CACHE_SCHEMA)
            val records = rootObject.getValue("records").jsonArray.map(::decodeCachedRecord)
            validateRecords(records.map(CachedRecord::record))
            require(records.map { it.record.relativeDirectory }.distinct().size == records.size)
            records.associateBy { it.record.relativeDirectory }
        }.getOrNull()
    }

    private fun decodeCachedRecord(value: JsonElement): CachedRecord {
        val item = value.jsonObject
        val kind = item.requiredString("kind")
        val directory = item.requiredString("directory").also(::requireRelativeDirectory)
        val digest = item.getValue("digest").let { element ->
            if (element is JsonNull) null else element.jsonPrimitive.content.also(::requireDigest)
        }
        return when (kind) {
            "valid" -> {
                require(item.keys == setOf("kind", "directory", "digest", "manifest"))
                val nonNullDigest = requireNotNull(digest)
                val source = item.requiredString("manifest")
                val manifest = PluginMetadataCodec.decodeManifest(source)
                val identity = PluginPackageIdentity(
                    manifest.plugin.coordinate,
                    manifest.plugin.versionCode,
                    manifest.target,
                )
                require(directory == listOf(
                    identity.coordinate.groupId,
                    identity.coordinate.pluginId,
                    identity.directoryName,
                ).joinToString("/"))
                CachedRecord(PluginCatalogRecord.Valid(directory, nonNullDigest, identity, manifest))
            }
            "invalid" -> {
                require(item.keys == setOf("kind", "directory", "digest", "diagnostic"))
                CachedRecord(
                    PluginCatalogRecord.Invalid(directory, digest, item.requiredString("diagnostic")),
                )
            }
            else -> error("unknown Registry record kind")
        }
    }

    private fun persist(records: List<PluginCatalogRecord>) {
        val encoded = JsonObject(
            linkedMapOf(
                "schema" to JsonPrimitive(CACHE_SCHEMA),
                "records" to JsonArray(records.sortedBy(PluginCatalogRecord::relativeDirectory).map(::encodeRecord)),
            ),
        )
        atomicWrite(cachePath, encoded.toString().toByteArray(StandardCharsets.UTF_8))
    }

    private fun encodeRecord(record: PluginCatalogRecord): JsonObject = when (record) {
        is PluginCatalogRecord.Valid -> JsonObject(
            linkedMapOf(
                "kind" to JsonPrimitive("valid"),
                "directory" to JsonPrimitive(record.relativeDirectory),
                "digest" to JsonPrimitive(record.manifestDigest),
                "manifest" to JsonPrimitive(PluginMetadataCodec.canonicalManifest(record.manifest)),
            ),
        )
        is PluginCatalogRecord.Invalid -> JsonObject(
            linkedMapOf(
                "kind" to JsonPrimitive("invalid"),
                "directory" to JsonPrimitive(record.relativeDirectory),
                "digest" to (record.manifestDigest?.let(::JsonPrimitive) ?: JsonNull),
                "diagnostic" to JsonPrimitive(record.diagnostic),
            ),
        )
    }

    private fun validateRecords(records: List<PluginCatalogRecord>) {
        require(records.map(PluginCatalogRecord::relativeDirectory).distinct().size == records.size) {
            "Registry cache contains duplicate directory records"
        }
        val identities = records.filterIsInstance<PluginCatalogRecord.Valid>().map(PluginCatalogRecord.Valid::identity)
        require(identities.distinct().size == identities.size) {
            "Registry cache contains duplicate exact installation identities"
        }
    }

    private fun requireRelativeDirectory(value: String) {
        val parts = value.split('/')
        require(value.isNotEmpty() && parts.size <= 3 && parts.none { it.isEmpty() || it == "." || it == ".." }) {
            "invalid Registry installation directory"
        }
        require('\\' !in value && '\u0000' !in value && !value.startsWith('/')) {
            "invalid Registry installation directory"
        }
    }

    private fun requireDigest(value: String) {
        require(value.matches(Regex("[0-9a-f]{64}"))) { "invalid Registry manifest digest" }
    }

    private fun JsonObject.requiredString(name: String): String = getValue(name).jsonPrimitive.content

    private data class Candidate(val relativeDirectory: String, val path: Path)
    private data class CachedRecord(val record: PluginCatalogRecord)
    private data class CandidateResult(val record: PluginCatalogRecord, val reused: Boolean)

    companion object {
        private const val CACHE_SCHEMA = 1
    }
}
