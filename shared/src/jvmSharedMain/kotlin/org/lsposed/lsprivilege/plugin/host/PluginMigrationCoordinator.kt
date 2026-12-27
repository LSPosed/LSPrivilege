package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.Paths
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.lsposed.lsprivilege.plugin.api.*

internal data class MigrationInputRevision(
    val id: String,
    val revision: Long,
)

internal interface FrozenMigrationAuthority : AutoCloseable {
    val selectionIdentity: String
    val generation: Long
    val inputs: List<PluginMigrationInput>
    val revisions: List<MigrationInputRevision>
}

internal data class MigrationPreparedObject(
    val id: String,
    val mediaType: String,
    val ref: HostObjectRef,
    val contract: ResourceContractId? = null,
)

internal data class MigrationCommitFact(
    val idempotencyKey: String,
    val selectionIdentity: String,
    val generation: Long,
    val outputs: List<MigrationPreparedObject>,
)

internal sealed interface MigrationAuthorityCommitResult {
    data class Committed(val fact: MigrationCommitFact) : MigrationAuthorityCommitResult
    data class Stale(val reason: String) : MigrationAuthorityCommitResult
}

internal interface PluginMigrationRecoveryAuthority {
    fun committed(idempotencyKey: String): MigrationCommitFact?
    fun recoverOutputs(referenced: Set<HostObjectRef>): HostObjectRecovery
}

internal interface PluginMigrationAuthority : PluginMigrationRecoveryAuthority {
    fun freeze(descriptor: PluginMigrationDescriptor): FrozenMigrationAuthority
    fun prepareOutput(
        id: String,
        mediaType: String,
        payload: ReadablePayload,
        maximumLength: Long,
    ): Pair<MigrationPreparedObject, PreparedHostObject>
    fun prepareOutput(
        id: String,
        mediaType: String,
        payload: ReadablePayload,
        maximumLength: Long,
        contract: ResourceContractId?,
    ): Pair<MigrationPreparedObject, PreparedHostObject> {
        require(contract == null) { "migration authority does not accept a Resource contract" }
        return prepareOutput(id, mediaType, payload, maximumLength)
    }
    fun commit(
        descriptor: PluginMigrationDescriptor,
        expected: FrozenMigrationAuthority,
        outputs: List<MigrationPreparedObject>,
    ): MigrationAuthorityCommitResult
}

/** Materializes and validates large authority outputs before the Manager-wide CAS section. */
internal interface PreparedMigrationAuthorityCommit : AutoCloseable

internal interface StagedPluginMigrationAuthority {
    suspend fun prepareAuthorityCommit(
        descriptor: PluginMigrationDescriptor,
        expected: FrozenMigrationAuthority,
        outputs: List<MigrationPreparedObject>,
    ): PreparedMigrationAuthorityCommit

    fun commitPrepared(
        descriptor: PluginMigrationDescriptor,
        expected: FrozenMigrationAuthority,
        outputs: List<MigrationPreparedObject>,
        prepared: PreparedMigrationAuthorityCommit,
    ): MigrationAuthorityCommitResult
}

internal fun HostObjectStore.prepareMigrationOutput(
    owner: String,
    id: String,
    mediaType: String,
    payload: ReadablePayload,
    maximumLength: Long,
): Pair<MigrationPreparedObject, PreparedHostObject> = prepareMigrationOutput(
    owner,
    id,
    mediaType,
    payload,
    null,
    maximumLength,
)

internal fun HostObjectStore.prepareMigrationOutput(
    owner: String,
    id: String,
    mediaType: String,
    payload: ReadablePayload,
    contract: ResourceContractId?,
    maximumLength: Long,
): Pair<MigrationPreparedObject, PreparedHostObject> {
    val prepared = begin(owner, maximumLength).use { writer ->
        payload.open().use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                if (Thread.currentThread().isInterrupted) throw InterruptedException("migration output copy interrupted")
                val count = input.read(buffer, 0, buffer.size)
                if (count < 0) break
                writer.write(buffer, 0, count)
            }
        }
        writer.finish()
    }
    return MigrationPreparedObject(id, mediaType, prepared.ref, contract) to prepared
}

internal class LeasedHostObjectPayload(
    private val lease: HostObjectLease,
) : ReadablePayload {
    override fun open(): ArtifactReader {
        val input = lease.open()
        return object : ArtifactReader {
            override val size: Long = input.ref.length
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int = input.read(buffer, offset, length)
            override fun close() = input.close()
        }
    }
}

/** Rechecks the captured management graph inside the coordinator's transaction lock. */
internal class SelectionBoundMigrationAuthority(
    private val delegate: PluginMigrationAuthority,
    private val available: () -> Boolean,
) : PluginMigrationAuthority by delegate, StagedPluginMigrationAuthority {
    override fun freeze(descriptor: PluginMigrationDescriptor): FrozenMigrationAuthority {
        check(available()) { "Migration target graph is no longer available" }
        return delegate.freeze(descriptor)
    }

    override fun commit(descriptor: PluginMigrationDescriptor, expected: FrozenMigrationAuthority,
        outputs: List<MigrationPreparedObject>): MigrationAuthorityCommitResult {
        if (!available()) return MigrationAuthorityCommitResult.Stale("Migration target graph changed")
        return delegate.commit(descriptor, expected, outputs)
    }

    override suspend fun prepareAuthorityCommit(descriptor: PluginMigrationDescriptor,
        expected: FrozenMigrationAuthority, outputs: List<MigrationPreparedObject>): PreparedMigrationAuthorityCommit =
        (delegate as? StagedPluginMigrationAuthority)?.prepareAuthorityCommit(descriptor, expected, outputs)
            ?: DirectPreparedMigrationAuthorityCommit

    override fun commitPrepared(descriptor: PluginMigrationDescriptor, expected: FrozenMigrationAuthority,
        outputs: List<MigrationPreparedObject>, prepared: PreparedMigrationAuthorityCommit): MigrationAuthorityCommitResult {
        if (!available()) return MigrationAuthorityCommitResult.Stale("Migration target graph changed")
        return (delegate as? StagedPluginMigrationAuthority)?.commitPrepared(descriptor, expected, outputs, prepared)
            ?: delegate.commit(descriptor, expected, outputs)
    }
}

private data object DirectPreparedMigrationAuthorityCommit : PreparedMigrationAuthorityCommit {
    override fun close() = Unit
}

internal interface RetainedMigrationImplementation : AutoCloseable {
    fun open(context: PluginMigrationContext): OpenedMigrationRuntime
}

internal interface OpenedMigrationRuntime : AutoCloseable {
    val implementation: PluginDataMigration
    val contextOwner: AutoCloseable
    fun validate(output: PluginMigrationOutput): PluginMigrationOutput = output
}

internal fun interface PluginMigrationRuntimeFactory {
    fun retain(descriptor: PluginMigrationDescriptor): RetainedMigrationImplementation
}

enum class PluginMigrationTerminalStatus {
    COMMITTED,
    ALREADY_COMMITTED,
    STALE,
    FAILED,
}

data class PluginMigrationResult(
    val status: PluginMigrationTerminalStatus,
    val idempotencyKey: String,
    val outputs: List<String>,
    val failureCode: String?,
    val cleanupFailures: List<String>,
)

/** Three-phase migration coordinator. No plugin code runs while the manager transaction lock is held. */
internal class PluginMigrationCoordinator(
    root: Path,
    private val authority: PluginMigrationRecoveryAuthority,
    private val runtimes: PluginMigrationRuntimeFactory? = null,
    transactionRoot: Path = root,
    private val prepareTimeoutMillis: Long = 60_000,
    private val targetCodec: ExactExtensionRef? = null,
) {
    private val base = root.toAbsolutePath().normalize()
    private val transactionRoot = transactionRoot.toAbsolutePath().normalize()
    private val ledgers = base.resolve("ledgers")
    private val json = Json { encodeDefaults = true; explicitNulls = true; ignoreUnknownKeys = false }

    init {
        require(prepareTimeoutMillis > 0) { "migration prepare timeout must be positive" }
        createNoFollowDirectory(base)
        createNoFollowDirectories(base, Paths.get("ledgers"))
    }

    suspend fun migrate(descriptor: PluginMigrationDescriptor): PluginMigrationResult {
        val commandContext = currentCoroutineContext()
        commandContext.ensureActive()
        val mutableAuthority = authority as? PluginMigrationAuthority
            ?: error("migration coordinator was opened for recovery only")
        val runtimeFactory = requireNotNull(runtimes) { "migration runtime factory is unavailable" }
        authority.committed(descriptor.idempotencyKey)?.let { committed ->
            return PluginMigrationResult(
                PluginMigrationTerminalStatus.ALREADY_COMMITTED,
                descriptor.idempotencyKey,
                committed.outputs.map(MigrationPreparedObject::id),
                null,
                emptyList(),
            )
        }

        val transactionId = UUID.randomUUID().toString()
        var frozen: FrozenMigrationAuthority? = null
        var retained: RetainedMigrationImplementation? = null
        var repeated: MigrationCommitFact? = null
        var registered = false
        try {
            withTimeout(prepareTimeoutMillis) {
                frozen = runInterruptible(Dispatchers.IO) { mutableAuthority.freeze(descriptor) }
                retained = runtimeFactory.retain(descriptor)
            }
            PluginStoreTransactionLock.withLock(transactionRoot) {
                repeated = authority.committed(descriptor.idempotencyKey)
                if (repeated == null) {
                    val ledger = ledgerPath(transactionId)
                    check(activeMigrationTransactions.add(ledger)) { "migration transaction identity collided" }
                    registered = true
                    try {
                        writeLedger(
                            StoredMigrationLedger.preparing(
                                transactionId,
                                descriptor,
                                requireNotNull(frozen), targetCodec,
                            ),
                        )
                    } catch (error: Throwable) {
                        activeMigrationTransactions.remove(ledger)
                        registered = false
                        throw error
                    }
                }
            }
        } catch (error: Throwable) {
            if (registered) activeMigrationTransactions.remove(ledgerPath(transactionId))
            val cleanup = closeOwners(null, retained, frozen)
            if (error is CancellationException && error !is TimeoutCancellationException) throw error
            org.apache.logging.log4j.LogManager.getLogger(PluginMigrationCoordinator::class.java)
                .error("Migration Freeze failed for {}", descriptor.scopeKind, error)
            return failed(transactionId, descriptor, "MIGRATION_FREEZE_FAILED", cleanup)
        }
        repeated?.let { committed ->
            val cleanup = closeOwners(null, retained, frozen)
            return PluginMigrationResult(
                if (cleanup.isEmpty()) PluginMigrationTerminalStatus.ALREADY_COMMITTED
                else PluginMigrationTerminalStatus.FAILED,
                descriptor.idempotencyKey,
                if (cleanup.isEmpty()) committed.outputs.map(MigrationPreparedObject::id) else emptyList(),
                if (cleanup.isEmpty()) null else "MIGRATION_CLOSE_FAILED",
                cleanup,
            )
        }

        return try {
            run migration@{
                val exactFrozen = requireNotNull(frozen)
                val exactRetained = requireNotNull(retained)
                var opened: OpenedMigrationRuntime? = null
                val prepared = ArrayList<Pair<MigrationPreparedObject, PreparedHostObject>>()
                var authorityPrepared: PreparedMigrationAuthorityCommit? = null
                var authorityValidationStarted = false
                try {
                    withTimeout(prepareTimeoutMillis) {
                        val context = ImmutableMigrationContext(descriptor, exactFrozen.inputs)
                        opened = exactRetained.open(context)
                        val output = requireNotNull(opened).implementation.prepare(context)
                        require(output.map(PluginMigrationOutput::id).distinct().size == output.size) {
                            "migration outputs contain duplicate ids"
                        }
                        if (descriptor.scopeKind == PluginMigrationScopeKind.RESOURCE) {
                            require(output.map(PluginMigrationOutput::id).toSet() ==
                                exactFrozen.inputs.map(PluginMigrationInput::id).toSet()
                            ) { "resource migration outputs must map one-to-one to frozen inputs" }
                            require(output.all { it.contract == descriptor.targetContract }) {
                                "resource migration output contract differs from descriptor"
                            }
                        } else {
                            require(output.all { it.contract == null }) {
                                "settings/storage migration output cannot declare a Resource contract"
                            }
                        }
                        output.forEach { raw ->
                            val value = runInterruptible(Dispatchers.IO) {
                                requireNotNull(opened).validate(raw)
                            }
                            prepared += runInterruptible(Dispatchers.IO) {
                                mutableAuthority.prepareOutput(
                                    value.id,
                                    value.mediaType,
                                    value.payload,
                                    MAX_MIGRATION_OUTPUT_BYTES,
                                    value.contract,
                                )
                            }
                        }
                        val outputFacts = prepared.map(Pair<MigrationPreparedObject, PreparedHostObject>::first)
                        authorityValidationStarted = true
                        authorityPrepared =
                            (mutableAuthority as? StagedPluginMigrationAuthority)?.prepareAuthorityCommit(
                                descriptor,
                                exactFrozen,
                                outputFacts,
                            ) ?: DirectPreparedMigrationAuthorityCommit
                    }
                } catch (error: Throwable) {
                    val cleanup = authorityPrepared?.let(::closeAuthorityPrepared).orEmpty() +
                        closePrepared(prepared) + closeOwners(opened, exactRetained, exactFrozen)
                    val code = if (authorityValidationStarted) {
                        "MIGRATION_OUTPUT_VALIDATION_FAILED"
                    } else {
                        "MIGRATION_PREPARE_FAILED"
                    }
                    val terminal = failed(transactionId, descriptor, code, cleanup)
                    if (error is CancellationException && error !is TimeoutCancellationException) throw error
                    org.apache.logging.log4j.LogManager.getLogger(PluginMigrationCoordinator::class.java)
                        .error("Migration Prepare failed for {}", descriptor.scopeKind, error)
                    return@migration terminal
                }

                val outputFacts = prepared.map(Pair<MigrationPreparedObject, PreparedHostObject>::first)
                val exactAuthorityPrepared = requireNotNull(authorityPrepared)
                try {
                    PluginStoreTransactionLock.withLock(transactionRoot) {
                        val current = readLedger(transactionId)
                        require(current.state == StoredMigrationState.PREPARING) {
                            "migration ledger cannot enter PREPARED from ${current.state}"
                        }
                        writeLedger(
                            current.copy(
                                state = StoredMigrationState.PREPARED,
                                outputs = outputFacts.map(MigrationPreparedObject::stored),
                            ),
                        )
                    }
                } catch (error: Throwable) {
                    val cleanup = closeAuthorityPrepared(exactAuthorityPrepared) + closePrepared(prepared) +
                        closeOwners(opened, exactRetained, exactFrozen)
                    return@migration failed(
                        transactionId,
                        descriptor,
                        "MIGRATION_PREPARED_LEDGER_FAILED",
                        cleanup,
                    )
                }

                var commitStarted = false
                val commit = try {
                    PluginStoreTransactionLock.withLock(transactionRoot) {
                        commandContext.ensureActive()
                        commitStarted = true
                        (mutableAuthority as? StagedPluginMigrationAuthority)?.commitPrepared(
                            descriptor,
                            exactFrozen,
                            outputFacts,
                            exactAuthorityPrepared,
                        ) ?: mutableAuthority.commit(descriptor, exactFrozen, outputFacts)
                    }
                } catch (error: Throwable) {
                    if (!commitStarted) {
                        val cleanup = closeAuthorityPrepared(exactAuthorityPrepared) + closePrepared(prepared) +
                            closeOwners(opened, exactRetained, exactFrozen)
                        failed(transactionId, descriptor, "MIGRATION_CANCELLED_BEFORE_COMMIT", cleanup)
                        throw error
                    }
                    // The authority may have published before its durability/readback step failed.
                    // Keep PREPARED and its bytes for recovery rather than aborting visible outputs.
                    prepared.forEach { it.second.deferToRecovery() }
                    val cleanup = closeAuthorityPrepared(exactAuthorityPrepared) +
                        closeOwners(opened, exactRetained, exactFrozen)
                    return@migration PluginMigrationResult(
                        PluginMigrationTerminalStatus.FAILED, descriptor.idempotencyKey,
                        emptyList(), "MIGRATION_COMMIT_UNCERTAIN", cleanup,
                    )
                }

                val status: PluginMigrationTerminalStatus
                val failureCode: String?
                val outputCleanup: List<String>
                val authorityCleanup = closeAuthorityPrepared(exactAuthorityPrepared)
                when (commit) {
                    is MigrationAuthorityCommitResult.Committed -> {
                        outputCleanup = finalizePrepared(prepared)
                        status = PluginMigrationTerminalStatus.COMMITTED
                        failureCode = null
                    }
                    is MigrationAuthorityCommitResult.Stale -> {
                        outputCleanup = closePrepared(prepared)
                        status = PluginMigrationTerminalStatus.STALE
                        failureCode = "MIGRATION_CAS_STALE"
                    }
                }
                val ownerCleanup = authorityCleanup + outputCleanup + closeOwners(opened, exactRetained, exactFrozen)
                val terminal = if (ownerCleanup.isEmpty()) status else PluginMigrationTerminalStatus.FAILED
                val terminalCode = when {
                    ownerCleanup.isEmpty() -> failureCode
                    authorityCleanup.isNotEmpty() -> "MIGRATION_AUTHORITY_PREPARE_CLOSE_FAILED"
                    outputCleanup.isNotEmpty() && commit is MigrationAuthorityCommitResult.Committed ->
                        "MIGRATION_OUTPUT_FINALIZE_FAILED"
                    outputCleanup.isNotEmpty() -> "MIGRATION_OUTPUT_CLOSE_FAILED"
                    else -> "MIGRATION_CLOSE_FAILED"
                }
                val terminalWriteFailure = runCatching {
                    writeTerminal(transactionId, terminal, terminalCode, ownerCleanup)
                }.exceptionOrNull()?.let { error ->
                    "migration-terminal:MIGRATION_TERMINAL_WRITE_FAILED:${error.message ?: error::class.java.name}"
                }
                val cleanup = ownerCleanup + listOfNotNull(terminalWriteFailure)
                PluginMigrationResult(
                    if (terminalWriteFailure == null) terminal else PluginMigrationTerminalStatus.FAILED,
                    descriptor.idempotencyKey,
                    if (status == PluginMigrationTerminalStatus.COMMITTED) {
                        prepared.map { it.first.id }
                    } else {
                        emptyList()
                    },
                    if (terminalWriteFailure == null) terminalCode else "MIGRATION_TERMINAL_WRITE_FAILED",
                    cleanup,
                )
            }
        } finally {
            if (registered) activeMigrationTransactions.remove(ledgerPath(transactionId))
        }
    }

    /** Startup recovery is deterministic and never constructs migration plugin code. */
    fun recover(): List<PluginMigrationResult> = PluginStoreTransactionLock.withLock(transactionRoot) {
        if (activeMigrationTransactions.any { it.parent == ledgers }) return@withLock emptyList()
        val storedLedgers = listLedgers()
        val referenced = linkedSetOf<HostObjectRef>()
        storedLedgers.forEach { ledger ->
            val committed = authority.committed(ledger.idempotencyKey)
            if (committed != null && committed.outputs.map(MigrationPreparedObject::stored).toSet() ==
                ledger.outputs.toSet()
            ) {
                referenced += committed.outputs.map(MigrationPreparedObject::ref)
            }
        }
        val objectRecovery = authority.recoverOutputs(referenced)
        check(objectRecovery.failures.isEmpty()) {
            "migration object recovery failed: ${objectRecovery.failures.joinToString()}"
        }
        storedLedgers.filter { it.state == StoredMigrationState.PREPARING || it.state == StoredMigrationState.PREPARED }
            .map { ledger ->
                val committed = authority.committed(ledger.idempotencyKey)
                val result = if (committed != null &&
                    committed.outputs.map(MigrationPreparedObject::stored).toSet() == ledger.outputs.toSet()
                ) {
                    PluginMigrationResult(
                        PluginMigrationTerminalStatus.ALREADY_COMMITTED,
                        ledger.idempotencyKey,
                        committed.outputs.map(MigrationPreparedObject::id),
                        null,
                        emptyList(),
                    )
                } else {
                    PluginMigrationResult(
                        PluginMigrationTerminalStatus.FAILED,
                        ledger.idempotencyKey,
                        emptyList(),
                        "MIGRATION_PROCESS_DIED",
                        emptyList(),
                    )
                }
                writeTerminal(
                    ledger.transactionId,
                    result.status,
                    result.failureCode,
                    result.cleanupFailures,
                )
                result
            }
    }

    private fun failed(
        transactionId: String,
        descriptor: PluginMigrationDescriptor,
        code: String,
        cleanup: List<String>,
    ): PluginMigrationResult {
        var terminalCleanup = cleanup
        var failureCode = code
        if (Files.exists(ledgerPath(transactionId), LinkOption.NOFOLLOW_LINKS)) {
            runCatching {
                writeTerminal(transactionId, PluginMigrationTerminalStatus.FAILED, code, cleanup)
            }.onFailure { error ->
                failureCode = "MIGRATION_TERMINAL_WRITE_FAILED"
                terminalCleanup = cleanup +
                    "migration-terminal:$code:${error.message ?: error::class.java.name}"
            }
        }
        return PluginMigrationResult(
            PluginMigrationTerminalStatus.FAILED,
            descriptor.idempotencyKey,
            emptyList(),
            failureCode,
            terminalCleanup,
        )
    }

    private fun closeOwners(
        opened: OpenedMigrationRuntime?,
        retained: RetainedMigrationImplementation?,
        frozen: FrozenMigrationAuthority?,
    ): List<String> {
        val failures = ArrayList<String>()
        fun close(name: String, owner: AutoCloseable?) {
            try {
                owner?.close()
            } catch (error: Throwable) {
                failures += "$name:${error.message ?: error::class.java.name}"
            }
        }
        close("migration-context", opened?.contextOwner)
        close("migration-runtime", opened)
        close("installation-lease", retained)
        close("input-leases", frozen)
        return failures
    }

    private fun closePrepared(
        prepared: List<Pair<MigrationPreparedObject, PreparedHostObject>>,
    ): List<String> = prepared.mapIndexedNotNull { index, (_, owner) ->
        runCatching { owner.close() }.exceptionOrNull()?.let { error ->
            "migration-output[$index]:${error.message ?: error::class.java.name}"
        }
    }

    private fun closeAuthorityPrepared(prepared: PreparedMigrationAuthorityCommit): List<String> =
        runCatching { prepared.close() }.exceptionOrNull()?.let { error ->
            listOf("migration-authority-prepare:${error.message ?: error::class.java.name}")
        }.orEmpty()

    /**
     * Authority already references these objects. A failed object-ledger finalize must leave the
     * immutable object and ledger intact so startup recovery can complete it from the authority fact.
     */
    private fun finalizePrepared(
        prepared: List<Pair<MigrationPreparedObject, PreparedHostObject>>,
    ): List<String> = prepared.mapIndexedNotNull { index, (_, owner) ->
        runCatching { owner.commit() }.exceptionOrNull()?.let { error ->
            "migration-output[$index]:${error.message ?: error::class.java.name}"
        }
    }

    private fun writeTerminal(
        transactionId: String,
        status: PluginMigrationTerminalStatus,
        failureCode: String?,
        cleanup: List<String>,
    ) {
        PluginStoreTransactionLock.withLock(transactionRoot) {
            val current = readLedger(transactionId)
            require(current.state == StoredMigrationState.PREPARING || current.state == StoredMigrationState.PREPARED) {
                "migration terminal state is immutable: ${current.state}"
            }
            writeLedger(
                current.copy(
                    state = when (status) {
                        PluginMigrationTerminalStatus.COMMITTED,
                        PluginMigrationTerminalStatus.ALREADY_COMMITTED -> StoredMigrationState.COMMITTED
                        PluginMigrationTerminalStatus.STALE -> StoredMigrationState.STALE
                        PluginMigrationTerminalStatus.FAILED -> StoredMigrationState.FAILED
                    },
                    failureCode = failureCode,
                    cleanupFailures = cleanup,
                ),
            )
        }
    }

    private fun listLedgers(): List<StoredMigrationLedger> = Files.list(ledgers).use { paths ->
        paths.filter { it.fileName.toString().endsWith(".json") }.sorted().map { path ->
            require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
                "migration ledger is not a regular file"
            }
            json.decodeFromString(StoredMigrationLedger.serializer(), Files.readAllBytes(path).toString(Charsets.UTF_8)).also {
                require(path == ledgerPath(it.transactionId)) { "migration ledger filename mismatch" }
            }
        }.iterator().asSequence().toList()
    }

    private fun writeLedger(value: StoredMigrationLedger) {
        atomicWrite(ledgerPath(value.transactionId), json.encodeToString(value).encodeToByteArray())
    }

    private fun readLedger(transactionId: String): StoredMigrationLedger {
        val path = ledgerPath(transactionId)
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
            "migration ledger is missing or invalid"
        }
        return json.decodeFromString(StoredMigrationLedger.serializer(), Files.readAllBytes(path).toString(Charsets.UTF_8))
    }

    private fun ledgerPath(transactionId: String): Path {
        require(MIGRATION_UUID.matches(transactionId)) { "invalid migration transaction id" }
        return ledgers.resolve("$transactionId.json")
    }

    private companion object {
        const val MAX_MIGRATION_OUTPUT_BYTES = 512L * 1024L * 1024L
        val MIGRATION_UUID = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}")
        val activeMigrationTransactions = ConcurrentHashMap.newKeySet<Path>()
    }
}

private class ImmutableMigrationContext(
    override val descriptor: PluginMigrationDescriptor,
    inputs: List<PluginMigrationInput>,
) : PluginMigrationContext {
    override val inputs: List<PluginMigrationInput> = java.util.List.copyOf(inputs)
}

@Serializable
private enum class StoredMigrationState { PREPARING, PREPARED, COMMITTED, STALE, FAILED }

@Serializable
private data class StoredMigrationOutput(
    val id: String,
    val mediaType: String,
    val key: String,
    val length: Long,
    val digest: String,
    val contract: String? = null,
) {
    fun ref() = HostObjectRef(key, length, digest)
}

private fun MigrationPreparedObject.stored() = StoredMigrationOutput(
    id,
    mediaType,
    ref.key,
    ref.length,
    ref.sha256,
    contract?.value,
)

@Serializable
private data class StoredMigrationLedger(
    val transactionId: String,
    val idempotencyKey: String,
    val ownerGroupId: String,
    val ownerPluginId: String,
    val scopeKind: String,
    val scopeId: String,
    val fromVersion: Long,
    val toVersion: Long,
    val selectionIdentity: String,
    val generation: Long,
    val inputRevisions: List<StoredMigrationInputRevision>,
    val state: StoredMigrationState,
    val implementationRef: String = "legacy",
    val sourceContract: String? = null,
    val targetContract: String? = null,
    val targetCodecRef: String? = null,
    val outputs: List<StoredMigrationOutput> = emptyList(),
    val failureCode: String? = null,
    val cleanupFailures: List<String> = emptyList(),
) {
    companion object {
        fun preparing(
            transactionId: String,
            descriptor: PluginMigrationDescriptor,
            frozen: FrozenMigrationAuthority,
            targetCodec: ExactExtensionRef?,
        ) = StoredMigrationLedger(
            transactionId = transactionId,
            idempotencyKey = descriptor.idempotencyKey,
            ownerGroupId = descriptor.owner.groupId,
            ownerPluginId = descriptor.owner.pluginId,
            scopeKind = descriptor.scopeKind.name,
            scopeId = descriptor.scopeId,
            fromVersion = descriptor.fromVersion,
            toVersion = descriptor.toVersion,
            selectionIdentity = frozen.selectionIdentity,
            generation = frozen.generation,
            inputRevisions = frozen.revisions.map { StoredMigrationInputRevision(it.id, it.revision) },
            state = StoredMigrationState.PREPARING,
            implementationRef = descriptor.implementation.ledgerIdentity(),
            sourceContract = descriptor.sourceContract?.value,
            targetContract = descriptor.targetContract?.value,
            targetCodecRef = targetCodec?.ledgerIdentity(),
        )
    }
}

private fun ExactExtensionRef.ledgerIdentity(): String = kotlinx.serialization.json.JsonArray(listOf(
    module.plugin.feature.toString(), module.plugin.archiveSha256, module.artifact.toString(),
    module.contentSha256, extensionPointId, extensionId,
).map { kotlinx.serialization.json.JsonPrimitive(it) }).toString()

@Serializable
private data class StoredMigrationInputRevision(val id: String, val revision: Long)

internal data class MigrationRecoveryScope(
    val owner: PluginCoordinate,
    val scopeKind: PluginMigrationScopeKind,
    val scopeId: String,
    val selectionIdentity: String,
)

internal fun pendingMigrationRecoveryScopes(root: Path): List<MigrationRecoveryScope> {
    val base = root.toAbsolutePath().normalize()
    if (Files.notExists(base, LinkOption.NOFOLLOW_LINKS)) return emptyList()
    require(Files.isDirectory(base, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(base)) {
        "plugin migration recovery root is not a no-follow directory"
    }
    val json = Json { encodeDefaults = true; explicitNulls = true; ignoreUnknownKeys = false }
    return Files.walk(base).use { paths ->
        paths.filter { path -> path.fileName.toString().endsWith(".json") }
            .sorted()
            .map { path ->
                require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && !Files.isSymbolicLink(path)) {
                    "plugin migration ledger is not a regular file"
                }
                val ledger = json.decodeFromString(StoredMigrationLedger.serializer(), Files.readAllBytes(path).toString(Charsets.UTF_8))
                val expectedRoot = base.resolve(ledger.ownerGroupId)
                    .resolve(ledger.ownerPluginId)
                    .resolve(ledger.scopeKind.lowercase())
                    .resolve(migrationScopeDirectory(ledger.scopeId))
                require(path == expectedRoot.resolve("ledgers/${ledger.transactionId}.json")) {
                    "plugin migration ledger path does not match its scope"
                }
                ledger
            }
            .filter { it.state == StoredMigrationState.PREPARING || it.state == StoredMigrationState.PREPARED }
            .map { ledger ->
                MigrationRecoveryScope(
                    PluginCoordinate(ledger.ownerGroupId, ledger.ownerPluginId),
                    PluginMigrationScopeKind.valueOf(ledger.scopeKind),
                    ledger.scopeId,
                    ledger.selectionIdentity,
                )
            }
            .iterator().asSequence().toList()
            .distinctBy { listOf(it.owner.groupId, it.owner.pluginId, it.scopeKind.name, it.scopeId) }
    }
}

internal fun migrationScopeDirectory(scopeId: String): String =
    "scope-${dataSha256(scopeId.encodeToByteArray())}"
