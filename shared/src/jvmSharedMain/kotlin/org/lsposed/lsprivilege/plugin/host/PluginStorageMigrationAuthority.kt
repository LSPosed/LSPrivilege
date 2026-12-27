package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.channels.FileChannel
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.api.PluginMigrationDescriptor
import org.lsposed.lsprivilege.plugin.api.PluginMigrationInput
import org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind
import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import org.lsposed.lsprivilege.plugin.api.ResourceContractId

internal class PluginStorageAuthorityLayout(
    storageRoot: Path,
    coordinate: PluginCoordinate,
    moduleId: String,
    private val packageIdentity: String,
) {
    private val root = storageRoot.toAbsolutePath().normalize().also { requested ->
        createNoFollowDirectories(requireNotNull(requested.parent), Paths.get(requested.fileName.toString()))
    }
    private val legacyData = root.resolve(Paths.get("data", coordinate.groupId, coordinate.pluginId, moduleId))
    internal val authorityDirectory = root.resolve(Paths.get("authorities", coordinate.groupId, coordinate.pluginId, moduleId))
    internal val generations = root.resolve(Paths.get("data-generations", coordinate.groupId, coordinate.pluginId, moduleId))
    private val json = Json { encodeDefaults = true; explicitNulls = true; ignoreUnknownKeys = false }

    init {
        createNoFollowDirectory(root)
        createNoFollowDirectories(root, root.relativize(legacyData))
        createNoFollowDirectories(root, root.relativize(authorityDirectory))
        createNoFollowDirectories(root, root.relativize(generations))
        PluginStoreTransactionLock.withLock(authorityDirectory) { recoverOrInitialize() }
    }

    fun activeRoot(): Path = PluginStoreTransactionLock.withLock(authorityDirectory) {
        recoverOrInitialize()
        val authority = readAuthority()
        generations.resolve(authority.activeDirectory).also(::requireGenerationDirectory)
    }

    internal fun readAuthority(): StoredStorageAuthority {
        val path = authorityDirectory.resolve(STORAGE_AUTHORITY_FILE)
        requireNoFollowFile(authorityDirectory, path)
        return json.decodeFromString(StoredStorageAuthority.serializer(), Files.readAllBytes(path).toString(Charsets.UTF_8)).also(::validateAuthority)
    }

    internal fun authorityBytes(): ByteArray {
        val path = authorityDirectory.resolve(STORAGE_AUTHORITY_FILE)
        requireNoFollowFile(authorityDirectory, path)
        return Files.readAllBytes(path)
    }

    internal fun writeAuthority(value: StoredStorageAuthority) {
        validateAuthority(value)
        atomicWrite(
            authorityDirectory.resolve(STORAGE_AUTHORITY_FILE),
            json.encodeToString(StoredStorageAuthority.serializer(), value).encodeToByteArray(),
        )
    }

    internal fun recoverInterruptedGeneration() {
        val ledger = authorityDirectory.resolve(STORAGE_PREPARE_LEDGER)
        if (Files.notExists(ledger, LinkOption.NOFOLLOW_LINKS)) return
        requireNoFollowFile(authorityDirectory, ledger)
        val target = Files.readAllBytes(ledger).toString(Charsets.UTF_8)
        require(STORAGE_GENERATION.matches(target)) { "storage migration generation ledger is invalid" }
        val active = runCatching { readAuthority().activeDirectory }.getOrNull()
        if (active != target) deleteGeneration(generations.resolve(target))
        Files.deleteIfExists(ledger)
    }

    private fun recoverOrInitialize() {
        Files.list(generations).use { entries ->
            entries.filter {
                it.fileName.toString().startsWith(".migration-") &&
                    it.toAbsolutePath().normalize() !in activeStorageMigrationStaging
            }
                .sorted()
                .forEach(::deletePreparedStorageDirectory)
        }
        val authorityPath = authorityDirectory.resolve(STORAGE_AUTHORITY_FILE)
        if (Files.exists(authorityPath, LinkOption.NOFOLLOW_LINKS)) {
            val authority = readAuthority()
            val layoutLedger = authorityDirectory.resolve(STORAGE_LAYOUT_LEDGER)
            if (Files.exists(layoutLedger, LinkOption.NOFOLLOW_LINKS)) {
                requireNoFollowFile(authorityDirectory, layoutLedger)
                require(Files.readAllBytes(layoutLedger).toString(Charsets.UTF_8) == authority.activeDirectory) {
                    "storage layout ledger does not match the published authority"
                }
                Files.delete(layoutLedger)
            }
            recoverInterruptedGeneration()
            return
        }
        val targetName = generationName(1)
        val target = generations.resolve(targetName)
        val layoutLedger = authorityDirectory.resolve(STORAGE_LAYOUT_LEDGER)
        if (Files.notExists(layoutLedger, LinkOption.NOFOLLOW_LINKS)) {
            require(Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
                "storage initial generation exists without a layout recovery ledger"
            }
            atomicWrite(layoutLedger, targetName.encodeToByteArray())
        } else {
            requireNoFollowFile(authorityDirectory, layoutLedger)
            require(Files.readAllBytes(layoutLedger).toString(Charsets.UTF_8) == targetName) { "storage layout ledger is invalid" }
        }
        createNoFollowDirectories(generations, Paths.get(targetName))
        Files.list(legacyData).use { entries ->
            entries.sorted().forEach { source ->
                require(!Files.isSymbolicLink(source)) { "legacy plugin storage contains a symbolic link" }
                val destination = target.resolve(source.fileName.toString())
                require(Files.notExists(destination, LinkOption.NOFOLLOW_LINKS)) {
                    "legacy plugin storage conflicts with a recovered generation entry"
                }
                Files.move(source, destination, StandardCopyOption.ATOMIC_MOVE)
            }
        }
        writeAuthority(
            StoredStorageAuthority(
                schemaVersion = 0,
                generation = 1,
                activeDirectory = targetName,
                packageIdentity = packageIdentity,
            ),
        )
        Files.delete(layoutLedger)
    }

    private fun validateAuthority(value: StoredStorageAuthority) {
        require(value.schemaVersion >= 0 && value.generation >= 1)
        require(value.activeDirectory == generationName(value.generation))
        require(value.packageIdentity.isNotBlank())
        value.outputs.forEach { it.prepared() }
        requireGenerationDirectory(generations.resolve(value.activeDirectory))
    }

    private fun requireGenerationDirectory(path: Path) {
        require(path.normalize().parent == generations && Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isSymbolicLink(path)) { "storage authority generation is missing or invalid" }
    }

    internal fun deleteGeneration(path: Path) {
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return
        require(path.normalize().parent == generations && STORAGE_GENERATION.matches(path.fileName.toString())) {
            "storage generation deletion target is invalid"
        }
        requireGenerationDirectory(path)
        Files.walk(path).use { entries ->
            entries.sorted(Comparator.reverseOrder()).forEach { entry ->
                require(!Files.isSymbolicLink(entry)) { "storage generation contains a symbolic link" }
                Files.deleteIfExists(entry)
            }
        }
    }
}

internal class StorageDataMigrationRecoveryAuthority(
    storageRoot: Path,
    coordinate: PluginCoordinate,
    moduleId: String,
    packageIdentity: String,
) : PluginMigrationRecoveryAuthority {
    internal val layout = PluginStorageAuthorityLayout(storageRoot, coordinate, moduleId, packageIdentity)
    internal val directory = layout.authorityDirectory
    internal val objects = HostObjectStore(directory.resolve("migration-objects"))

    override fun committed(idempotencyKey: String): MigrationCommitFact? =
        PluginStoreTransactionLock.withLock(directory) {
            val authority = layout.readAuthority()
            if (authority.lastMigrationKey != idempotencyKey) return@withLock null
            MigrationCommitFact(
                idempotencyKey,
                authority.packageIdentity,
                authority.generation,
                authority.outputs.map(StoredStorageMigrationOutput::prepared),
            )
        }

    override fun recoverOutputs(referenced: Set<HostObjectRef>): HostObjectRecovery =
        PluginStoreTransactionLock.withLock(directory) {
            layout.recoverInterruptedGeneration()
            val committed = layout.readAuthority().outputs.mapTo(linkedSetOf()) { it.prepared().ref }
            objects.recover(
                mapOf(
                    STORAGE_MIGRATION_INPUT_OWNER to emptySet(),
                    STORAGE_MIGRATION_OUTPUT_OWNER to (committed + referenced),
                ),
            )
        }
}

internal class StorageDataMigrationAuthority(
    storageRoot: Path,
    coordinate: PluginCoordinate,
    moduleId: String,
    packageIdentity: String,
    private val descriptor: PluginMigrationDescriptor,
    expectedScopeId: String = moduleId,
) : PluginMigrationAuthority, StagedPluginMigrationAuthority {
    private val recovery = StorageDataMigrationRecoveryAuthority(storageRoot, coordinate, moduleId, packageIdentity)
    private val layout = recovery.layout
    private val directory = recovery.directory
    private val objects = recovery.objects

    init {
        require(descriptor.scopeKind == PluginMigrationScopeKind.STORAGE && descriptor.scopeId == expectedScopeId) {
            "storage migration descriptor does not match its persisted domain scope"
        }
    }

    override fun committed(idempotencyKey: String): MigrationCommitFact? = recovery.committed(idempotencyKey)

    override fun freeze(descriptor: PluginMigrationDescriptor): FrozenMigrationAuthority =
        PluginStoreTransactionLock.withLock(directory) {
            require(descriptor == this.descriptor)
            layout.recoverInterruptedGeneration()
            val authority = layout.readAuthority()
            val expectedAuthority = layout.authorityBytes()
            require(authority.schemaVersion == descriptor.fromVersion) {
                "storage migration source schema does not match the active authority"
            }
            val active = layout.activeRoot()
            val beforeFingerprint = storageTreeFingerprint(active)
            val snapshots = ArrayList<StorageInputSnapshot>()
            try {
                Files.walk(active).use { entries ->
                    entries.filter { it != active }.sorted().forEach { path ->
                        require(!Files.isSymbolicLink(path)) { "plugin storage migration input contains a symbolic link" }
                        if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) return@forEach
                        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                            "plugin storage migration input is not a regular file"
                        }
                        val id = active.relativize(path).joinToString("/") { it.toString() }
                        val prepared = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                            objects.ingest(STORAGE_MIGRATION_INPUT_OWNER, input, MAX_STORAGE_MIGRATION_FILE_BYTES)
                        }
                        var lease: HostObjectLease? = null
                        try {
                            val retained = objects.lease(prepared.ref)
                            lease = retained
                            snapshots += StorageInputSnapshot(id, prepared, retained)
                        } catch (error: Throwable) {
                            runCatching { lease?.close() }.onFailure(error::addSuppressed)
                            runCatching { prepared.close() }.onFailure(error::addSuppressed)
                            throw error
                        }
                    }
                }
                val fingerprint = snapshots.associate { snapshot ->
                    snapshot.id to (snapshot.prepared.ref.length to snapshot.prepared.ref.sha256)
                }
                require(layout.authorityBytes().contentEquals(expectedAuthority) && beforeFingerprint == fingerprint &&
                    storageTreeFingerprint(active) == fingerprint) {
                    "storage changed while freezing migration inputs"
                }
                FrozenStorageDataMigrationAuthority(
                    authority.packageIdentity,
                    authority.generation,
                    snapshots.map {
                        PluginMigrationInput(
                            it.id,
                            authority.generation,
                            "application/octet-stream",
                            LeasedHostObjectPayload(it.lease),
                        )
                    },
                    snapshots.map { MigrationInputRevision(it.id, authority.generation) },
                    expectedAuthority,
                    snapshots,
                )
            } catch (error: Throwable) {
                snapshots.asReversed().forEach { snapshot ->
                    runCatching { snapshot.lease.close() }.onFailure(error::addSuppressed)
                    runCatching { snapshot.prepared.close() }.onFailure(error::addSuppressed)
                }
                throw error
            }
        }

    override fun prepareOutput(
        id: String,
        mediaType: String,
        payload: ReadablePayload,
        maximumLength: Long,
    ): Pair<MigrationPreparedObject, PreparedHostObject> {
        normalizedStorageRelative(id)
        return objects.prepareMigrationOutput(
            STORAGE_MIGRATION_OUTPUT_OWNER,
            id,
            mediaType,
            payload,
            null,
            minOf(maximumLength, MAX_STORAGE_MIGRATION_FILE_BYTES),
        )
    }

    override fun recoverOutputs(referenced: Set<HostObjectRef>): HostObjectRecovery =
        recovery.recoverOutputs(referenced)

    override fun commit(
        descriptor: PluginMigrationDescriptor,
        expected: FrozenMigrationAuthority,
        outputs: List<MigrationPreparedObject>,
    ): MigrationAuthorityCommitResult = runBlocking {
        prepareAuthorityCommit(descriptor, expected, outputs).use { prepared ->
            commitPrepared(descriptor, expected, outputs, prepared)
        }
    }

    override suspend fun prepareAuthorityCommit(
        descriptor: PluginMigrationDescriptor,
        expected: FrozenMigrationAuthority,
        outputs: List<MigrationPreparedObject>,
    ): PreparedMigrationAuthorityCommit {
        require(descriptor == this.descriptor)
        require(expected is FrozenStorageDataMigrationAuthority) { "storage freeze owner is missing" }
        require(outputs.map(MigrationPreparedObject::id).distinct().size == outputs.size) {
            "storage migration output paths conflict"
        }
        outputs.forEach { normalizedStorageRelative(it.id) }
        val staging = layout.generations.resolve(".migration-${java.util.UUID.randomUUID()}")
            .toAbsolutePath().normalize()
        check(activeStorageMigrationStaging.add(staging)) { "storage migration staging identity collided" }
        try {
            createNoFollowDirectories(layout.generations, Paths.get(staging.fileName.toString()))
            outputs.forEach { output ->
                currentCoroutineContext().ensureActive()
                val relative = normalizedStorageRelative(output.id)
                val destination = staging.resolve(relative)
                destination.parent?.let { parent ->
                    createNoFollowDirectories(staging, staging.relativize(parent))
                }
                objects.open(output.ref).use { input ->
                    Files.newOutputStream(destination, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).use { out ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val count = input.read(buffer, 0, buffer.size)
                            if (count < 0) break
                            out.write(buffer, 0, count)
                        }
                    }
                }
                require(
                    Files.size(destination) == output.ref.length &&
                        storageSha256Cancellable(destination) == output.ref.sha256,
                ) {
                    "storage migration materialized output differs from its prepared object"
                }
                FileChannel.open(destination, StandardOpenOption.WRITE).use { it.force(true) }
            }
            Files.walk(staging).use { entries ->
                entries.filter { Files.isDirectory(it, LinkOption.NOFOLLOW_LINKS) }
                    .sorted(java.util.Comparator.reverseOrder()).forEach { directory ->
                        FileChannel.open(directory, StandardOpenOption.READ).use { it.force(true) }
                    }
            }
            return PreparedStorageMigrationCommit(staging, outputs)
        } catch (error: Throwable) {
            deletePreparedStorageDirectory(staging)
            activeStorageMigrationStaging.remove(staging)
            throw error
        }
    }

    override fun commitPrepared(
        descriptor: PluginMigrationDescriptor,
        expected: FrozenMigrationAuthority,
        outputs: List<MigrationPreparedObject>,
        prepared: PreparedMigrationAuthorityCommit,
    ): MigrationAuthorityCommitResult = PluginStoreTransactionLock.withLock(directory) {
        require(descriptor == this.descriptor)
        val frozen = expected as? FrozenStorageDataMigrationAuthority
            ?: return@withLock MigrationAuthorityCommitResult.Stale("storage freeze owner is missing")
        val staged = prepared as? PreparedStorageMigrationCommit
            ?: error("storage migration prepared authority has the wrong owner")
        require(staged.outputs == outputs) { "storage migration prepared outputs changed" }
        val current = layout.readAuthority()
        if (!layout.authorityBytes().contentEquals(frozen.expectedAuthority)) {
            return@withLock MigrationAuthorityCommitResult.Stale("storage authority changed")
        }
        val nextGeneration = current.generation + 1
        val targetName = generationName(nextGeneration)
        val target = layout.generations.resolve(targetName)
        val implementationIdentity = listOf(descriptor.implementation.module.plugin.feature.toString(),
            descriptor.implementation.module.plugin.archiveSha256, descriptor.implementation.module.artifact.toString(),
            descriptor.implementation.module.contentSha256).joinToString("|")
        val fact = MigrationCommitFact(
            descriptor.idempotencyKey,
            implementationIdentity,
            nextGeneration,
            outputs,
        )
        val next = StoredStorageAuthority(
            descriptor.toVersion,
            nextGeneration,
            targetName,
            implementationIdentity,
            descriptor.idempotencyKey,
            outputs.map {
                StoredStorageMigrationOutput(it.id, it.mediaType, it.ref.key, it.ref.length, it.ref.sha256)
            },
        )
        try {
            require(Files.notExists(target, LinkOption.NOFOLLOW_LINKS)) {
                "storage migration target exists without recovery completing"
            }
            atomicWrite(directory.resolve(STORAGE_PREPARE_LEDGER), targetName.encodeToByteArray())
            Files.move(staged.path, target, StandardCopyOption.ATOMIC_MOVE)
            FileChannel.open(layout.generations, StandardOpenOption.READ).use { it.force(true) }
            layout.writeAuthority(next)
            Files.deleteIfExists(directory.resolve(STORAGE_PREPARE_LEDGER))
            MigrationAuthorityCommitResult.Committed(fact)
        } catch (error: Throwable) {
            val published = runCatching { layout.readAuthority().lastMigrationKey }.getOrNull() == descriptor.idempotencyKey
            if (published) MigrationAuthorityCommitResult.Committed(fact) else throw error
        }
    }

}

private class PreparedStorageMigrationCommit(
    val path: Path,
    val outputs: List<MigrationPreparedObject>,
) : PreparedMigrationAuthorityCommit {
    override fun close() {
        try {
            deletePreparedStorageDirectory(path)
        } finally {
            activeStorageMigrationStaging.remove(path)
        }
    }
}

private const val STORAGE_MIGRATION_INPUT_OWNER = "storage-migration-inputs"
private const val STORAGE_MIGRATION_OUTPUT_OWNER = "storage-migration-outputs"
private const val MAX_STORAGE_MIGRATION_FILE_BYTES = 512L * 1024L * 1024L

private data class StorageInputSnapshot(
    val id: String,
    val prepared: PreparedHostObject,
    val lease: HostObjectLease,
)

private class FrozenStorageDataMigrationAuthority(
    override val selectionIdentity: String,
    override val generation: Long,
    override val inputs: List<PluginMigrationInput>,
    override val revisions: List<MigrationInputRevision>,
    val expectedAuthority: ByteArray,
    private val snapshots: List<StorageInputSnapshot>,
) : FrozenMigrationAuthority {
    override fun close() {
        val failures = ArrayList<Throwable>()
        snapshots.asReversed().forEach { snapshot ->
            runCatching { snapshot.lease.close() }.onFailure(failures::add)
            runCatching { snapshot.prepared.close() }.onFailure(failures::add)
        }
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("storage migration inputs failed to close", failures)
    }
}

@Serializable
internal data class StoredStorageAuthority(
    val schemaVersion: Long,
    val generation: Long,
    val activeDirectory: String,
    val packageIdentity: String,
    val lastMigrationKey: String? = null,
    val outputs: List<StoredStorageMigrationOutput> = emptyList(),
)

@Serializable
internal data class StoredStorageMigrationOutput(
    val id: String,
    val mediaType: String,
    val key: String,
    val length: Long,
    val digest: String,
) {
    fun prepared() = MigrationPreparedObject(id, mediaType, HostObjectRef(key, length, digest), null)
}

private fun normalizedStorageRelative(value: String): Path {
    val path = Paths.get(value)
    require(value.isNotBlank() && !path.isAbsolute && path.normalize() == path && path.none { it.toString() == ".." }) {
        "storage migration output id must be a normalized relative path"
    }
    return path
}

private fun storageTreeFingerprint(root: Path): Map<String, Pair<Long, String>> = Files.walk(root).use { entries ->
    entries.filter { it != root }.sorted().filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.iterator().asSequence().toList().associate { path ->
        require(!Files.isSymbolicLink(path)) { "plugin storage tree contains a symbolic link" }
        root.relativize(path).joinToString("/") { it.toString() } to (Files.size(path) to storageSha256(path))
    }
}

private fun storageSha256(path: Path): String = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
    val digest = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer)
        if (count < 0) break
        digest.update(buffer, 0, count)
    }
    digest.digest().joinToString("") { "%02x".format(it) }
}

private suspend fun storageSha256Cancellable(path: Path): String =
    Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

private fun deletePreparedStorageDirectory(path: Path) {
    if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return
    require(path.fileName.toString().startsWith(".migration-") && !Files.isSymbolicLink(path)) {
        "storage migration cleanup target is invalid"
    }
    Files.walk(path).use { entries ->
        entries.sorted(Comparator.reverseOrder()).forEach { entry ->
            require(!Files.isSymbolicLink(entry)) { "storage migration staging contains a symbolic link" }
            Files.deleteIfExists(entry)
        }
    }
}

private fun generationName(generation: Long) = "generation-$generation"
private const val STORAGE_AUTHORITY_FILE = "storage-authority.json"
private const val STORAGE_LAYOUT_LEDGER = "storage-layout-preparing"
private const val STORAGE_PREPARE_LEDGER = "storage-migration-preparing"
private val STORAGE_GENERATION = Regex("generation-[1-9][0-9]*")
private val activeStorageMigrationStaging = ConcurrentHashMap.newKeySet<Path>()
