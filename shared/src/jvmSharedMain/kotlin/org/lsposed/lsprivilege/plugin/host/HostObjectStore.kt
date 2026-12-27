package org.lsposed.lsprivilege.plugin.host

import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermission
import java.security.MessageDigest
import androidx.room3.withWriteTransaction
import kotlinx.coroutines.runBlocking
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal data class HostObjectRef(
    val key: String,
    val length: Long,
    val sha256: String,
) {
    init {
        require(CANONICAL_UUID.matches(key)) { "Host object key must be a canonical UUID" }
        require(length >= 0) { "Host object length must not be negative" }
        require(SHA256.matches(sha256)) { "Host object digest must be lowercase SHA-256" }
    }
}

/** Immutable files and the single Room content protocol; business owners decide visibility. */
internal class HostObjectStore(root: Path, sharedDatabase: DataDatabaseHandle? = null) {
    private val base = root.toAbsolutePath().normalize().also(::createStoreDirectory)
    private val objects = base.resolve("objects")
    private val staging = base.resolve("staging")
    private val processState = processStates.computeIfAbsent(base, ::acquireProcessState)
    private val leases = processState.leases
    private val activeTransactions = processState.activeTransactions
    private val handle = run {
        rejectLegacyData(base.resolve("ledgers"))
        rejectLegacyData(base.resolve("deletions"))
        listOf(objects, staging).forEach(::createStoreDirectory)
        sharedDatabase?.also { it.retain() } ?: DataDatabaseHandle.acquire(base.resolve("content.db"))
    }
    internal val database = handle.database

    init {
        try {
            val existingContent = listOf(objects to ".object", staging to ".part").flatMap { (directory, suffix) ->
                Files.list(directory).use { paths ->
                    paths.iterator().asSequence().filter { it.fileName.toString().endsWith(suffix) }
                        .map { it to it.fileName.toString().removeSuffix(suffix) }
                        .filter { (_, key) -> CANONICAL_UUID.matches(key) }.toList()
                }
            }
            runBlocking<Unit> {
                database.withWriteTransaction<Unit> {
                    val dao = database.resources()
                    val knownKeys = dao.objects().mapTo(HashSet()) { it.key }
                    require(existingContent.none { (path, key) -> key !in knownKeys && Files.exists(path, LinkOption.NOFOLLOW_LINKS) }) {
                        "legacy content without Room identity is present at $base; original files require explicit handling"
                    }
                    dao.releasePreviousProcess(DataDatabaseLifetime.process)
                }
            }
        } catch (error: Throwable) {
            runCatching(handle::release).onFailure(error::addSuppressed)
            throw error
        }
        val retained = handle
        DataDatabaseLifetime.attach(this) { retained.release() }
    }

    fun begin(owner: String, maximumLength: Long, expectedSha256: String? = null): HostObjectWriter {
        require(owner.isNotBlank()) { "Host content owner must not be blank" }
        require(maximumLength >= 0)
        expectedSha256?.let { require(SHA256.matches(it)) }
        val key = UUID.randomUUID().toString()
        try {
            runBlocking {
                database.withWriteTransaction {
                    database.resources().insertObject(ResourceObjectRow(key, -1, "", owner, "PREPARING"))
                    check(activeTransactions.add(key))
                }
            }
            // Commit the identity before creating a file, so a crash cannot leave untracked staging bytes.
            return HostObjectWriter(this, key, owner, key, staging.resolve("$key.part"), maximumLength, expectedSha256)
        } catch (error: Throwable) {
            runCatching { abort(key, key) }.onFailure(error::addSuppressed)
            throw error
        }
    }

    fun ingest(owner: String, source: InputStream, maximumLength: Long, expectedSha256: String? = null): PreparedHostObject =
        begin(owner, maximumLength, expectedSha256).use { writer -> writer.writeFrom(source); writer.finish() }

    fun open(ref: HostObjectRef): HostObjectInput = PluginStoreTransactionLock.withLock(base) {
        synchronized(leases) { openRetained(ref) }
    }

    internal fun isPreparationActive(ref: HostObjectRef): Boolean = isPreparationActive(ref.key)
    internal fun isPreparationActive(key: String): Boolean = key in activeTransactions

    internal fun removeRoomContent(ref: HostObjectRef): Boolean = PluginStoreTransactionLock.withLock(base) {
        synchronized(leases) {
            if (leases.counts.getOrDefault(ref.key, 0) > 0 || isPreparationActive(ref)) return@withLock false
            val path = objectPath(ref.key)
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                requireObject(path, ref)
                deleteAndForce(path, objects)
            }
            deleteAndForce(staging.resolve("${ref.key}.part"), staging)
            true
        }
    }

    internal fun removeRoomPreparation(key: String): Boolean = PluginStoreTransactionLock.withLock(base) {
        require(CANONICAL_UUID.matches(key))
        synchronized(leases) {
            if (leases.counts.getOrDefault(key, 0) > 0 || isPreparationActive(key)) return@withLock false
            deleteAndForce(staging.resolve("$key.part"), staging)
            deleteAndForce(objectPath(key), objects)
            true
        }
    }

    fun lease(ref: HostObjectRef): HostObjectLease = PluginStoreTransactionLock.withLock(base) {
        synchronized(leases) {
            requireObject(objectPath(ref.key), ref)
            leases.counts[ref.key] = leases.counts.getOrDefault(ref.key, 0) + 1
            HostObjectLease(ref, { retained ->
                PluginStoreTransactionLock.withLock(base) { synchronized(leases) { openRetained(retained) } }
            }) { release(ref.key) }
        }
    }

    /** External business authorities reconcile before GC; PREPARING is durable protection until that decision. */
    fun recover(referencedObjectsByOwner: Map<String, Set<HostObjectRef>>): HostObjectRecovery = runBlocking {
        val completed = ArrayList<String>()
        val reclaimed = ArrayList<String>()
        try {
            database.withWriteTransaction {
                val dao = database.resources()
                val missingOwners = dao.objects().filter {
                    it.state == "PREPARING" && !isPreparationActive(it.key) && it.owner !in referencedObjectsByOwner
                }.map { it.owner }.distinct()
                require(missingOwners.isEmpty()) { "content recovery is missing business owners: $missingOwners" }
                referencedObjectsByOwner.forEach { (owner, refs) ->
                    require(owner.isNotBlank())
                    require(refs.groupBy { it.key }.values.none { it.size > 1 }) { "conflicting content references" }
                    refs.forEach { ref ->
                        requireDataContent(database, ref)
                        require(dao.objectRow(ref.key)?.owner == owner) { "content reference owner differs" }
                        verifyObject(objectPath(ref.key), ref)
                    }
                    dao.removeOwnerReferences(owner)
                    refs.forEach { dao.ownerReference(ContentOwnerReference(owner, it.key)) }
                    dao.objects().filter { it.owner == owner && !isPreparationActive(it.key) }.forEach { row ->
                        if (row.preparedRef() in refs) {
                            dao.objectState(row.key, "READY")
                            completed += row.key
                        } else if (row.state == "PREPARING") {
                            dao.objectState(row.key, "ABORTED")
                            reclaimed += row.key
                        }
                    }
                }
            }
            collectDataContents(database, this@HostObjectStore)
            HostObjectRecovery(completed, reclaimed, emptyList())
        } catch (error: Throwable) {
            HostObjectRecovery(emptyList(), emptyList(), listOf(error.message ?: error::class.java.name))
        }
    }

    internal fun finish(transactionId: String, owner: String, key: String, stagingPath: Path, length: Long, sha256: String): PreparedHostObject {
        val ref = HostObjectRef(key, length, sha256)
        PluginStoreTransactionLock.withLock(base) {
            require(transactionId == key && key in activeTransactions)
            requireStaging(stagingPath)
            require(Files.size(stagingPath) == length)
            val destination = objectPath(key)
            require(Files.notExists(destination, LinkOption.NOFOLLOW_LINKS)) { "Host object key collision" }
            Files.move(stagingPath, destination, StandardCopyOption.ATOMIC_MOVE)
            sealObject(destination)
            forceFile(destination)
            forceDirectory(objects)
            forceDirectory(staging)
        }
        // Never hold the file lock while waiting for Room: reservation takes locks in the opposite order.
        runBlocking {
            database.withWriteTransaction {
                check(database.resources().completeObject(key, length, sha256, null, null) == 1) { "content preparation changed" }
            }
        }
        return PreparedHostObject(this, transactionId, owner, ref)
    }

    internal fun commit(prepared: PreparedHostObject) {
        requireObject(objectPath(prepared.ref.key), prepared.ref)
        check(activeTransactions.remove(prepared.transactionId)) { "content preparation was not active" }
    }

    internal fun deferToRecovery(transactionId: String) { activeTransactions.remove(transactionId) }

    internal fun abort(transactionId: String, key: String) {
        var registered = true
        try {
            runBlocking {
                database.withWriteTransaction {
                    val dao = database.resources()
                    registered = dao.objectRow(key) != null
                    if (dao.referenceCount(key) == 0L) dao.objectState(key, "ABORTED")
                }
            }
        } finally { activeTransactions.remove(transactionId) }
        if (!registered) removeRoomPreparation(key)
        runBlocking { collectDataContents(database, this@HostObjectStore) }
    }

    private fun release(key: String) {
        PluginStoreTransactionLock.withLock(base) {
            synchronized(leases) {
                val remaining = requireNotNull(leases.counts[key]) - 1
                if (remaining == 0) leases.counts.remove(key) else leases.counts[key] = remaining
            }
        }
    }

    private fun openRetained(ref: HostObjectRef): HostObjectInput {
        val path = objectPath(ref.key)
        requireObject(path, ref)
        val input = Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)
        leases.counts[ref.key] = leases.counts.getOrDefault(ref.key, 0) + 1
        return HostObjectInput(ref, input) { release(ref.key) }
    }

    private fun objectPath(key: String): Path {
        require(CANONICAL_UUID.matches(key)) { "invalid Host object key" }
        return objects.resolve("$key.object")
    }

    private fun requireStaging(path: Path) {
        require(path.toAbsolutePath().normalize().parent == staging) { "Host object staging escapes its root" }
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
            "Host object staging is not a regular file"
        }
    }

    private fun requireObject(path: Path, ref: HostObjectRef) {
        require(path == objectPath(ref.key) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isSymbolicLink(path)) { "Host object is missing or is not a regular file" }
        require(Files.size(path) == ref.length) { "Host object length differs from metadata" }
    }

    private fun verifyObject(path: Path, ref: HostObjectRef) {
        requireObject(path, ref)
        val actual = Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { input ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
        require(actual == ref.sha256) { "Host object digest differs from metadata" }
    }

    private fun sealObject(path: Path) {
        try {
            Files.setPosixFilePermissions(
                path,
                setOf(PosixFilePermission.OWNER_READ, PosixFilePermission.GROUP_READ, PosixFilePermission.OTHERS_READ),
            )
        } catch (_: UnsupportedOperationException) {
            check(path.toFile().setWritable(false, false)) { "cannot seal Host object" }
        }
    }

    companion object {
        private val processStates = ConcurrentHashMap<Path, ProcessState>()

        internal fun resetForProcessRestartForTest(root: Path) {
            processStates.remove(root.toAbsolutePath().normalize())?.close()
        }

        private fun acquireProcessState(base: Path): ProcessState {
            val channel = FileChannel.open(
                base.resolve(AUTHORITY_LOCK_FILE),
                StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,
            )
            try {
                val lock = channel.tryLock()
                    ?: error("Host object store already has an authority process")
                return ProcessState(channel, lock, LeaseState(), ConcurrentHashMap.newKeySet())
            } catch (error: Throwable) {
                channel.close()
                throw IllegalStateException("cannot acquire Host object store authority", error)
            }
        }
    }
}

internal class HostObjectWriter internal constructor(
    private val store: HostObjectStore,
    private val transactionId: String,
    private val owner: String,
    private val key: String,
    private val stagingPath: Path,
    private val maximumLength: Long,
    private val expectedSha256: String?,
) : OutputStream() {
    private val channel = FileChannel.open(stagingPath, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)
    private val digest = MessageDigest.getInstance("SHA-256")
    private var length = 0L
    private var finished = false
    private var closed = false

    override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)

    override fun write(buffer: ByteArray, offset: Int, count: Int) {
        check(!closed && !finished) { "Host object writer is closed" }
        require(offset >= 0 && count >= 0 && offset <= buffer.size - count) { "invalid Host object write range" }
        require(count.toLong() <= maximumLength - length) { "Host object exceeds its byte limit" }
        val bytes = ByteBuffer.wrap(buffer, offset, count)
        while (bytes.hasRemaining()) channel.write(bytes)
        digest.update(buffer, offset, count)
        length += count
    }

    fun writeFrom(source: InputStream): Long {
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = source.read(buffer)
            if (count < 0) return length
            write(buffer, 0, count)
        }
    }

    fun finish(): PreparedHostObject {
        check(!closed && !finished) { "Host object writer is closed" }
        try {
            channel.force(true)
            channel.close()
            val sha256 = digest.digest().joinToString("") { "%02x".format(it) }
            require(expectedSha256 == null || expectedSha256 == sha256) { "Host object digest mismatch" }
            return store.finish(transactionId, owner, key, stagingPath, length, sha256).also { finished = true }
        } catch (error: Throwable) {
            closed = true
            try {
                channel.close()
                store.abort(transactionId, key)
            } catch (cleanupError: Throwable) {
                error.addSuppressed(cleanupError)
            }
            throw error
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        if (!finished) {
            try {
                channel.close()
            } catch (_: Throwable) {
                // Abort below remains authoritative; close failure cannot skip content cleanup.
            }
            store.abort(transactionId, key)
        }
    }
}

internal class PreparedHostObject internal constructor(
    private val store: HostObjectStore,
    internal val transactionId: String,
    internal val owner: String,
    val ref: HostObjectRef,
) : AutoCloseable {
    private var terminal = false

    @Synchronized
    fun commit() {
        check(!terminal) { "prepared Host object is already terminal" }
        store.commit(this)
        terminal = true
    }

    /** A business commit may already be visible; its journal must decide whether these bytes survive. */
    @Synchronized
    fun deferToRecovery() {
        if (terminal) return
        store.deferToRecovery(transactionId)
        terminal = true
    }

    @Synchronized
    override fun close() {
        if (terminal) return
        store.abort(transactionId, ref.key)
        terminal = true
    }
}

internal class HostObjectInput internal constructor(
    val ref: HostObjectRef,
    private val input: InputStream,
    private val release: () -> Unit,
) : InputStream() {
    private var closed = false

    override fun read(): Int {
        check(!closed) { "Host object input is closed" }
        return input.read()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        check(!closed) { "Host object input is closed" }
        return input.read(buffer, offset, length)
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        try {
            input.close()
        } finally {
            release()
        }
    }
}

internal class HostObjectLease internal constructor(
    val ref: HostObjectRef,
    private val opener: (HostObjectRef) -> HostObjectInput,
    private val release: () -> Unit,
) : AutoCloseable {
    private var closed = false

    @Synchronized
    fun open(): HostObjectInput {
        check(!closed) { "Host object lease is closed" }
        return opener(ref)
    }

    override fun close() {
        val doRelease = synchronized(this) {
            if (closed) false else {
                closed = true
                true
            }
        }
        if (doRelease) release()
    }
}

internal data class HostObjectRecovery(
    private val completed: List<String>,
    private val reclaimed: List<String>,
    private val recoveryFailures: List<String>,
) {
    val completedTransactions: List<String> = java.util.List.copyOf(completed)
    val reclaimedTransactions: List<String> = java.util.List.copyOf(reclaimed)
    val failures: List<String> = java.util.List.copyOf(recoveryFailures)
}

private class LeaseState {
    val counts = HashMap<String, Int>()
}

private class ProcessState(
    private val authorityChannel: FileChannel,
    private val authorityLock: FileLock,
    val leases: LeaseState,
    val activeTransactions: MutableSet<String>,
) : AutoCloseable {
    override fun close() {
        authorityLock.release()
        authorityChannel.close()
    }
}

private fun createStoreDirectory(path: Path) {
    Files.createDirectories(path)
    require(Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
        "Host object store path is not a real directory"
    }
}

private fun forceDirectory(path: Path) {
    FileChannel.open(path, StandardOpenOption.READ).use { it.force(true) }
}

private fun forceFile(path: Path) {
    FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS).use { it.force(true) }
}

private fun deleteAndForce(path: Path, parent: Path): Boolean {
    val deleted = Files.deleteIfExists(path)
    if (deleted) forceDirectory(parent)
    return deleted
}

private val CANONICAL_UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
private val SHA256 = Regex("[0-9a-f]{64}")
private const val AUTHORITY_LOCK_FILE = "host-object-authority.lock"
