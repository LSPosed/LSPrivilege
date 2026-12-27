package org.lsposed.lsprivilege.plugin.host

import java.io.ByteArrayInputStream
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import kotlin.io.path.createTempDirectory
import kotlinx.coroutines.runBlocking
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
        assertEquals("PREPARING", runBlocking { store.database.resources().objectRow(prepared.ref.key)?.state })
        prepared.commit()
        assertTrue(store.recover(mapOf("resource:test" to setOf(prepared.ref))).failures.isEmpty())
        assertEquals("READY", runBlocking { store.database.resources().objectRow(prepared.ref.key)?.state })
        store.open(prepared.ref).use { assertContentEquals(bytes, it.readBytes()) }
    }

    @Test
    fun `referenced recovery preserves content facts when the object is missing or corrupt`() {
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
            assertTrue(recovery.failures.isNotEmpty())
            assertTrue(runBlocking { HostObjectStore(root).database.resources().objectRow(prepared.ref.key) != null })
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

        assertTrue(recovery.completedTransactions.isEmpty())
        assertTrue(recovery.failures.single().contains("artifact:second"))
        restarted.open(second.ref).use { assertContentEquals("second".encodeToByteArray(), it.readBytes()) }
        assertTrue(runBlocking { restarted.database.resources().objectRow(second.ref.key) != null })
    }

    @Test
    fun `same key with conflicting business facts preserves the original content`() {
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
        assertTrue(recovery.failures.isNotEmpty())
        restarted.open(prepared.ref).close()
        assertTrue(runBlocking { HostObjectStore(root).database.resources().objectRow(prepared.ref.key) != null })
    }

    @Test
    fun `recovery removes interrupted staging without running a producer`() {
        val root = createTempDirectory("host-object-recover-preparing")
        val store = HostObjectStore(root)
        val writer = store.begin("migration:test", 32)
        writer.write("partial".encodeToByteArray())

        HostObjectStore.resetForProcessRestartForTest(root)
        val recovery = HostObjectStore(root).recover(mapOf("migration:test" to emptySet()))
        assertEquals(1, recovery.reclaimedTransactions.size)
        assertTrue(recovery.completedTransactions.isEmpty())
        assertTrue(recovery.failures.isEmpty())
        writer.close()
    }

    @Test
    fun `coexisting store recovery leaves another runtime transaction untouched until terminal`() {
        val root = createTempDirectory("host-object-live-recovery")
        val producer = HostObjectStore(root)
        val observer = HostObjectStore(root)
        val writer = producer.begin("artifact:live", 32)
        writer.write("live-object".encodeToByteArray())

        val preparingRecovery = observer.recover(mapOf("artifact:live" to emptySet()))
        assertTrue(preparingRecovery.completedTransactions.isEmpty())
        assertTrue(preparingRecovery.reclaimedTransactions.isEmpty())
        assertTrue(preparingRecovery.failures.isEmpty())

        val prepared = writer.finish()
        writer.close()
        val readyRecovery = observer.recover(mapOf("artifact:live" to emptySet()))
        assertTrue(readyRecovery.completedTransactions.isEmpty())
        assertTrue(readyRecovery.reclaimedTransactions.isEmpty())
        assertTrue(readyRecovery.failures.isEmpty())

        prepared.commit()
        observer.open(prepared.ref).use {
            assertContentEquals("live-object".encodeToByteArray(), it.readBytes())
        }
    }

    @Test
    fun `PREPARING recovery removes an object moved before database completion`() {
        val root = createTempDirectory("host-object-recover-move-window")
        val store = HostObjectStore(root)
        val writer = store.begin("migration:move-window", 32)
        writer.write("partial".encodeToByteArray())
        val key = runBlocking { store.database.resources().objects().single().key }
        val transaction = key
        Files.move(
            root.resolve("staging/$transaction.part"),
            root.resolve("objects/$key.object"),
            StandardCopyOption.ATOMIC_MOVE,
        )

        HostObjectStore.resetForProcessRestartForTest(root)
        val recovery = HostObjectStore(root).recover(mapOf("migration:move-window" to emptySet()))
        assertEquals(listOf(transaction), recovery.reclaimedTransactions)
        assertFalse(Files.exists(root.resolve("objects/$key.object")))
        writer.close()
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
    fun `digest mismatch and byte limit leave no content row or staging file`() {
        val root = createTempDirectory("host-object-reject")
        val store = HostObjectStore(root)
        val wrongDigest = "0".repeat(64)
        assertFailsWith<IllegalArgumentException> {
            store.ingest("artifact:digest", ByteArrayInputStream("value".encodeToByteArray()), 32, wrongDigest)
        }
        assertFailsWith<IllegalArgumentException> {
            store.begin("artifact:limit", 2).use { it.write("too-long".encodeToByteArray()) }
        }
        assertTrue(runBlocking { store.database.resources().objects().isEmpty() })
        assertFalse(Files.list(root.resolve("staging")).use { it.findAny().isPresent })
    }
}
