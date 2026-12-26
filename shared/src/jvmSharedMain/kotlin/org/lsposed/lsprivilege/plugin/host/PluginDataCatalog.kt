package org.lsposed.lsprivilege.plugin.host

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

private class UnsupportedCatalogIdentity : IllegalStateException(
    "Artifact catalog contains legacy package identities; original records are preserved and require explicit migration",
)

@Serializable
internal data class StoredPluginIdentity(val feature: String, val archiveSha256: String)

@Serializable
internal data class StoredModuleIdentity(val plugin: StoredPluginIdentity, val artifact: String, val contentSha256: String)

@Serializable
internal data class StoredExactRef(
    val module: StoredModuleIdentity,
    val extensionPointId: String,
    val extensionId: String,
)

@Serializable
internal data class StoredResourceRef(val module: StoredModuleIdentity, val resourceId: String)

internal fun StoredArtifact.requireRunEligible(ref: org.lsposed.lsprivilege.plugin.api.ArtifactRef) {
    require(!deleted && artifactId == ref.id && kind == ref.kind && payloadDigest == ref.digest) {
        "artifact ref does not match the stored record"
    }
}

@Serializable
internal data class StoredArtifact(
    val artifactId: String,
    val kind: String,
    val payloadDigest: String,
    val displayName: String,
    val mediaType: String,
    val originKind: String,
    val originExtension: StoredExactRef? = null,
    val originResource: StoredResourceRef? = null,
    val originArtifactId: String? = null,
    val objectKey: String? = null,
    val payloadSize: Long = -1,
    val ownerGroupId: String? = null,
    val ownerPluginId: String? = null,
    val retention: String = "persistent",
    val deleted: Boolean = false,
)

@Serializable
private data class CatalogEvent(
    val kind: String,
    val artifact: StoredArtifact? = null,
    val targetId: String? = null,
    val expectedDigest: String? = null,
    val expectedRevision: Long? = null,
    val expectedRecordId: String? = null,
)

@Serializable
private data class UnsignedCommit(
    val sequence: Long,
    val id: String,
    val events: List<CatalogEvent>,
)

@Serializable
private data class SignedCommit(
    val sequence: Long,
    val id: String,
    val events: List<CatalogEvent>,
    val selfDigest: String,
)

@Serializable
private data class LegacyStoredArtifact(
    val artifactId: String,
    val kind: String,
    val payloadDigest: String,
    val displayName: String,
    val mediaType: String,
    val originKind: String,
    val originExtension: StoredExactRef? = null,
    val originResource: StoredResourceRef? = null,
    val originArtifactId: String? = null,
    val deleted: Boolean = false,
) {
    fun current() = StoredArtifact(
        artifactId, kind, payloadDigest, displayName, mediaType, originKind,
        originExtension, originResource, originArtifactId,
        deleted = deleted,
    )
}

@Serializable
private data class LegacyCatalogEvent(
    val kind: String,
    val artifact: LegacyStoredArtifact? = null,
    val targetId: String? = null,
    val expectedDigest: String? = null,
    val expectedRevision: Long? = null,
    val expectedRecordId: String? = null,
) {
    fun current() = CatalogEvent(
        kind, artifact?.current(), targetId, expectedDigest, expectedRevision, expectedRecordId,
    )
}

@Serializable
private data class LegacyUnsignedCommit(
    val sequence: Long,
    val id: String,
    val events: List<LegacyCatalogEvent>,
)

@Serializable
private data class LegacySignedCommit(
    val sequence: Long,
    val id: String,
    val events: List<LegacyCatalogEvent>,
    val selfDigest: String,
)

internal class PluginDataCatalog(
    root: Path,
    private val validateArtifact: (StoredArtifact) -> Unit,
) {
    private val root = root.toAbsolutePath().normalize()
    private val json = Json {
        encodeDefaults = true
        explicitNulls = true
        ignoreUnknownKeys = false
    }
    private val commits = this.root.resolve("catalog/commits")
    private val quarantine = this.root.resolve("quarantine")
    private val sharedState: PluginDataCatalogState
    private var nextSequence: Long
        get() = sharedState.nextSequence
        set(value) {
            sharedState.nextSequence = value
        }
    private val artifacts: LinkedHashMap<String, StoredArtifact>
        get() = sharedState.artifacts

    init {
        createNoFollowDirectories(this.root, Paths.get("catalog", "commits"))
        createNoFollowDirectories(this.root, Paths.get("quarantine"))
        sharedState = catalogStates.computeIfAbsent(this.root) {
            PluginDataCatalogState().also(::replay)
        }
    }

    fun artifact(id: String): StoredArtifact? = synchronized(sharedState) { artifacts[id] }
    fun artifactSnapshot(): Map<String, StoredArtifact> = synchronized(sharedState) { LinkedHashMap(artifacts) }
    fun generations(): StateFlow<Long> = sharedState.generation

    fun signalObservers() = synchronized(sharedState) {
        sharedState.generation.value++
    }

    fun recoverObjectsOnce(recover: (Set<HostObjectRef>) -> HostObjectRecovery) = synchronized(sharedState) {
        if (sharedState.objectsRecovered) return@synchronized
        val referenced = artifacts.values
            .filterNot { it.deleted || it.originKind == "package" || it.objectKey == null }
            .mapTo(linkedSetOf()) { stored ->
                HostObjectRef(requireNotNull(stored.objectKey), stored.payloadSize, stored.payloadDigest)
            }
        val recovery = recover(referenced)
        check(recovery.failures.isEmpty()) {
            "artifact object recovery failed: ${recovery.failures.joinToString()}"
        }
        sharedState.objectsRecovered = true
    }

    fun legacyArtifacts(): List<StoredArtifact> = synchronized(sharedState) {
        artifacts.values.filter {
            !it.deleted && it.originKind != "package" && it.objectKey == null && it.payloadSize < 0
        }
    }

    fun upgradeLegacyArtifact(expected: StoredArtifact, upgraded: StoredArtifact) = synchronized(sharedState) {
        require(artifacts[expected.artifactId] == expected) { "legacy artifact changed before storage upgrade" }
        publish(
            listOf(
                CatalogEvent(
                    kind = "artifact-storage-upgrade",
                    artifact = upgraded,
                    expectedDigest = expected.payloadDigest,
                ),
            ),
        )
    }

    fun createArtifact(value: StoredArtifact) = synchronized(sharedState) {
        publish(listOf(CatalogEvent(kind = "artifact-create", artifact = value)))
    }

    fun reconcilePackageRecords(
        artifactResources: List<StoredArtifact>,
    ) = synchronized(sharedState) {
        val events = ArrayList<CatalogEvent>()
        artifactResources.forEach { desired ->
            val current = artifacts[desired.artifactId]
            if (current == null) {
                events += CatalogEvent(kind = "artifact-create", artifact = desired)
            } else {
                require(
                    !current.deleted && current.originKind == "package" && desired.originKind == "package" &&
                        current.kind == desired.kind && current.originResource == desired.originResource,
                ) { "package artifact resource changed its logical identity" }
                if (current.payloadDigest != desired.payloadDigest ||
                    current.payloadSize < 0 || current.retention != "package"
                ) {
                    events += CatalogEvent(
                        kind = "artifact-update",
                        artifact = desired,
                        expectedDigest = current.payloadDigest,
                    )
                } else {
                    require(current.displayName == desired.displayName && current.mediaType == desired.mediaType) {
                        "package artifact metadata changed without a resource revision"
                    }
                }
            }
        }
        if (events.isNotEmpty()) publish(events)
    }

    fun deleteArtifact(artifactId: String, expectedDigest: String) = synchronized(sharedState) {
        publish(
            listOf(
                CatalogEvent(
                    kind = "artifact-delete",
                    targetId = artifactId,
                    expectedDigest = expectedDigest,
                ),
            ),
        )
    }

    fun updateArtifactRetention(artifactId: String, expectedDigest: String, retention: String) =
        synchronized(sharedState) {
        val current = requireNotNull(artifacts[artifactId]) { "artifact record is missing" }
        publish(
            listOf(
                CatalogEvent(
                    kind = "artifact-retention",
                    artifact = current.copy(retention = retention),
                    expectedDigest = expectedDigest,
                ),
            ),
        )
    }

    private fun replay(state: PluginDataCatalogState) {
        val listed = Files.list(commits).use { it.iterator().asSequence().toList() }
        val malformed = listed.filter { path ->
            !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ||
                runCatching { sequenceFromName(path.fileName.toString()) }.isFailure
        }
        malformed.forEach { quarantine(it, "invalid-commit-filename") }
        val candidates = (listed - malformed.toSet())
            .sortedWith(compareBy<Path> { sequenceFromName(it.fileName.toString()) }.thenBy { it.fileName.toString() })
        val duplicateSequences = candidates.groupBy { sequenceFromName(it.fileName.toString()) }
            .filterValues { it.size > 1 }.keys
        val duplicateIds = candidates.mapNotNull { path ->
            runCatching {
                json.decodeFromString(SignedCommit.serializer(), path.readUtf8Text()).id
            }.getOrNull()
        }.groupingBy { it }.eachCount().filterValues { it > 1 }.keys
        candidates.forEach { path ->
            try {
                val bytes = Files.readAllBytes(path)
                val signed = decodeCommit(bytes)
                require(signed.sequence == sequenceFromName(path.fileName.toString())) { "commit filename sequence differs" }
                require(path.fileName.toString() == "%020d-%s.json".format(signed.sequence, signed.id)) {
                    "commit filename identity differs"
                }
                require(signed.sequence !in duplicateSequences) { "duplicate commit sequence" }
                require(signed.id !in duplicateIds) { "duplicate commit id" }
                apply(signed.events, state.artifacts.toMutableMap())
                apply(signed.events, state.artifacts)
                state.nextSequence = maxOf(state.nextSequence, signed.sequence + 1)
            } catch (error: UnsupportedCatalogIdentity) {
                throw error
            } catch (error: Throwable) {
                quarantine(path, error.message ?: "invalid-commit")
            }
        }
    }

    private fun publish(events: List<CatalogEvent>) {
        val nextArtifacts = LinkedHashMap(artifacts)
        apply(events, nextArtifacts)
        val sequence = nextSequence++
        val id = UUID.randomUUID().toString()
        val unsigned = UnsignedCommit(sequence, id, events)
        val signed = SignedCommit(sequence, id, events, dataSha256(canonical(unsigned)))
        val name = "%020d-%s.json".format(sequence, id)
        val destination = commits.resolve(name)
        atomicWriteNew(destination, canonical(signed)) {
            sharedState.artifacts = nextArtifacts
            sharedState.generation.value++
        }
    }

    private fun apply(
        events: List<CatalogEvent>,
        artifactState: MutableMap<String, StoredArtifact>,
    ) {
        events.forEach { event ->
            when (event.kind) {
                "artifact-create" -> {
                    val value = requireNotNull(event.artifact)
                    require(value.artifactId !in artifactState) { "artifact record already exists" }
                    require(!value.deleted) { "new artifact record is already deleted" }
                    if (value.originKind == "package" || value.objectKey != null) validateArtifact(value)
                    artifactState[value.artifactId] = value
                }
                "artifact-update" -> {
                    val value = requireNotNull(event.artifact)
                    val current = requireNotNull(artifactState[value.artifactId]) { "artifact record is missing" }
                    require(!current.deleted && current.payloadDigest == event.expectedDigest) {
                        "artifact revision CAS failed"
                    }
                    require(
                        current.kind == value.kind && current.originKind == "package" &&
                            value.originKind == "package" && current.originResource == value.originResource &&
                            !value.deleted,
                    ) { "package artifact update cannot change logical identity" }
                    validateArtifact(value)
                    artifactState[value.artifactId] = value
                }
                "artifact-delete" -> {
                    val id = requireNotNull(event.targetId)
                    val current = requireNotNull(artifactState[id]) { "artifact record is missing" }
                    require(!current.deleted && current.payloadDigest == event.expectedDigest) {
                        "artifact delete precondition failed"
                    }
                    artifactState[id] = current.copy(deleted = true)
                }
                "artifact-retention" -> {
                    val value = requireNotNull(event.artifact)
                    val current = requireNotNull(artifactState[value.artifactId]) { "artifact record is missing" }
                    require(!current.deleted && current.payloadDigest == event.expectedDigest) {
                        "artifact retention precondition failed"
                    }
                    require(current.copy(retention = value.retention) == value) {
                        "artifact retention update changed immutable metadata"
                    }
                    require(value.retention == "persistent" || value.retention == "pinned") {
                        "invalid artifact retention"
                    }
                    artifactState[value.artifactId] = value
                }
                "artifact-storage-upgrade" -> {
                    val value = requireNotNull(event.artifact)
                    val current = requireNotNull(artifactState[value.artifactId]) { "artifact record is missing" }
                    require(!current.deleted && current.payloadDigest == event.expectedDigest) {
                        "artifact storage upgrade precondition failed"
                    }
                    require(
                        current.copy(
                            objectKey = value.objectKey,
                            payloadSize = value.payloadSize,
                            ownerGroupId = value.ownerGroupId,
                            ownerPluginId = value.ownerPluginId,
                            retention = value.retention,
                        ) == value,
                    ) { "artifact storage upgrade changed logical metadata" }
                    validateArtifact(value)
                    artifactState[value.artifactId] = value
                }
                else -> error("unknown catalog event ${event.kind}")
            }
        }
    }

    private fun decodeCommit(bytes: ByteArray): SignedCommit {
        val text = bytes.toString(StandardCharsets.UTF_8)
        val document = json.parseToJsonElement(text) as? JsonObject
        val events = document?.get("events") as? JsonArray
        events?.forEach { event ->
            val artifact = (event as? JsonObject)?.get("artifact") as? JsonObject
            listOf("originExtension", "originResource").forEach { field ->
                val origin = artifact?.get(field) as? JsonObject
                if (origin != null && "plugin" in origin && "moduleId" in origin && "module" !in origin) {
                    throw UnsupportedCatalogIdentity()
                }
            }
        }
        val current = runCatching { json.decodeFromString(SignedCommit.serializer(), text) }.getOrNull()
        if (current != null) {
            val unsigned = UnsignedCommit(current.sequence, current.id, current.events)
            if (dataSha256(canonical(unsigned)) == current.selfDigest && bytes.contentEquals(canonical(current))) {
                return current
            }
        }
        val legacy = json.decodeFromString(LegacySignedCommit.serializer(), text)
        val unsigned = LegacyUnsignedCommit(legacy.sequence, legacy.id, legacy.events)
        require(dataSha256(json.encodeToString(unsigned).encodeToByteArray()) == legacy.selfDigest) {
            "legacy commit self digest differs"
        }
        require(bytes.contentEquals(json.encodeToString(legacy).encodeToByteArray())) {
            "legacy commit is not canonical JSON"
        }
        return SignedCommit(
            legacy.sequence,
            legacy.id,
            legacy.events.map(LegacyCatalogEvent::current),
            legacy.selfDigest,
        )
    }

    private fun quarantine(path: Path, reason: String) {
        val safe = reason.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(40).ifEmpty { "invalid" }
        var target = quarantine.resolve("${path.fileName}-$safe")
        var suffix = 1
        while (Files.exists(target)) target = quarantine.resolve("${path.fileName}-$safe-${suffix++}")
        Files.move(path, target, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun canonical(value: UnsignedCommit): ByteArray = json.encodeToString(value).encodeToByteArray()
    private fun canonical(value: SignedCommit): ByteArray = json.encodeToString(value).encodeToByteArray()

    companion object {
        private val catalogStates = ConcurrentHashMap<Path, PluginDataCatalogState>()

        internal fun resetForProcessRestartForTest(root: Path) {
            catalogStates.remove(root.toAbsolutePath().normalize())
        }
    }
}

private data class PluginDataCatalogState(
    var nextSequence: Long = 1L,
    var artifacts: LinkedHashMap<String, StoredArtifact> = LinkedHashMap(),
    var objectsRecovered: Boolean = false,
    val generation: MutableStateFlow<Long> = MutableStateFlow(0L),
)

internal fun atomicWriteNew(path: Path, content: ByteArray, onPublished: () -> Unit = {}) {
    Files.createDirectories(path.parent)
    val temporary = path.parent.resolve(".${path.fileName}.${UUID.randomUUID()}.tmp")
    try {
        java.nio.channels.FileChannel.open(
            temporary,
            java.nio.file.StandardOpenOption.CREATE_NEW,
            java.nio.file.StandardOpenOption.WRITE,
        ).use { channel ->
            val buffer = java.nio.ByteBuffer.wrap(content)
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
        }
        Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE)
        onPublished()
        java.nio.channels.FileChannel.open(path.parent, java.nio.file.StandardOpenOption.READ).use { it.force(true) }
    } finally {
        Files.deleteIfExists(temporary)
    }
}

internal fun dataSha256(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun dataSha256(path: Path): String = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    digest.digest().joinToString("") { "%02x".format(it) }
}

private fun sequenceFromName(name: String): Long =
    name.substringBefore('-').toLongOrNull() ?: throw IllegalArgumentException("invalid commit filename")

internal fun createNoFollowDirectories(root: Path, relative: Path) {
    require(!relative.isAbsolute && relative.none { it.toString() == ".." }) { "data directory path escapes root" }
    if (Files.exists(root, LinkOption.NOFOLLOW_LINKS)) {
        require(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(root)) {
            "data root is not a no-follow directory"
        }
    } else {
        Files.createDirectory(root)
    }
    var current = root
    relative.forEach { segment ->
        current = current.resolve(segment.toString())
        if (Files.exists(current, LinkOption.NOFOLLOW_LINKS)) {
            require(Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(current)) {
                "data path contains a symbolic link or non-directory"
            }
        } else {
            Files.createDirectory(current)
        }
    }
}

internal fun createNoFollowDirectory(path: Path) {
    val requested = path.toAbsolutePath().normalize()
    var existing = requested
    while (Files.notExists(existing, LinkOption.NOFOLLOW_LINKS)) {
        existing = requireNotNull(existing.parent) { "data directory has no existing ancestor" }
    }
    require(Files.isDirectory(existing, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(existing)) {
        "data directory ancestor is not a no-follow directory"
    }
    createNoFollowDirectories(existing, existing.relativize(requested))
}

internal fun requireNoFollowFile(root: Path, path: Path) {
    require(path.normalize().startsWith(root.normalize())) { "path escapes authority root" }
    require(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(root)) {
        "authority root is not a no-follow directory"
    }
    var current = root
    root.relativize(path).forEachIndexed { index, segment ->
        current = current.resolve(segment.toString())
        require(!Files.isSymbolicLink(current)) { "path contains a symbolic link" }
        if (index < root.relativize(path).nameCount - 1) {
            require(Files.isDirectory(current, LinkOption.NOFOLLOW_LINKS)) { "path parent is not a directory" }
        }
    }
    require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "path is not a regular file" }
}
