package org.lsposed.lsprivilege.plugin.host

import java.io.ByteArrayInputStream
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class HostObjectStoreTest {
    @Test
    fun `prepared object can be validated before its business owner publishes the ref`() {
        val root = createTempDirectory("host-object-store")
        val store = HostObjectStore(root)
        val bytes = "immutable-object".encodeToByteArray()
        val prepared = store.ingest("resource:test", ByteArrayInputStream(bytes), 1024)

        store.open(prepared.ref).use { assertContentEquals(bytes, it.readBytes()) }
        assertTrue(Files.list(root.resolve("ledgers")).use { it.findAny().isPresent })
        prepared.commit()
        assertFalse(Files.list(root.resolve("ledgers")).use { it.findAny().isPresent })
        store.open(prepared.ref).use { assertContentEquals(bytes, it.readBytes()) }
    }

    @Test
    fun `referenced recovery retains its ledger when the object is missing or corrupt`() {
        fun assertRecoveryFailure(mutate: (Path, HostObjectRef) -> Unit) {
            val root = createTempDirectory("host-object-recover-corrupt")
            val prepared = HostObjectStore(root).ingest(
                "artifact:corrupt",
                ByteArrayInputStream("verified".encodeToByteArray()),
                32,
            )
            mutate(root.resolve("objects/${prepared.ref.key}.object"), prepared.ref)

            HostObjectStore.resetForProcessRestartForTest(root)
            val recovery = HostObjectStore(root).recover(mapOf("artifact:corrupt" to setOf(prepared.ref)))
            assertTrue(recovery.completedTransactions.isEmpty())
            assertTrue(recovery.failures.single().contains(prepared.transactionId))
            assertTrue(Files.exists(root.resolve("ledgers/${prepared.transactionId}.ledger")))
        }

        assertRecoveryFailure { path, _ -> Files.delete(path) }
        assertRecoveryFailure { path, _ ->
            path.toFile().setWritable(true, false)
            Files.write(path, "wrong-length".encodeToByteArray(), StandardOpenOption.TRUNCATE_EXISTING)
        }
        assertRecoveryFailure { path, _ ->
            path.toFile().setWritable(true, false)
            Files.write(path, "corrupt!".encodeToByteArray(), StandardOpenOption.TRUNCATE_EXISTING)
        }
    }

    @Test
    fun `recovery completes referenced ready objects and reclaims unreferenced objects`() {
        val referencedRoot = createTempDirectory("host-object-recover-referenced")
        val referencedStore = HostObjectStore(referencedRoot)
        val referenced = referencedStore.ingest(
            "artifact:referenced",
            ByteArrayInputStream("kept".encodeToByteArray()),
            32,
        )
        HostObjectStore.resetForProcessRestartForTest(referencedRoot)
        val referencedRecovery = HostObjectStore(referencedRoot).recover(
            mapOf("artifact:referenced" to setOf(referenced.ref)),
        )
        assertEquals(listOf(referenced.transactionId), referencedRecovery.completedTransactions)
        assertTrue(referencedRecovery.failures.isEmpty())
        HostObjectStore(referencedRoot).open(referenced.ref).use {
            assertContentEquals("kept".encodeToByteArray(), it.readBytes())
        }

        val orphanRoot = createTempDirectory("host-object-recover-orphan")
        val orphanStore = HostObjectStore(orphanRoot)
        val orphan = orphanStore.ingest(
            "artifact:orphan",
            ByteArrayInputStream("discarded".encodeToByteArray()),
            32,
        )
        HostObjectStore.resetForProcessRestartForTest(orphanRoot)
        val orphanRecovery = HostObjectStore(orphanRoot).recover(mapOf("artifact:orphan" to emptySet()))
        assertEquals(listOf(orphan.transactionId), orphanRecovery.reclaimedTransactions)
        assertFailsWith<IllegalArgumentException> { HostObjectStore(orphanRoot).open(orphan.ref) }
    }

    @Test
    fun `recovery never treats a missing owner snapshot as an unreferenced object`() {
        val root = createTempDirectory("host-object-recover-owner-snapshot")
        val store = HostObjectStore(root)
        val first = store.ingest("resource:first", ByteArrayInputStream("first".encodeToByteArray()), 32)
        val second = store.ingest("artifact:second", ByteArrayInputStream("second".encodeToByteArray()), 32)

        HostObjectStore.resetForProcessRestartForTest(root)
        val restarted = HostObjectStore(root)
        val recovery = restarted.recover(mapOf("resource:first" to setOf(first.ref)))

        assertEquals(listOf(first.transactionId), recovery.completedTransactions)
        assertTrue(recovery.failures.single().contains("artifact:second"))
        restarted.open(second.ref).use { assertContentEquals("second".encodeToByteArray(), it.readBytes()) }
        assertTrue(Files.exists(root.resolve("ledgers/${second.transactionId}.ledger")))
    }

    @Test
    fun `same key with conflicting business facts retains the object and ledger`() {
        val root = createTempDirectory("host-object-recover-conflict")
        val prepared = HostObjectStore(root).ingest(
            "resource:conflict",
            ByteArrayInputStream("verified".encodeToByteArray()),
            32,
        )
        val conflicting = prepared.ref.copy(sha256 = "0".repeat(64))

        HostObjectStore.resetForProcessRestartForTest(root)
        val restarted = HostObjectStore(root)
        val recovery = restarted.recover(mapOf("resource:conflict" to setOf(conflicting)))

        assertTrue(recovery.completedTransactions.isEmpty())
        assertTrue(recovery.reclaimedTransactions.isEmpty())
        assertTrue(recovery.failures.single().contains("conflicts"))
        restarted.open(prepared.ref).close()
        assertTrue(Files.exists(root.resolve("ledgers/${prepared.transactionId}.ledger")))
    }

    @Test
    fun `recovery removes interrupted staging without running a producer`() {
        val root = createTempDirectory("host-object-recover-preparing")
        val store = HostObjectStore(root)
        val writer = store.begin("migration:test", 32)
        writer.write("partial".encodeToByteArray())

        HostObjectStore.resetForProcessRestartForTest(root)
        val recovery = HostObjectStore(root).recover(emptyMap())
        assertEquals(1, recovery.reclaimedTransactions.size)
        assertTrue(recovery.completedTransactions.isEmpty())
        assertTrue(recovery.failures.isEmpty())
        writer.close()
    }

    @Test
    fun `PREPARING recovery removes an object moved before ledger advancement`() {
        val root = createTempDirectory("host-object-recover-move-window")
        val store = HostObjectStore(root)
        val writer = store.begin("migration:move-window", 32)
        writer.write("partial".encodeToByteArray())
        val ledger = Files.list(root.resolve("ledgers")).use { it.findFirst().orElseThrow() }
        val fields = Files.readAllLines(ledger).associate { line ->
            line.substringBefore('=') to line.substringAfter('=', missingDelimiterValue = "")
        }
        val transaction = fields.getValue("transaction")
        val key = fields.getValue("key")
        Files.move(
            root.resolve("staging/$transaction.part"),
            root.resolve("objects/$key.object"),
            StandardCopyOption.ATOMIC_MOVE,
        )

        HostObjectStore.resetForProcessRestartForTest(root)
        val recovery = HostObjectStore(root).recover(emptyMap())
        assertEquals(listOf(transaction), recovery.reclaimedTransactions)
        assertFalse(Files.exists(root.resolve("objects/$key.object")))
        writer.close()
    }

    @Test
    fun `active input lease defers deletion until the reader closes`() {
        val root = createTempDirectory("host-object-lease")
        val store = HostObjectStore(root)
        val prepared = store.ingest("artifact:lease", ByteArrayInputStream("leased".encodeToByteArray()), 32)
        prepared.commit()
        val input = store.open(prepared.ref)

        assertFalse(store.delete(prepared.ref))
        assertFailsWith<IllegalStateException> { store.open(prepared.ref) }
        assertContentEquals("leased".encodeToByteArray(), input.readBytes())
        input.close()
        assertFailsWith<IllegalArgumentException> { store.open(prepared.ref) }
    }

    @Test
    fun `pending deletion and a concurrent final release never admit a new reader`() {
        val root = createTempDirectory("host-object-lease-race")
        val store = HostObjectStore(root)
        val prepared = store.ingest("artifact:lease-race", ByteArrayInputStream("leased".encodeToByteArray()), 32)
        prepared.commit()
        val input = store.open(prepared.ref)
        assertFalse(store.delete(prepared.ref))
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val close = executor.submit {
                start.await()
                input.close()
            }
            val reopen = executor.submit<Boolean> {
                start.await()
                runCatching { store.open(prepared.ref).close() }.isSuccess
            }
            start.countDown()
            close.get()
            assertFalse(reopen.get())
            assertFailsWith<IllegalArgumentException> { store.open(prepared.ref) }
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `one authority process owns direct object access`() {
        val root = createTempDirectory("host-object-authority")
        HostObjectStore(root)

        FileChannel.open(root.resolve("host-object-authority.lock"), StandardOpenOption.WRITE).use { channel ->
            assertFailsWith<OverlappingFileLockException> { channel.tryLock() }
        }
    }

    @Test
    fun `closing a leased prepared object reclaims it after the final reader`() {
        val root = createTempDirectory("host-object-prepared-lease")
        val store = HostObjectStore(root)
        val prepared = store.ingest("artifact:prepared-lease", ByteArrayInputStream("leased".encodeToByteArray()), 32)
        val input = store.open(prepared.ref)

        prepared.close()
        assertFalse(store.delete(prepared.ref))
        assertFailsWith<IllegalStateException> { store.open(prepared.ref) }
        input.close()

        assertFailsWith<IllegalArgumentException> { store.open(prepared.ref) }
        assertFalse(Files.exists(root.resolve("ledgers/${prepared.transactionId}.ledger")))
    }

    @Test
    fun `recovery removes only formal ledger temporaries and unledgered staging files`() {
        val root = createTempDirectory("host-object-recover-temporaries")
        val store = HostObjectStore(root)
        val transaction = java.util.UUID.randomUUID().toString()
        val temporary = root.resolve("ledgers/.$transaction.ledger.${java.util.UUID.randomUUID()}.tmp")
        val staging = root.resolve("staging/$transaction.part")
        Files.write(temporary, "partial-ledger".encodeToByteArray(), StandardOpenOption.CREATE_NEW)
        Files.write(staging, "partial-object".encodeToByteArray(), StandardOpenOption.CREATE_NEW)

        val recovery = store.recover(emptyMap())

        assertTrue(recovery.failures.isEmpty())
        assertFalse(Files.exists(temporary))
        assertFalse(Files.exists(staging))
    }

    @Test
    fun `digest mismatch and byte limit leave no ledger or staging file`() {
        val root = createTempDirectory("host-object-reject")
        val store = HostObjectStore(root)
        val wrongDigest = "0".repeat(64)
        assertFailsWith<IllegalArgumentException> {
            store.ingest("artifact:digest", ByteArrayInputStream("value".encodeToByteArray()), 32, wrongDigest)
        }
        assertFailsWith<IllegalArgumentException> {
            store.begin("artifact:limit", 2).use { it.write("too-long".encodeToByteArray()) }
        }
        assertFalse(Files.list(root.resolve("ledgers")).use { it.findAny().isPresent })
        assertFalse(Files.list(root.resolve("staging")).use { it.findAny().isPresent })
    }
}
