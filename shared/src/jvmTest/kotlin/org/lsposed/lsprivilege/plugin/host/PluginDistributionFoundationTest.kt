package org.lsposed.lsprivilege.plugin.host

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertTrue
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSource
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveStager
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveStagingException
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveStagingFailureCode
import org.lsposed.lsprivilege.plugin.host.distribution.PluginInstallTransactionStore
import org.lsposed.lsprivilege.plugin.host.distribution.PluginProvenanceDiagnostic
import org.lsposed.lsprivilege.plugin.host.distribution.PluginProvenanceRecord
import org.lsposed.lsprivilege.plugin.host.distribution.PluginProvenanceStore

class PluginDistributionFoundationTest {
    @Test
    fun `stager reads source once and publishes a closed fixed archive`() {
        val root = createTempDirectory("plugin-archive-stage")
        val archive = dataPluginArchive(root.resolve("source.zip"), "dev.fixture.stage")
        val bytes = Files.readAllBytes(archive)
        val opens = AtomicInteger()
        val closes = AtomicInteger()

        val fixed = PluginArchiveStager(root).stage(
            byteSource(bytes, opens = opens, closes = closes),
            bytes.size.toLong(),
        )

        assertEquals(1, opens.get())
        assertEquals(1, closes.get())
        assertEquals(bytes.size.toLong(), fixed.length)
        assertEquals(sha256(bytes), fixed.sha256)
        assertContentEquals(bytes, Files.readAllBytes(fixed.path))
        assertTrue(Files.isRegularFile(fixed.path))
        fixed.close()
        assertTrue(Files.notExists(root.resolve("plugin-archive-staging").resolve(fixed.token)))
    }

    @Test
    fun `source failure digest mismatch and cancellation leave no installation facts`() {
        val cases = listOf<Pair<PluginArchiveStagingFailureCode, (ByteArray) -> PluginArchiveSource>>(
            PluginArchiveStagingFailureCode.SOURCE_READ to { bytes ->
                object : PluginArchiveSource {
                    override val fact = PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)
                    override val expectedLength: Long? = null
                    override val expectedSha256: String? = null
                    override fun openStream(): InputStream = object : InputStream() {
                        private var index = 0
                        override fun read(): Int {
                            if (index == bytes.size / 2) throw IOException("provider changed")
                            return if (index == bytes.size) -1 else bytes[index++].toInt() and 0xff
                        }
                    }
                }
            },
            PluginArchiveStagingFailureCode.DIGEST_MISMATCH to { bytes ->
                byteSource(bytes, expectedSha256 = "0".repeat(64))
            },
        )
        cases.forEach { (expectedCode, sourceFactory) ->
            val root = createTempDirectory("plugin-import-failure-$expectedCode")
            val archive = dataPluginArchive(root.resolve("source.zip"), "dev.fixture.failure")
            val manager = PluginManager(root, ANDROID_ARM64_HOST)
            val failure = assertFailsWith<PluginArchiveStagingException> {
                manager.installSource(sourceFactory(Files.readAllBytes(archive)))
            }
            assertEquals(expectedCode, failure.code)
            assertTrue(manager.inventory().packages.isEmpty())
            assertTrue(manager.selectionSnapshot().selections.isEmpty())
            assertTrue(Files.notExists(root.resolve("plugin-provenance")))
        }

        val cancelRoot = createTempDirectory("plugin-import-cancel")
        val archive = dataPluginArchive(cancelRoot.resolve("source.zip"), "dev.fixture.cancel")
        val bytes = Files.readAllBytes(archive)
        var checks = 0
        val canceled = assertFailsWith<PluginArchiveStagingException> {
            PluginManager(cancelRoot, ANDROID_ARM64_HOST).installSource(
                byteSource(bytes, oneByteReads = true),
                isCanceled = { ++checks > 4 },
            )
        }
        assertEquals(PluginArchiveStagingFailureCode.CANCELED, canceled.code)
        assertTrue(PluginInventoryScanner(cancelRoot).scan().packages.isEmpty())

        val lengthRoot = createTempDirectory("plugin-import-length")
        val lengthBytes = Files.readAllBytes(
            dataPluginArchive(lengthRoot.resolve("source.zip"), "dev.fixture.length"),
        )
        val mismatch = assertFailsWith<PluginArchiveStagingException> {
            PluginManager(lengthRoot, ANDROID_ARM64_HOST).installSource(
                byteSource(lengthBytes, expectedLength = lengthBytes.size.toLong() + 1),
            )
        }
        assertEquals(PluginArchiveStagingFailureCode.LENGTH_MISMATCH, mismatch.code)
        val limited = assertFailsWith<PluginArchiveStagingException> {
            PluginManager(lengthRoot, ANDROID_ARM64_HOST).installSource(
                byteSource(lengthBytes),
                maximumLength = lengthBytes.size.toLong() - 1,
            )
        }
        assertEquals(PluginArchiveStagingFailureCode.LENGTH_LIMIT, limited.code)
        assertTrue(PluginInventoryScanner(lengthRoot).scan().packages.isEmpty())
    }

    @Test
    fun `local import commits provenance without selecting and is idempotent for the same archive`() {
        val root = createTempDirectory("plugin-local-provenance")
        val archive = dataPluginArchive(root.resolve("local.zip"), "dev.fixture.local")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)

        val first = manager.installExternal(archive)
        val firstProvenance = assertIs<PluginProvenanceDiagnostic.Valid>(
            manager.refreshManagement().installations.single().provenance,
        ).record
        val second = manager.installExternal(archive)

        assertEquals(first.identity, second.identity)
        assertEquals(PluginArchiveSourceKind.LOCAL_USER, firstProvenance.source.kind)
        assertEquals(Files.size(archive), firstProvenance.archiveLength)
        assertEquals(sha256(Files.readAllBytes(archive)), firstProvenance.archiveSha256)
        assertEquals(
            firstProvenance,
            assertIs<PluginProvenanceDiagnostic.Valid>(
                manager.refreshManagement().installations.single().provenance,
            ).record,
        )
        assertTrue(manager.selectionSnapshot().selections.isEmpty())
        assertTrue(manager.selectionSnapshot().globallyEnabledInstallations.isEmpty())
        assertTrue(Files.list(root.resolve("plugin-archive-staging")).use { it.findAny().isEmpty })
    }

    @Test
    fun `same manifest requires a proven identical archive digest`() {
        val root = createTempDirectory("plugin-provenance-identity-conflict")
        val archive = dataPluginArchive(root.resolve("local.zip"), "dev.fixture.identity.digest")
        val repacked = root.resolve("repacked.zip")
        Files.copy(archive, repacked)
        Files.write(repacked, byteArrayOf(0x47), StandardOpenOption.APPEND)
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternal(archive)
        val originalProvenance = manager.refreshManagement().installations.single().provenance

        val validConflict = assertFailsWith<IllegalArgumentException> { manager.installExternal(repacked) }
        assertTrue(validConflict.message.orEmpty().contains("different archive digest"))
        assertEquals(originalProvenance, manager.refreshManagement().installations.single().provenance)

        Files.writeString(provenancePath(root, installed.identity), "{")
        val corruptConflict = assertFailsWith<IllegalStateException> { manager.installExternal(repacked) }
        assertTrue(corruptConflict.message.orEmpty().contains("corrupt provenance"))
        assertIs<PluginProvenanceDiagnostic.Corrupt>(
            manager.refreshManagement().installations.single().provenance,
        )

        manager.repair(PluginRepairCommand.ClearCorruptProvenance(installed.identity))
        val missingConflict = assertFailsWith<IllegalStateException> { manager.installExternal(repacked) }
        assertTrue(missingConflict.message.orEmpty().contains("unknown provenance"))
        assertIs<PluginProvenanceDiagnostic.Missing>(
            manager.refreshManagement().installations.single().provenance,
        )
        assertEquals(installed.identity, manager.inventory().packages.single().identity)
        assertTrue(manager.selectionSnapshot().selections.isEmpty())
        assertTrue(manager.refreshManagement().activations.isEmpty())
    }

    @Test
    fun `provenance corruption does not hide admitted installation`() {
        val root = createTempDirectory("plugin-provenance-corrupt")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternal(
            dataPluginArchive(root.resolve("local.zip"), "dev.fixture.provenance.corrupt"),
        )
        Files.writeString(provenancePath(root, installed.identity), "{")

        val snapshot = manager.refreshManagement()

        assertEquals(listOf(installed.identity), snapshot.installations.map { it.identity })
        val corrupt = assertIs<PluginProvenanceDiagnostic.Corrupt>(snapshot.installations.single().provenance)
        assertTrue(corrupt.reason.isNotBlank())
        assertEquals(false, corrupt.automaticUpdateEligible)
        assertEquals(installed.identity, manager.inventory().packages.single().identity)
    }

    @Test
    fun `provenance repair clears only the named corrupt record`() {
        val root = createTempDirectory("plugin-provenance-repair")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val corrupt = manager.installExternal(
            dataPluginArchive(root.resolve("corrupt.zip"), "dev.fixture.provenance.repair.corrupt"),
        )
        val valid = manager.installExternal(
            dataPluginArchive(root.resolve("valid.zip"), "dev.fixture.provenance.repair.valid"),
        )
        val validBefore = manager.refreshManagement().installations.single { it.identity == valid.identity }.provenance
        Files.writeString(provenancePath(root, corrupt.identity), "{")

        val repaired = manager.repair(PluginRepairCommand.ClearCorruptProvenance(corrupt.identity))

        assertTrue(repaired.changed)
        assertTrue(repaired.before.startsWith("corrupt:"))
        assertEquals("missing", repaired.after)
        val after = manager.refreshManagement().installations.associateBy { it.identity }
        assertIs<PluginProvenanceDiagnostic.Missing>(after.getValue(corrupt.identity).provenance)
        assertEquals(validBefore, after.getValue(valid.identity).provenance)
        assertEquals(setOf(corrupt.identity, valid.identity), manager.inventory().packages.map { it.identity }.toSet())
    }

    @Test
    fun `provenance commit failure rolls back new installation and selection authorities`() {
        val root = createTempDirectory("plugin-provenance-rollback")
        Files.writeString(root.resolve("plugin-provenance"), "not a directory")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)

        assertFailsWith<Exception> {
            manager.installExternal(
                dataPluginArchive(root.resolve("local.zip"), "dev.fixture.provenance.failure"),
            )
        }

        assertTrue(manager.inventory().packages.isEmpty())
        assertTrue(manager.selectionSnapshot().selections.isEmpty())
        manager.buildPluginSet().pluginSet.close()
        assertTrue(Files.list(root.resolve("plugin-install-transactions")).use { it.findAny().isEmpty })
    }

    @Test
    fun `startup recovery removes installation published without committed provenance`() {
        val root = createTempDirectory("plugin-install-recovery")
        val archive = dataPluginArchive(root.resolve("local.zip"), "dev.fixture.install.recovery")
        val installed = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(archive)
        val record = PluginProvenanceRecord(
            identity = installed.identity,
            source = PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER),
            archiveLength = Files.size(archive),
            archiveSha256 = sha256(Files.readAllBytes(archive)),
            installedAtEpochMillis = 1,
        )
        PluginInstallTransactionStore(root, PluginProvenanceStore(root)).begin(record)

        val built = PluginManager(root, ANDROID_ARM64_HOST).buildPluginSet()

        assertTrue(built.pluginSet.plugins.isEmpty())
        built.pluginSet.close()
        assertTrue(Files.notExists(installed.directory))
        assertTrue(Files.list(root.resolve("plugin-install-transactions")).use { it.findAny().isEmpty })
    }

    @Test
    fun `startup recovery discards an unpublished atomic ledger temporary and allows install`() {
        val root = createTempDirectory("plugin-install-partial-ledger")
        val transactionRoot = Files.createDirectories(root.resolve("plugin-install-transactions"))
        val temporary = transactionRoot.resolve(".${UUID.randomUUID()}.json.${UUID.randomUUID()}.tmp")
        Files.writeString(temporary, "{\"identity\":")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)

        val installed = manager.installExternal(
            dataPluginArchive(root.resolve("local.zip"), "dev.fixture.install.partial.ledger"),
        )

        assertEquals(installed.identity, manager.inventory().packages.single().identity)
        assertTrue(Files.notExists(temporary))
        assertTrue(Files.list(transactionRoot).use { it.findAny().isEmpty })
    }

    @Test
    fun `startup recovery preserves a committed pair and removes orphan provenance`() {
        val committedRoot = createTempDirectory("plugin-install-committed-recovery")
        val committedArchive = dataPluginArchive(
            committedRoot.resolve("local.zip"),
            "dev.fixture.install.committed",
        )
        val committed = PluginPackageInstaller(committedRoot, ANDROID_ARM64_HOST).install(committedArchive)
        val committedRecord = provenanceRecord(committedArchive, committed)
        val committedProvenance = PluginProvenanceStore(committedRoot)
        val committedTransactions = PluginInstallTransactionStore(committedRoot, committedProvenance)
        committedTransactions.begin(committedRecord)
        committedProvenance.write(committedRecord)

        PluginManager(committedRoot, ANDROID_ARM64_HOST).buildPluginSet().pluginSet.close()

        assertTrue(Files.isDirectory(committed.directory))
        assertEquals(
            committedRecord,
            assertIs<PluginProvenanceDiagnostic.Valid>(committedProvenance.read(committed.identity)).record,
        )
        assertTrue(Files.list(committedRoot.resolve("plugin-install-transactions")).use { it.findAny().isEmpty })

        val orphanRoot = createTempDirectory("plugin-install-orphan-provenance")
        val orphanArchive = dataPluginArchive(orphanRoot.resolve("local.zip"), "dev.fixture.install.orphan")
        val orphan = PluginPackageInstaller(orphanRoot, ANDROID_ARM64_HOST).install(orphanArchive)
        val orphanRecord = provenanceRecord(orphanArchive, orphan)
        val orphanProvenance = PluginProvenanceStore(orphanRoot)
        PluginInstallTransactionStore(orphanRoot, orphanProvenance).begin(orphanRecord)
        orphanProvenance.write(orphanRecord)
        deleteTree(orphan.directory)

        PluginManager(orphanRoot, ANDROID_ARM64_HOST).buildPluginSet().pluginSet.close()

        assertIs<PluginProvenanceDiagnostic.Missing>(orphanProvenance.read(orphan.identity))
        assertTrue(Files.list(orphanRoot.resolve("plugin-install-transactions")).use { it.findAny().isEmpty })
    }

    private fun byteSource(
        bytes: ByteArray,
        opens: AtomicInteger = AtomicInteger(),
        closes: AtomicInteger = AtomicInteger(),
        expectedLength: Long? = bytes.size.toLong(),
        expectedSha256: String? = sha256(bytes),
        oneByteReads: Boolean = false,
    ): PluginArchiveSource = object : PluginArchiveSource {
        override val fact = PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)
        override val expectedLength = expectedLength
        override val expectedSha256 = expectedSha256
        override fun openStream(): InputStream {
            opens.incrementAndGet()
            val delegate = ByteArrayInputStream(bytes)
            return object : InputStream() {
                override fun read(): Int = delegate.read()
                override fun read(target: ByteArray, offset: Int, length: Int): Int =
                    if (!oneByteReads) delegate.read(target, offset, length)
                    else if (length == 0) 0
                    else delegate.read(target, offset, 1)
                override fun close() {
                    closes.incrementAndGet()
                    delegate.close()
                }
            }
        }
    }

    private fun provenanceRecord(archive: Path, installed: InstalledPluginPackage): PluginProvenanceRecord =
        PluginProvenanceRecord(
            identity = installed.identity,
            source = PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER),
            archiveLength = Files.size(archive),
            archiveSha256 = sha256(Files.readAllBytes(archive)),
            installedAtEpochMillis = 1,
        )

    private fun provenancePath(root: Path, identity: PluginPackageIdentity): Path = root
        .resolve("plugin-provenance")
        .resolve(identity.coordinate.groupId)
        .resolve(identity.coordinate.pluginId)
        .resolve("${identity.directoryName}.json")

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes)
        .joinToString("") { "%02x".format(it) }
}
