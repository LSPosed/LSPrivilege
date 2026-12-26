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
import java.util.Base64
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

/**
 * Shared physical object primitive; business metadata remains the authority for visibility and retention.
 * Direct access is owned by one authority process; workers must use Host-owned ports or materialized handles.
 */
internal class HostObjectStore(root: Path) {
    private val base = root.toAbsolutePath().normalize().also(::createStoreDirectory)
    private val objects = base.resolve("objects")
    private val staging = base.resolve("staging")
    private val ledgers = base.resolve("ledgers")
    private val deletions = base.resolve("deletions")
    private val processState = processStates.computeIfAbsent(base, ::acquireProcessState)
    private val leases = processState.leases
    private val activeTransactions = processState.activeTransactions

    init {
        listOf(base, objects, staging, ledgers, deletions).forEach(::createStoreDirectory)
    }

    fun begin(owner: String, maximumLength: Long, expectedSha256: String? = null): HostObjectWriter {
        require(owner.isNotBlank() && '\n' !in owner && '\r' !in owner) { "Host object owner must be one line" }
        require(maximumLength >= 0) { "Host object maximum length must not be negative" }
        expectedSha256?.let { require(SHA256.matches(it)) { "expected digest must be lowercase SHA-256" } }
        val transactionId = UUID.randomUUID().toString()
        val key = UUID.randomUUID().toString()
        val part = staging.resolve("$transactionId.part")
        PluginStoreTransactionLock.withLock(base) {
            check(activeTransactions.add(transactionId)) { "Host object transaction identity collided" }
            try {
                writeLedger(HostObjectLedger.preparing(transactionId, owner, key))
            } catch (error: Throwable) {
                activeTransactions.remove(transactionId)
                throw error
            }
        }
        return try {
            HostObjectWriter(this, transactionId, owner, key, part, maximumLength, expectedSha256)
        } catch (error: Throwable) {
            abort(transactionId, key, part)
            throw error
        }
    }

    fun ingest(
        owner: String,
        source: InputStream,
        maximumLength: Long,
        expectedSha256: String? = null,
    ): PreparedHostObject = begin(owner, maximumLength, expectedSha256).use { writer ->
        writer.writeFrom(source)
        writer.finish()
    }

    /** The caller has durably reserved this identity and owns preparation/recovery state. */
    internal fun beginContent(key: String, owner: String, maximumLength: Long): HostObjectWriter {
        require(CANONICAL_UUID.matches(key) && maximumLength >= 0)
        PluginStoreTransactionLock.withLock(base) {
            require(Files.notExists(objectPath(key), LinkOption.NOFOLLOW_LINKS)) { "content identity already exists" }
            check(activeTransactions.add(key)) { "content preparation is already active" }
        }
        return try {
            HostObjectWriter(this, key, owner, key, staging.resolve("$key.part"), maximumLength, null, true)
        } catch (error: Throwable) {
            activeTransactions.remove(key)
            throw error
        }
    }

    fun open(ref: HostObjectRef): HostObjectInput = PluginStoreTransactionLock.withLock(base) {
        synchronized(leases) {
            check(ref.key !in leases.pendingDeletion) { "Host object deletion is pending" }
            openRetained(ref)
        }
    }

    internal fun isPreparationActive(ref: HostObjectRef): Boolean = PluginStoreTransactionLock.withLock(base) {
        isPreparationActive(ref.key)
    }

    internal fun isPreparationActive(key: String): Boolean = PluginStoreTransactionLock.withLock(base) {
        if (key in activeTransactions) return@withLock true
        Files.list(ledgers).use { paths ->
            paths.filter { it.fileName.toString().endsWith(".ledger") }.anyMatch { path ->
                val ledger = readLedger(path)
                ledger.key == key && ledger.transactionId in activeTransactions
            }
        }
    }

    /** Room owns the deletion decision for this path; UUID object identities are never reused. */
    internal fun removeRoomContent(ref: HostObjectRef): Boolean = PluginStoreTransactionLock.withLock(base) {
        synchronized(leases) {
            if (leases.counts.getOrDefault(ref.key, 0) > 0 || isPreparationActive(ref)) return@withLock false
            val path = objectPath(ref.key)
            if (Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                requireObject(path, ref)
                deleteAndForce(path, objects)
            }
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

    /** Keeps an immutable object alive while a frozen business snapshot may open readers later. */
    fun lease(ref: HostObjectRef): HostObjectLease = PluginStoreTransactionLock.withLock(base) {
        synchronized(leases) {
            check(ref.key !in leases.pendingDeletion) { "Host object deletion is pending" }
            requireObject(objectPath(ref.key), ref)
            leases.counts[ref.key] = leases.counts.getOrDefault(ref.key, 0) + 1
            HostObjectLease(ref, { retained ->
                PluginStoreTransactionLock.withLock(base) {
                    synchronized(leases) { openRetained(retained) }
                }
            }) { release(ref.key) }
        }
    }

    /**
     * Persists deletion intent before business metadata stops referencing the object. Recovery uses
     * that metadata as the commit decision: a still-referenced object aborts the intent, while an
     * unreferenced object completes deletion.
     */
    fun prepareDeletion(ref: HostObjectRef): PreparedHostObjectDeletion =
        PluginStoreTransactionLock.withLock(base) {
            val path = objectPath(ref.key)
            requireObject(path, ref)
            writeDeletion(ref)
            PreparedHostObjectDeletion(this, ref)
        }

    /** Returns false when deletion is absent or deferred by an active lease. */
    fun delete(ref: HostObjectRef): Boolean {
        val prepared = PluginStoreTransactionLock.withLock(base) {
            val path = objectPath(ref.key)
            if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return@withLock null
            requireObject(path, ref)
            writeDeletion(ref)
            PreparedHostObjectDeletion(this, ref)
        } ?: return false
        return prepared.commit()
    }

    internal fun commitDeletion(ref: HostObjectRef): Boolean = PluginStoreTransactionLock.withLock(base) {
        val path = objectPath(ref.key)
        requireNoFollowDeletion(ref)
        if (Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) {
            deleteAndForce(deletionPath(ref.key), deletions)
            return@withLock false
        }
        requireObject(path, ref)
        synchronized(leases) {
            if (leases.counts.getOrDefault(ref.key, 0) > 0) {
                leases.pendingDeletion.putIfAbsent(ref.key, PendingDeletion())
                return@withLock false
            }
            deleteAndForce(path, objects)
            deleteAndForce(deletionPath(ref.key), deletions)
            leases.pendingDeletion.remove(ref.key)
        }
        true
    }

    internal fun abortDeletion(ref: HostObjectRef) = PluginStoreTransactionLock.withLock(base) {
        val ledger = deletionPath(ref.key)
        if (Files.exists(ledger, LinkOption.NOFOLLOW_LINKS)) {
            require(decodeDeletion(Files.readAllBytes(ledger)) == ref) {
                "Host object deletion abort identity mismatch"
            }
            deleteAndForce(ledger, deletions)
        }
    }

    /** Recovery never runs plugin code; each business owner supplies its own frozen reference snapshot. */
    fun recover(referencedObjectsByOwner: Map<String, Set<HostObjectRef>>): HostObjectRecovery {
        val ownerSnapshots = referencedObjectsByOwner.mapValues { (owner, refs) ->
            require(owner.isNotBlank()) { "Host object recovery owner must not be blank" }
            require(refs.groupBy(HostObjectRef::key).values.none { it.size > 1 }) {
                "business metadata contains conflicting Host object refs for $owner"
            }
            java.util.Set.copyOf(refs).associateBy(HostObjectRef::key)
        }.let { java.util.Map.copyOf(it) }
        val referencedByKey = ownerSnapshots.values.flatMap { it.values }.groupBy(HostObjectRef::key).mapValues {
            (_, refs) ->
            require(refs.distinct().size == 1) { "business metadata contains conflicting cross-owner Host object refs" }
            refs.single()
        }
        return PluginStoreTransactionLock.withLock(base) {
        val completed = ArrayList<String>()
        val reclaimed = ArrayList<String>()
        val failures = ArrayList<String>()
        reconcileLedgerTemps(failures)
        Files.list(ledgers).use { entries ->
            entries.filter { it.fileName.toString().endsWith(".ledger") }.sorted().forEach { path ->
                try {
                    val ledger = readLedger(path)
                    if (ledger.transactionId in activeTransactions) return@forEach
                    when (ledger.state) {
                        HostObjectLedgerState.PREPARING -> {
                            deleteAndForce(staging.resolve("${ledger.transactionId}.part"), staging)
                            deleteAndForce(objectPath(ledger.key), objects)
                            deleteAndForce(path, ledgers)
                            reclaimed += ledger.transactionId
                        }
                        HostObjectLedgerState.OBJECT_READY -> {
                            val ref = ledger.toRef()
                            deleteAndForce(staging.resolve("${ledger.transactionId}.part"), staging)
                            val ownerSnapshot = ownerSnapshots[ledger.owner]
                            when {
                                ownerSnapshot == null -> {
                                    failures += "${path.fileName}: business snapshot is missing owner ${ledger.owner}"
                                }
                                ownerSnapshot[ref.key] == null -> {
                                    synchronized(leases) {
                                        if (leases.counts.getOrDefault(ref.key, 0) > 0) {
                                            leases.pendingDeletion[ref.key] = PendingDeletion(ledger.transactionId)
                                        } else {
                                            deleteAndForce(objectPath(ref.key), objects)
                                            deleteAndForce(path, ledgers)
                                            reclaimed += ledger.transactionId
                                        }
                                    }
                                }
                                ownerSnapshot[ref.key] != ref -> {
                                    failures += "${path.fileName}: business metadata conflicts with the prepared object"
                                }
                                else -> {
                                    verifyObject(objectPath(ref.key), ref)
                                    deleteAndForce(path, ledgers)
                                    completed += ledger.transactionId
                                }
                            }
                        }
                    }
                } catch (error: Throwable) {
                    failures += "${path.fileName}: ${error.message ?: error::class.java.name}"
                }
            }
        }
        reconcileStaging(failures)
        reconcileDeletions(referencedByKey, failures)
        HostObjectRecovery(completed, reclaimed, failures)
        }
    }

    private fun reconcileLedgerTemps(failures: MutableList<String>) {
        Files.list(ledgers).use { entries ->
            entries.sorted().forEach { path ->
                val name = path.fileName.toString()
                if (!LEDGER_TEMP.matches(name)) return@forEach
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(path)) {
                    failures += "$name: Host object ledger temporary is not a regular file"
                } else {
                    deleteAndForce(path, ledgers)
                }
            }
        }
    }

    private fun reconcileStaging(failures: MutableList<String>) {
        val ledgerTransactions = Files.list(ledgers).use { entries ->
            entries.map { it.fileName.toString() }
                .filter { LEDGER_FILE.matches(it) }
                .map { it.removeSuffix(".ledger") }
                .iterator().asSequence().toList()
                .toSet()
        }
        Files.list(staging).use { entries ->
            entries.sorted().forEach { path ->
                val name = path.fileName.toString()
                val match = STAGING_FILE.matchEntire(name)
                if (match == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ||
                    Files.isSymbolicLink(path)) {
                    failures += "$name: unexpected Host object staging entry"
                } else if (match.groupValues[1] !in ledgerTransactions) {
                    deleteAndForce(path, staging)
                }
            }
        }
    }

    /** Replays only explicit delete facts; unrelated ledgerless objects are never guessed as garbage. */
    private fun reconcileDeletions(referencedByKey: Map<String, HostObjectRef>, failures: MutableList<String>) {
        Files.list(deletions).use { entries ->
            entries.sorted().forEach { path ->
                val name = path.fileName.toString()
                val match = DELETION_FILE.matchEntire(name)
                if (match == null || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ||
                    Files.isSymbolicLink(path)) {
                    failures += "$name: unexpected Host object deletion entry"
                    return@forEach
                }
                runCatching {
                    val ref = decodeDeletion(Files.readAllBytes(path))
                    require(ref.key == match.groupValues[1]) { "Host object deletion filename mismatch" }
                    if (referencedByKey[ref.key] != null) {
                        require(referencedByKey[ref.key] == ref) {
                            "business metadata conflicts with pending deletion"
                        }
                        deleteAndForce(path, deletions)
                    } else {
                        synchronized(leases) {
                            if (leases.counts.getOrDefault(ref.key, 0) == 0) {
                                val objectPath = objectPath(ref.key)
                                if (Files.exists(objectPath, LinkOption.NOFOLLOW_LINKS)) requireObject(objectPath, ref)
                                deleteAndForce(objectPath, objects)
                                deleteAndForce(path, deletions)
                            } else {
                                leases.pendingDeletion.putIfAbsent(ref.key, PendingDeletion())
                            }
                        }
                    }
                }.onFailure { error ->
                    failures += "$name: ${error.message ?: error::class.java.name}"
                }
            }
        }
    }

    internal fun finish(
        transactionId: String,
        owner: String,
        key: String,
        stagingPath: Path,
        length: Long,
        sha256: String,
        externallyManaged: Boolean = false,
    ): PreparedHostObject = PluginStoreTransactionLock.withLock(base) {
        if (!externallyManaged) {
            val current = readLedger(ledgerPath(transactionId))
            require(current == HostObjectLedger.preparing(transactionId, owner, key)) {
                "Host object prepare ledger changed"
            }
        } else {
            require(transactionId == key && transactionId in activeTransactions) { "content preparation is not active" }
        }
        val ref = HostObjectRef(key, length, sha256)
        requireStaging(stagingPath)
        require(Files.size(stagingPath) == length) { "Host object staging length changed" }
        val destination = objectPath(key)
        require(Files.notExists(destination, LinkOption.NOFOLLOW_LINKS)) { "Host object key collision" }
        Files.move(stagingPath, destination, StandardCopyOption.ATOMIC_MOVE)
        sealObject(destination)
        forceFile(destination)
        requireObject(destination, ref)
        forceDirectory(objects)
        forceDirectory(staging)
        if (!externallyManaged) writeLedger(HostObjectLedger.ready(transactionId, owner, ref))
        PreparedHostObject(this, transactionId, owner, ref, externallyManaged)
    }

    internal fun commit(prepared: PreparedHostObject) = PluginStoreTransactionLock.withLock(base) {
        if (prepared.externallyManaged) {
            requireObject(objectPath(prepared.ref.key), prepared.ref)
            check(activeTransactions.remove(prepared.transactionId)) { "content preparation was not active" }
            return@withLock
        }
        val ledger = readLedger(ledgerPath(prepared.transactionId))
        require(ledger.state == HostObjectLedgerState.OBJECT_READY && ledger.owner == prepared.owner &&
            ledger.toRef() == prepared.ref) { "Host object commit does not match its prepare ledger" }
        requireObject(objectPath(prepared.ref.key), prepared.ref)
        deleteAndForce(ledgerPath(prepared.transactionId), ledgers)
        check(activeTransactions.remove(prepared.transactionId)) {
            "Host object committed transaction was not active"
        }
    }

    internal fun deferToRecovery(transactionId: String) {
        activeTransactions.remove(transactionId)
    }

    internal fun abort(transactionId: String, key: String, stagingPath: Path? = null, externallyManaged: Boolean = false) {
        try {
            PluginStoreTransactionLock.withLock(base) {
                val normalizedStaging = stagingPath?.toAbsolutePath()?.normalize()
                normalizedStaging?.let { if (it.parent == staging) deleteAndForce(it, staging) }
                if (externallyManaged) {
                    synchronized(leases) {
                        check(leases.counts.getOrDefault(key, 0) == 0) { "prepared content has active readers" }
                        deleteAndForce(objectPath(key), objects)
                    }
                    return@withLock
                }
                val ledgerPath = ledgerPath(transactionId)
                if (Files.exists(ledgerPath, LinkOption.NOFOLLOW_LINKS)) {
                    val ledger = readLedger(ledgerPath)
                    require(ledger.key == key) { "Host object abort identity mismatch" }
                    synchronized(leases) {
                        if (leases.counts.getOrDefault(key, 0) > 0) {
                            leases.pendingDeletion[key] = PendingDeletion(transactionId, normalizedStaging)
                            return@withLock
                        }
                        deleteAndForce(objectPath(key), objects)
                        deleteAndForce(ledgerPath, ledgers)
                    }
                }
            }
        } finally {
            activeTransactions.remove(transactionId)
        }
    }

    private fun release(key: String) {
        PluginStoreTransactionLock.withLock(base) {
            synchronized(leases) {
                val remaining = requireNotNull(leases.counts[key]) - 1
                if (remaining == 0) {
                    leases.counts.remove(key)
                    leases.pendingDeletion[key]?.let { pending ->
                        pending.stagingPath?.let { deleteAndForce(it, staging) }
                        deleteAndForce(objectPath(key), objects)
                        pending.transactionId?.let { deleteAndForce(ledgerPath(it), ledgers) }
                        deleteAndForce(deletionPath(key), deletions)
                        leases.pendingDeletion.remove(key)
                    }
                } else {
                    leases.counts[key] = remaining
                }
            }
        }
    }

    /** Caller holds [leases]. A parent [HostObjectLease] permits reads after deletion becomes pending. */
    private fun openRetained(ref: HostObjectRef): HostObjectInput {
        val path = objectPath(ref.key)
        requireObject(path, ref)
        val input = Files.newInputStream(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS)
        leases.counts[ref.key] = leases.counts.getOrDefault(ref.key, 0) + 1
        return HostObjectInput(ref, input) { release(ref.key) }
    }

    private fun writeLedger(ledger: HostObjectLedger) = atomicWrite(ledgerPath(ledger.transactionId), ledger.encode())

    private fun readLedger(path: Path): HostObjectLedger {
        require(path.normalize().parent == ledgers && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) &&
            !Files.isSymbolicLink(path)) { "Host object ledger is not a regular file" }
        return HostObjectLedger.decode(Files.readAllBytes(path)).also {
            require(path == ledgerPath(it.transactionId)) { "Host object ledger filename mismatch" }
        }
    }

    private fun ledgerPath(transactionId: String): Path {
        require(CANONICAL_UUID.matches(transactionId)) { "invalid Host object transaction id" }
        return ledgers.resolve("$transactionId.ledger")
    }

    private fun deletionPath(key: String): Path {
        require(CANONICAL_UUID.matches(key)) { "invalid Host object deletion key" }
        return deletions.resolve("$key.delete")
    }

    private fun writeDeletion(ref: HostObjectRef) {
        atomicWrite(
            deletionPath(ref.key),
            "${ref.key}\n${ref.length}\n${ref.sha256}\n".encodeToByteArray(),
        )
    }

    private fun requireNoFollowDeletion(ref: HostObjectRef) {
        val path = deletionPath(ref.key)
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
            "Host object deletion ledger is missing or invalid"
        }
        require(decodeDeletion(Files.readAllBytes(path)) == ref) { "Host object deletion ledger changed" }
    }

    private fun decodeDeletion(bytes: ByteArray): HostObjectRef {
        val lines = bytes.decodeToString().split('\n')
        require(lines.size == 4 && lines.last().isEmpty()) { "invalid Host object deletion ledger" }
        return HostObjectRef(lines[0], lines[1].toLong(), lines[2])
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
    private val externallyManaged: Boolean = false,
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
            return store.finish(transactionId, owner, key, stagingPath, length, sha256, externallyManaged).also { finished = true }
        } catch (error: Throwable) {
            closed = true
            try {
                channel.close()
                store.abort(transactionId, key, stagingPath, externallyManaged)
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
                // Abort below remains authoritative; close failure cannot retain the ledger silently.
            }
            store.abort(transactionId, key, stagingPath, externallyManaged)
        }
    }
}

internal class PreparedHostObject internal constructor(
    private val store: HostObjectStore,
    internal val transactionId: String,
    internal val owner: String,
    val ref: HostObjectRef,
    internal val externallyManaged: Boolean = false,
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
        store.abort(transactionId, ref.key, externallyManaged = externallyManaged)
        terminal = true
    }
}

internal class PreparedHostObjectDeletion internal constructor(
    private val store: HostObjectStore,
    val ref: HostObjectRef,
) : AutoCloseable {
    private var terminal = false

    @Synchronized
    fun commit(): Boolean {
        check(!terminal) { "prepared Host object deletion is already terminal" }
        return store.commitDeletion(ref).also { terminal = true }
    }

    @Synchronized
    override fun close() {
        if (terminal) return
        store.abortDeletion(ref)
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

private enum class HostObjectLedgerState { PREPARING, OBJECT_READY }

private data class HostObjectLedger(
    val transactionId: String,
    val owner: String,
    val key: String,
    val state: HostObjectLedgerState,
    val length: Long,
    val sha256: String?,
) {
    fun toRef(): HostObjectRef {
        require(state == HostObjectLedgerState.OBJECT_READY && length >= 0 && sha256 != null) {
            "Host object ledger is not ready"
        }
        return HostObjectRef(key, length, sha256)
    }

    fun encode(): ByteArray = buildString {
        append("HOBJ1\n")
        append("transaction=").append(transactionId).append('\n')
        append("owner=").append(Base64.getUrlEncoder().withoutPadding().encodeToString(owner.encodeToByteArray())).append('\n')
        append("key=").append(key).append('\n')
        append("state=").append(state.name).append('\n')
        append("length=").append(this@HostObjectLedger.length).append('\n')
        append("sha256=").append(sha256 ?: "-").append('\n')
    }.encodeToByteArray()

    companion object {
        fun preparing(transactionId: String, owner: String, key: String) =
            HostObjectLedger(transactionId, owner, key, HostObjectLedgerState.PREPARING, -1, null)

        fun ready(transactionId: String, owner: String, ref: HostObjectRef) =
            HostObjectLedger(transactionId, owner, ref.key, HostObjectLedgerState.OBJECT_READY, ref.length, ref.sha256)

        fun decode(bytes: ByteArray): HostObjectLedger {
            val lines = bytes.decodeToString(throwOnInvalidSequence = true).lines()
            require(lines.size == 8 && lines.last().isEmpty() && lines[0] == "HOBJ1") {
                "invalid Host object ledger grammar"
            }
            fun field(index: Int, name: String): String = lines[index].removePrefix("$name=").also {
                require(it != lines[index]) { "missing Host object ledger field $name" }
            }
            val transaction = field(1, "transaction")
            val owner = Base64.getUrlDecoder().decode(field(2, "owner")).decodeToString(throwOnInvalidSequence = true)
            val key = field(3, "key")
            val state = HostObjectLedgerState.valueOf(field(4, "state"))
            val length = field(5, "length").toLong()
            val sha = field(6, "sha256").takeUnless { it == "-" }
            require(CANONICAL_UUID.matches(transaction) && CANONICAL_UUID.matches(key)) { "invalid Host object ledger id" }
            require(owner.isNotBlank() && '\n' !in owner && '\r' !in owner) { "invalid Host object ledger owner" }
            when (state) {
                HostObjectLedgerState.PREPARING -> require(length == -1L && sha == null)
                HostObjectLedgerState.OBJECT_READY -> require(length >= 0 && sha != null && SHA256.matches(sha))
            }
            return HostObjectLedger(transaction, owner, key, state, length, sha)
        }
    }
}

private class LeaseState {
    val counts = HashMap<String, Int>()
    val pendingDeletion = HashMap<String, PendingDeletion>()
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

private data class PendingDeletion(
    val transactionId: String? = null,
    val stagingPath: Path? = null,
)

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
private val LEDGER_FILE = Regex("$CANONICAL_UUID\\.ledger")
private val LEDGER_TEMP = Regex("\\.($CANONICAL_UUID)\\.ledger\\.($CANONICAL_UUID)\\.tmp")
private val STAGING_FILE = Regex("($CANONICAL_UUID)\\.part")
private val DELETION_FILE = Regex("($CANONICAL_UUID)\\.delete")
