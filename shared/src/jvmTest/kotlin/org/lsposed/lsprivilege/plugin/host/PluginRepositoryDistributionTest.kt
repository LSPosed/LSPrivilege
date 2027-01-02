package org.lsposed.lsprivilege.plugin.host

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import java.io.ByteArrayOutputStream
import kotlinx.serialization.json.*
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity
import java.nio.file.Path
import java.net.URI
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import java.util.zip.ZipEntry
import org.lsposed.lsprivilege.plugin.host.distribution.*
import java.nio.file.Files
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.TargetModel
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.distribution.PluginDownloadStatus
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryCatalogCoordinator
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryCatalogStore
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfig
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfigDiagnostic
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfigStore
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryException
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryFailureCode
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryHttpRequest
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryHttpResponse
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryInstallRequest
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryPinnedKey
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryTransport
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdateCandidateKind
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdatePolicy
import org.lsposed.lsprivilege.plugin.host.distribution.sha256

class PluginRepositoryDistributionTest {
    @Test
    fun `signed repository install preserves selection and exact provenance`() {
        val root = createTempDirectory("plugin-repository-install")
        val manager = PluginManager(root)
        val archive = Files.readAllBytes(dataPluginArchive(root.resolve("repository.zip"), "repo.install", versionCode = 2, additionalFeature = true))
        val identity = identity("repo.install", 2)
        val key = keyPair()
        manager.putRepositoryConfig(config("primary", key))
        val catalog = catalog("primary", 7, NOW - 1_000, NOW + DAY, identity, archive)
        val transport = MapTransport(
            mapOf(
                "https://repo.example/repository-catalog.json" to catalog,
                "https://repo.example/repository-catalog.json.sig" to signatureDocument("release", sign(key, catalog)),
                "https://repo.example/packages/repo.install.zip" to archive,
            ),
        )

        manager.refreshRepository("primary", transport)
        val before = manager.refreshManagement()
        assertEquals(PluginUpdateCandidateKind.NOT_INSTALLED, before.updateCandidates.single { it.entry.identity == identity }.kind)
        assertEquals(setOf(archiveUrl(identity), archiveUrl(identity) + "?mirror=1"),
            before.updateCandidates.single { it.entry.identity == identity }.entry.locations)
        val automaticRejected = assertFailsWith<PluginRepositoryException> {
            manager.prepareRepositoryInstall(
                PluginRepositoryInstallRequest("primary", 7, identity, explicit = false, allowDowngrade = false, archiveUrl = archiveUrl(identity)),
            )
        }
        assertEquals(PluginRepositoryFailureCode.AUTOMATIC_DOWNLOAD_DISABLED, automaticRejected.code)
        val ticket = manager.prepareRepositoryInstall(
            PluginRepositoryInstallRequest("primary", 7, identity, explicit = true, allowDowngrade = false, archiveUrl = archiveUrl(identity)),
        )
        val duplicate = assertFailsWith<PluginRepositoryException> {
            manager.prepareRepositoryInstall(
                PluginRepositoryInstallRequest("primary", 7, identity, explicit = true, allowDowngrade = false, archiveUrl = archiveUrl(identity)),
            )
        }
        assertEquals(PluginRepositoryFailureCode.DOWNLOAD_OWNED, duplicate.code)
        val installed = manager.installRepository(ticket, transport)
        val replay = assertFailsWith<PluginRepositoryException> { manager.installRepository(ticket, transport) }
        assertEquals(PluginRepositoryFailureCode.CANDIDATE_STALE, replay.code)

        assertEquals(identity.installation, InstalledFeatureIdentity( installed.releases.single { it.identity == identity.installation.release }.identity))
        assertTrue(manager.refreshManagement().activations.isEmpty())
        assertEquals(before.standardFeatureManagement, manager.refreshManagement().standardFeatureManagement)
        val after = manager.refreshManagement()
        val provenance = after.standardDistributions.single()
        assertEquals(PluginArchiveSourceKind.REPOSITORY, requireNotNull(provenance.source).kind)
        assertEquals("primary", requireNotNull(provenance.source).repositoryId)
        assertEquals(7, requireNotNull(provenance.source).catalogGeneration)
        assertEquals("release", requireNotNull(provenance.source).verifiedKeyId)
        assertEquals(sha256(archive), provenance.archiveSha256)
        assertEquals(PluginDownloadStatus.COMPLETED, after.downloads.single().status)
        assertEquals(1, after.updateDecisions.count { it.accepted })
        assertEquals(2, after.updateDecisions.count { !it.accepted })
        assertEquals(PluginUpdateCandidateKind.INSTALLED, after.updateCandidates.single { it.entry.identity == identity }.kind)

        manager.setUpdatePolicy(PluginUpdatePolicy(automaticDownload = true), expectedRevision = 0)
        val policySnapshot = manager.refreshManagement()
        assertTrue(policySnapshot.updatePolicy.automaticDownload)
        assertEquals("update-policy", policySnapshot.repositoryAudit.single().kind)
        val sibling = InstalledFeatureIdentity( installed.releases.single { it.identity != identity.installation.release }.identity)
        manager.requestFeatureUninstall(identity.installation)
        manager.requestFeatureUninstall(sibling)
        val pending = assertIs<FeatureManagementDiagnostic.Valid>(manager.refreshManagement().standardFeatureManagement).state
        val badIdentity = identity.copy(descriptionSha256 = "0".repeat(64))
        val bad = catalog("primary", 8, NOW - 1_000, NOW + DAY, badIdentity, archive)
        manager.refreshRepository("primary", transport(bad, key, archive))
        val badTicket = manager.prepareRepositoryInstall(PluginRepositoryInstallRequest("primary", 8, badIdentity,
            explicit = true, allowDowngrade = false, archiveUrl = archiveUrl(identity)))
        assertFailsWith<IllegalArgumentException> { manager.installRepository(badTicket, transport(bad, key, archive)) }
        assertEquals(pending, assertIs<FeatureManagementDiagnostic.Valid>(manager.refreshManagement().standardFeatureManagement).state)
        val next = catalog("primary", 9, NOW - 1_000, NOW + DAY, identity, archive)
        manager.refreshRepository("primary", transport(next, key, archive))
        val restored = manager.prepareRepositoryInstall(PluginRepositoryInstallRequest("primary", 9, identity,
            explicit = true, allowDowngrade = false, archiveUrl = archiveUrl(identity)))
        manager.installRepository(restored, transport(next, key, archive))
        assertEquals(FeatureManagementState(emptySet(), setOf(sibling), pending.revision + 1),
            assertIs<FeatureManagementDiagnostic.Valid>(PluginManager(root).refreshManagement().standardFeatureManagement).state)

    }

    @Test
    fun `failed refresh keeps last verified catalog and reports stale failure`() {
        val root = createTempDirectory("plugin-repository-lkg")
        val manager = PluginManager(root)
        val archive = Files.readAllBytes(dataPluginArchive(root.resolve("repository.zip"), "repo.lkg"))
        val identity = identity("repo.lkg", 1)
        val key = keyPair()
        manager.putRepositoryConfig(config("primary", key))
        val first = catalog("primary", 3, NOW - 1_000, NOW + DAY, identity, archive)
        manager.refreshRepository("primary", transport(first, key, archive))

        val invalid = first.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() }
        val error = assertFailsWith<PluginRepositoryException> {
            manager.refreshRepository(
                "primary",
                MapTransport(
                    mapOf(
                        "https://repo.example/repository-catalog.json" to invalid,
                        "https://repo.example/repository-catalog.json.sig" to signatureDocument("release", sign(key, first)),
                    ),
                ),
            )
        }

        assertEquals(PluginRepositoryFailureCode.SIGNATURE_INVALID, error.code)
        val record = manager.refreshManagement().repositories.single()
        assertEquals(3, record.catalog?.generation)
        assertTrue(record.stale)
        assertEquals(PluginRepositoryFailureCode.SIGNATURE_INVALID, record.lastFailure?.code)
    }

    @Test
    fun `repository key rotation requires explicit overlap and removal rejects old key`() {
        val root = createTempDirectory("plugin-repository-rotation")
        val manager = PluginManager(root)
        val archive = Files.readAllBytes(dataPluginArchive(root.resolve("repository.zip"), "repo.rotation"))
        val identity = identity("repo.rotation", 1)
        val old = keyPair()
        val fresh = keyPair()
        val initial = assertIs<PluginRepositoryConfigDiagnostic.Valid>(manager.putRepositoryConfig(config("primary", old)))
        val generation1 = catalog("primary", 1, NOW - 1_000, NOW + DAY, identity, archive)
        manager.refreshRepository("primary", transport(generation1, old, archive))

        val overlap = config("primary", old).copy(
            pinnedKeys = listOf(pinned("old", old), pinned("new", fresh)),
        )
        manager.putRepositoryConfig(overlap, initial.revision)
        val generation2 = catalog("primary", 2, NOW - 1_000, NOW + DAY, identity, archive)
        assertEquals(2, manager.refreshRepository("primary", transport(generation2, fresh, archive, "new")).generation)

        val currentRevision = assertIs<PluginRepositoryConfigDiagnostic.Valid>(
            manager.refreshManagement().repositories.single().config,
        ).revision
        manager.putRepositoryConfig(overlap.copy(pinnedKeys = listOf(pinned("new", fresh))), currentRevision)
        val rollback = catalog("primary", 1, NOW - 1_000, NOW + DAY, identity, archive)
        val rollbackRejected = assertFailsWith<PluginRepositoryException> {
            manager.refreshRepository("primary", transport(rollback, fresh, archive, "new"))
        }
        assertEquals(PluginRepositoryFailureCode.CATALOG_GENERATION_ROLLBACK, rollbackRejected.code)
        val generation3 = catalog("primary", 3, NOW - 1_000, NOW + DAY, identity, archive)
        val rejected = assertFailsWith<PluginRepositoryException> {
            manager.refreshRepository("primary", transport(generation3, old, archive, "old"))
        }
        assertEquals(PluginRepositoryFailureCode.UNKNOWN_KEY, rejected.code)
    }

    @Test
    fun `no key and expired catalogs are invalid without restricting local import`() {
        val root = createTempDirectory("plugin-repository-invalid")
        val manager = PluginManager(root)
        assertIs<PluginRepositoryConfigDiagnostic.Invalid>(
            manager.putRepositoryConfig(config("unsigned", keyPair()).copy(pinnedKeys = emptyList())),
        )
        assertTrue(manager.repositorySnapshot().repositories.isEmpty())
        val local = manager.installDistribution(PathPluginArchiveSource(dataPluginArchive(root.resolve("local.zip"), "local.free"), PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
        assertEquals("local.free", local.releases.single().identity.id)

        val key = keyPair()
        manager.putRepositoryConfig(config("expired", key))
        val archive = Files.readAllBytes(dataPluginArchive(root.resolve("expired.zip"), "repo.expired"))
        val raw = catalog("expired", 1, NOW - DAY, NOW - 1, identity("repo.expired", 1), archive)
        val error = assertFailsWith<PluginRepositoryException> {
            manager.refreshRepository("expired", transport(raw, key, archive))
        }
        assertEquals(PluginRepositoryFailureCode.CATALOG_EXPIRED, error.code)
    }

    @Test
    fun `digest mismatch and downgrade rejection leave current installation unchanged`() {
        val root = createTempDirectory("plugin-repository-integrity")
        val manager = PluginManager(root)
        val current = manager.installDistribution(PathPluginArchiveSource(dataPluginArchive(root.resolve("current.zip"), "repo.integrity", 2), PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
        val olderArchive = Files.readAllBytes(dataPluginArchive(root.resolve("older.zip"), "repo.integrity", 1))
        val older = identity("repo.integrity", 1)
        val key = keyPair()
        manager.putRepositoryConfig(config("primary", key))
        val raw = catalog("primary", 5, NOW - 1_000, NOW + DAY, older, olderArchive)
        manager.refreshRepository("primary", transport(raw, key, olderArchive))

        val downgrade = assertFailsWith<PluginRepositoryException> {
            manager.prepareRepositoryInstall(
                PluginRepositoryInstallRequest("primary", 5, older, explicit = true, allowDowngrade = false, archiveUrl = archiveUrl(older)),
            )
        }
        assertEquals(PluginRepositoryFailureCode.DOWNGRADE_NOT_ALLOWED, downgrade.code)
        assertFalse(manager.refreshManagement().updateDecisions.single().accepted)

        val ticket = manager.prepareRepositoryInstall(
            PluginRepositoryInstallRequest("primary", 5, older, explicit = true, allowDowngrade = true, archiveUrl = archiveUrl(older)),
        )
        val replaced = transport(raw, key, olderArchive + 0x42)
        val mismatch = assertFailsWith<PluginRepositoryException> { manager.installRepository(ticket, replaced) }
        assertEquals(PluginRepositoryFailureCode.PACKAGE_DIGEST_MISMATCH, mismatch.code)
        assertEquals(setOf(current.archiveSha256), manager.distributionInventory().map { it.archiveSha256 }.toSet())
        assertTrue(manager.refreshManagement().activations.isEmpty())
        assertEquals(PluginDownloadStatus.FAILED, manager.refreshManagement().downloads.last().status)
    }

    @Test
    fun `repository candidates compare Long version codes independently of names and release coordinates`() {
        val root = createTempDirectory("plugin-repository-long-version")
        val manager = PluginManager(root)
        val id = "repo.long-version"
        val currentCode = 3_000_000_001L
        manager.installDistribution(PathPluginArchiveSource(dataPluginArchive(root.resolve("current.zip"), id,
            currentCode, versionName = "50.0", releaseVersion = "50.0"), PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
        val key = keyPair()
        manager.putRepositoryConfig(config("primary", key))
        listOf(
            Triple(currentCode - 1, "99.0", PluginUpdateCandidateKind.DOWNGRADE),
            Triple(currentCode, "0.2", PluginUpdateCandidateKind.SAME_VERSION),
            Triple(currentCode + 1, "0.1", PluginUpdateCandidateKind.UPDATE),
        ).forEachIndexed { index, (code, name, expected) ->
            val archive = Files.readAllBytes(dataPluginArchive(root.resolve("candidate-$index.zip"), id,
                code, versionName = name, releaseVersion = name))
            val candidate = identity(id, code)
            val generation = index + 1L
            val raw = catalog("primary", generation, NOW - 1_000, NOW + DAY, candidate, archive)
            manager.refreshRepository("primary", transport(raw, key, archive))
            val observed = manager.refreshManagement().updateCandidates.single()
            assertEquals(code, observed.entry.presentation.versionCode)
            assertEquals(name, observed.entry.presentation.versionName)
            assertEquals(expected, observed.kind)
            val request = PluginRepositoryInstallRequest("primary", generation, candidate,
                explicit = true, allowDowngrade = false, archiveUrl = archiveUrl(candidate))
            if (expected == PluginUpdateCandidateKind.DOWNGRADE) {
                assertEquals(PluginRepositoryFailureCode.DOWNGRADE_NOT_ALLOWED,
                    assertFailsWith<PluginRepositoryException> { manager.prepareRepositoryInstall(request) }.code)
            } else {
                val ticket = manager.prepareRepositoryInstall(request)
                assertTrue(manager.cancelRepositoryDownload(ticket.downloadId))
            }
        }
    }

    @Test
    fun `catalog presentation mismatch rejects valid content before publication or restoration`() {
        for (alreadyInstalled in listOf(false, true)) {
            val root = createTempDirectory("plugin-repository-presentation-$alreadyInstalled")
            val manager = PluginManager(root)
            val id = "repo.presentation"
            val localSource = PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)
            val current = manager.installDistribution(PathPluginArchiveSource(
                dataPluginArchive(root.resolve("current.zip"), id, 1), localSource))
            val currentIdentity = InstalledFeatureIdentity( current.releases.single().identity)
            manager.setFeatureGloballyEnabled(currentIdentity, true)
            val candidatePath = dataPluginArchive(root.resolve("candidate.zip"), id, 2)
            val archive = Files.readAllBytes(candidatePath)
            val candidate = identity(id, 2)
            if (alreadyInstalled) {
                manager.installDistribution(PathPluginArchiveSource(candidatePath, localSource))
                manager.requestFeatureUninstall(candidate.installation)
            }
            val key = keyPair()
            manager.putRepositoryConfig(config("primary", key))
            val valid = Json.parseToJsonElement(catalog("primary", 1, NOW - 1_000, NOW + DAY, candidate, archive)
                .decodeToString()).jsonObject
            val entries = valid.getValue("entries").jsonArray.map { element ->
                val entry = element.jsonObject
                JsonObject(entry + ("presentation" to JsonObject(entry.getValue("presentation").jsonObject +
                    ("author" to JsonPrimitive("Different signed author")))))
            }
            val mismatched = JsonObject(valid + ("entries" to JsonArray(entries))).toString().encodeToByteArray()
            candidates[sha256(mismatched)] = candidate
            manager.refreshRepository("primary", transport(mismatched, key, archive))
            val before = manager.refreshManagement()
            val inventoryBefore = manager.distributionInventory().map { it.archiveSha256 }
            assertEquals(currentIdentity, before.updateCandidates.single().currentIdentity)
            val ticket = manager.prepareRepositoryInstall(PluginRepositoryInstallRequest("primary", 1, candidate,
                explicit = true, allowDowngrade = false, archiveUrl = archiveUrl(candidate), replaceFrom = currentIdentity))

            val failure = assertFailsWith<IllegalArgumentException> {
                manager.installRepository(ticket, transport(mismatched, key, archive))
            }

            assertTrue(failure.message.orEmpty().contains("presentation differs"))
            assertEquals(inventoryBefore, manager.distributionInventory().map { it.archiveSha256 })
            val after = manager.refreshManagement()
            assertEquals(before.standardFeatureManagement, after.standardFeatureManagement)
            assertEquals(before.activations, after.activations)
            assertEquals(currentIdentity, after.updateCandidates.single().currentIdentity)
            assertEquals(PluginDownloadStatus.FAILED, after.downloads.single().status)
            assertTrue(Files.list(root.resolve("distribution-staging")).use { it.findAny().isEmpty })
        }
    }

    @Test
    fun `download cancellation removes staging and publishes no installation`() {
        val root = createTempDirectory("plugin-repository-cancel")
        val manager = PluginManager(root)
        val archive = Files.readAllBytes(dataPluginArchive(root.resolve("cancel.zip"), "repo.cancel"))
        val candidate = identity("repo.cancel", 1)
        val key = keyPair()
        manager.putRepositoryConfig(config("primary", key))
        val raw = catalog("primary", 8, NOW - 1_000, NOW + DAY, candidate, archive)
        manager.refreshRepository("primary", transport(raw, key, archive))
        val ticket = manager.prepareRepositoryInstall(
            PluginRepositoryInstallRequest("primary", 8, candidate, explicit = true, allowDowngrade = false, archiveUrl = archiveUrl(candidate)),
        )
        val firstRead = CountDownLatch(1)
        val responseClosed = CountDownLatch(1)
        val blocking = BlockingArchiveTransport(archive, firstRead, responseClosed)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val result = executor.submit<Throwable?> {
                runCatching { manager.installRepository(ticket, blocking) }.exceptionOrNull()
            }
            assertTrue(firstRead.await(5, TimeUnit.SECONDS))
            val replay = assertFailsWith<PluginRepositoryException> {
                manager.installRepository(ticket, blocking)
            }
            assertEquals(PluginRepositoryFailureCode.CANDIDATE_STALE, replay.code)
            assertTrue(manager.cancelRepositoryDownload(ticket.downloadId))
            val failure = result.get(5, TimeUnit.SECONDS)
            assertEquals(PluginRepositoryFailureCode.CANCELED, assertIs<PluginRepositoryException>(failure).code)
            assertTrue(responseClosed.await(5, TimeUnit.SECONDS))
        } finally {
            executor.shutdownNow()
        }

        assertTrue(manager.distributionInventory().isEmpty())
        assertEquals(PluginDownloadStatus.CANCELED, manager.refreshManagement().downloads.single().status)
        assertTrue(Files.list(root.resolve("plugin-archive-staging")).use { it.findAny().isEmpty })
    }

    @Test
    fun `catalog commit is atomic across generation key rotation and completion expiry`() {
        val root = createTempDirectory("plugin-repository-atomic")
        val configStore = PluginRepositoryConfigStore(root)
        val catalogStore = PluginRepositoryCatalogStore(root)
        val now = AtomicLong(NOW)
        val coordinator = PluginRepositoryCatalogCoordinator(configStore, catalogStore, now::get)
        val archive = Files.readAllBytes(dataPluginArchive(root.resolve("atomic.zip"), "repo.atomic"))
        val candidate = identity("repo.atomic", 1)
        val old = keyPair()
        val fresh = keyPair()
        val initial = assertIs<PluginRepositoryConfigDiagnostic.Valid>(configStore.put(config("primary", old)))
        val generation1 = catalog("primary", 1, NOW - 1_000, NOW + DAY, candidate, archive)
        coordinator.refresh("primary", transport(generation1, old, archive))

        val generation2 = catalog("primary", 2, NOW - 1_000, NOW + DAY, candidate, archive)
        val generation2Reached = CountDownLatch(1)
        val releaseGeneration2 = CountDownLatch(1)
        val executor = Executors.newSingleThreadExecutor()
        try {
            val generation2Result = executor.submit<Throwable?> {
                runCatching {
                    coordinator.refresh(
                        "primary",
                        BlockingSignatureTransport(
                            generation2,
                            signatureDocument("release", sign(old, generation2)),
                            generation2Reached,
                            releaseGeneration2,
                        ),
                    )
                }.exceptionOrNull()
            }
            assertTrue(generation2Reached.await(5, TimeUnit.SECONDS))
            val generation3 = catalog("primary", 3, NOW - 1_000, NOW + DAY, candidate, archive)
            assertEquals(3, coordinator.refresh("primary", transport(generation3, old, archive)).generation)
            releaseGeneration2.countDown()
            val rollback = assertIs<PluginRepositoryException>(generation2Result.get(5, TimeUnit.SECONDS))
            assertEquals(PluginRepositoryFailureCode.CATALOG_GENERATION_ROLLBACK, rollback.code)
            assertEquals(3, coordinator.currentCatalog("primary").generation)

            val overlap = config("primary", old).copy(
                pinnedKeys = listOf(pinned("old", old), pinned("new", fresh)),
            )
            val overlapDiagnostic = assertIs<PluginRepositoryConfigDiagnostic.Valid>(
                configStore.put(overlap, initial.revision),
            )
            val generation4 = catalog("primary", 4, NOW - 1_000, NOW + DAY, candidate, archive)
            coordinator.refresh("primary", transport(generation4, fresh, archive, "new"))

            val generation5 = catalog("primary", 5, NOW - 1_000, NOW + DAY, candidate, archive)
            val oldKeyReached = CountDownLatch(1)
            val releaseOldKey = CountDownLatch(1)
            val oldKeyResult = executor.submit<Throwable?> {
                runCatching {
                    coordinator.refresh(
                        "primary",
                        BlockingSignatureTransport(
                            generation5,
                            signatureDocument("old", sign(old, generation5)),
                            oldKeyReached,
                            releaseOldKey,
                        ),
                    )
                }.exceptionOrNull()
            }
            assertTrue(oldKeyReached.await(5, TimeUnit.SECONDS))
            configStore.put(overlap.copy(pinnedKeys = listOf(pinned("new", fresh))), overlapDiagnostic.revision)
            releaseOldKey.countDown()
            val changed = assertIs<PluginRepositoryException>(oldKeyResult.get(5, TimeUnit.SECONDS))
            assertEquals(PluginRepositoryFailureCode.CONFIG_CHANGED, changed.code)
            assertEquals(4, coordinator.currentCatalog("primary").generation)

            val expiring = catalog("primary", 6, NOW - 1_000, NOW + 10, candidate, archive)
            val expiryError = assertFailsWith<PluginRepositoryException> {
                coordinator.refresh(
                    "primary",
                    CallbackSignatureTransport(
                        expiring,
                        signatureDocument("new", sign(fresh, expiring)),
                    ) { now.set(NOW + 11) },
                )
            }
            assertEquals(PluginRepositoryFailureCode.CATALOG_EXPIRED, expiryError.code)
            assertEquals(4, coordinator.currentCatalog("primary").generation)
        } finally {
            releaseGeneration2.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun `automatic update requires repository provenance while explicit install remains available`() {
        listOf("valid", "missing", "corrupt").forEach { state ->
            val root = createTempDirectory("plugin-repository-provenance-$state")
            val manager = PluginManager(root)
            val current = manager.installDistribution(PathPluginArchiveSource(dataPluginArchive(root.resolve("current.zip"), "repo.provenance", 1), PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
            when (state) {
                "valid" -> {
                    val originPath = current.directory.resolve("origin.json")
                    val origin = kotlinx.serialization.json.Json.parseToJsonElement(Files.readString(originPath)) as kotlinx.serialization.json.JsonObject
                    val adjusted = kotlinx.serialization.json.JsonObject(origin + mapOf(
                        "sourceKind" to kotlinx.serialization.json.JsonPrimitive("REPOSITORY"),
                        "repositoryId" to kotlinx.serialization.json.JsonPrimitive("primary"),
                        "catalogGeneration" to kotlinx.serialization.json.JsonPrimitive(1),
                        "verifiedKeyId" to kotlinx.serialization.json.JsonPrimitive("release")))
                    Files.writeString(originPath, adjusted.toString())
                }
                "missing" -> Files.delete(current.directory.resolve("origin.json"))
                "corrupt" -> Files.writeString(current.directory.resolve("origin.json"), "not-json")
            }
            val origin = manager.distributionInventory().single().origin
            when (state) {
                "valid" -> assertIs<DistributionOriginDiagnostic.Valid>(origin)
                "missing" -> assertIs<DistributionOriginDiagnostic.Missing>(origin)
                "corrupt" -> assertIs<DistributionOriginDiagnostic.Corrupt>(origin)
            }
            val archive = Files.readAllBytes(dataPluginArchive(root.resolve("candidate.zip"), "repo.provenance", 2))
            val candidate = identity("repo.provenance", 2)
            val key = keyPair()
            manager.putRepositoryConfig(config("primary", key))
            val raw = catalog("primary", 2, NOW - 1_000, NOW + DAY, candidate, archive)
            manager.refreshRepository("primary", transport(raw, key, archive))
            manager.setUpdatePolicy(PluginUpdatePolicy(automaticDownload = true), expectedRevision = 0)
            if (state == "valid") {
                val managementBefore = manager.refreshManagement().standardFeatureManagement
                val replacementRejected = assertFailsWith<PluginRepositoryException> {
                    manager.prepareRepositoryInstall(PluginRepositoryInstallRequest("primary", 2, candidate,
                        explicit = false, allowDowngrade = false, archiveUrl = archiveUrl(candidate),
                        replaceFrom = InstalledFeatureIdentity( current.releases.single().identity)))
                }
                assertEquals(PluginRepositoryFailureCode.EXPLICIT_REPLACEMENT_REQUIRED, replacementRejected.code)
                assertEquals(managementBefore, manager.refreshManagement().standardFeatureManagement)
                manager.prepareRepositoryInstall(
                    PluginRepositoryInstallRequest("primary", 2, candidate, explicit = false, allowDowngrade = false, archiveUrl = archiveUrl(candidate)),
                )
                assertTrue(manager.refreshManagement().updateDecisions.last().accepted)
            } else {
                val error = assertFailsWith<PluginRepositoryException> {
                    manager.prepareRepositoryInstall(
                        PluginRepositoryInstallRequest("primary", 2, candidate, explicit = false, allowDowngrade = false, archiveUrl = archiveUrl(candidate)),
                    )
                }
                assertEquals(PluginRepositoryFailureCode.PROVENANCE_UNKNOWN, error.code)
                assertFalse(manager.refreshManagement().updateDecisions.last().accepted)
                manager.prepareRepositoryInstall(
                    PluginRepositoryInstallRequest("primary", 2, candidate, explicit = true, allowDowngrade = false, archiveUrl = archiveUrl(candidate)),
                )
            }
            assertEquals(setOf(current.archiveSha256), manager.distributionInventory().map { it.archiveSha256 }.toSet())
            assertTrue(manager.refreshManagement().activations.isEmpty())
        }
    }

    @Test
    fun `invalid Ed25519 config is rejected before transport`() {
        val root = createTempDirectory("plugin-repository-key-validation")
        val manager = PluginManager(root)
        val random = PluginRepositoryPinnedKey("random", Base64.getEncoder().encodeToString(ByteArray(32) { 7 }))
        assertIs<PluginRepositoryConfigDiagnostic.Invalid>(
            manager.putRepositoryConfig(config("random", keyPair()).copy(pinnedKeys = listOf(random))),
        )
        val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
        assertIs<PluginRepositoryConfigDiagnostic.Invalid>(
            manager.putRepositoryConfig(
                config("rsa", keyPair()).copy(
                    pinnedKeys = listOf(PluginRepositoryPinnedKey("rsa", Base64.getEncoder().encodeToString(rsa.public.encoded))),
                ),
            ),
        )
        val valid = config("valid", keyPair())
        val saved = assertIs<PluginRepositoryConfigDiagnostic.Valid>(manager.putRepositoryConfig(valid))
        val rejected = assertIs<PluginRepositoryConfigDiagnostic.Invalid>(
            manager.putRepositoryConfig(valid.copy(pinnedKeys = listOf(random)), saved.revision),
        )
        assertEquals(saved.revision, rejected.revision)
        assertEquals(saved, manager.repositorySnapshot().repositories.single().config)
        val calls = AtomicInteger()
        val error = assertFailsWith<PluginRepositoryException> {
            manager.refreshRepository("random", PluginRepositoryTransport {
                calls.incrementAndGet()
                ByteResponse(500, ByteArray(0))
            })
        }
        assertEquals(PluginRepositoryFailureCode.CONFIG_INVALID, error.code)
        assertEquals(0, calls.get())
    }

    @Test
    fun `mid stream failure is transport failure with zero install side effects`() {
        val root = createTempDirectory("plugin-repository-mid-stream")
        val manager = PluginManager(root)
        val archive = Files.readAllBytes(dataPluginArchive(root.resolve("failure.zip"), "repo.failure"))
        val candidate = identity("repo.failure", 1)
        val key = keyPair()
        manager.putRepositoryConfig(config("primary", key))
        val raw = catalog("primary", 9, NOW - 1_000, NOW + DAY, candidate, archive)
        manager.refreshRepository("primary", transport(raw, key, archive))
        val ticket = manager.prepareRepositoryInstall(
            PluginRepositoryInstallRequest("primary", 9, candidate, explicit = true, allowDowngrade = false, archiveUrl = archiveUrl(candidate)),
        )
        val responseClosed = AtomicBoolean()
        val error = assertFailsWith<PluginRepositoryException> {
            manager.installRepository(ticket, MidStreamFailureTransport(archive, responseClosed))
        }
        assertEquals(PluginRepositoryFailureCode.TRANSPORT, error.code)
        assertTrue(responseClosed.get())
        assertTrue(manager.distributionInventory().isEmpty())
        assertTrue(manager.refreshManagement().activations.isEmpty())
        assertEquals(PluginDownloadStatus.FAILED, manager.refreshManagement().downloads.single().status)
    }

    private fun config(repositoryId: String, key: KeyPair) = PluginRepositoryConfig(
        repositoryId = repositoryId,
        baseUrl = "https://repo.example",
        pinnedKeys = listOf(pinned("release", key)),
    )

    private fun pinned(id: String, key: KeyPair) = PluginRepositoryPinnedKey(
        id,
        Base64.getEncoder().encodeToString(key.public.encoded),
    )

    private val fixtures = mutableMapOf<Pair<String, Long>, RepositoryReleaseIdentity>()
    private val candidates = java.util.concurrent.ConcurrentHashMap<String, RepositoryReleaseIdentity>()
    private fun identity(id: String, version: Long): RepositoryReleaseIdentity = fixtures.getValue(id to version)
    private fun archiveUrl(identity: RepositoryReleaseIdentity) = "https://repo.example/packages/${identity.release.id}.zip"

    private fun dataPluginArchive(path: Path, id: String, versionCode: Long = 1, additionalFeature: Boolean = false,
        versionName: String = versionCode.toString(), releaseVersion: String = versionCode.toString()): Path {
        val original = requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip")).use { it.readBytes() }
        val entries = releaseDescriptions(original)
        val source = entries.single { (_, description) -> description.getValue("identity").jsonObject.getValue("id").jsonPrimitive.content == "diagnose" }.first
        var descriptor = byteArrayOf()
        fun releaseJar(artifact: String): ByteArray = ByteArrayOutputStream().also { outputBytes ->
            ZipOutputStream(outputBytes).use { output ->
                ZipInputStream(source.inputStream()).use { input ->
                    while (true) {
                        val entry = input.nextEntry ?: break
                        var bytes = input.readBytes()
                        if (entry.name == "META-INF/lsprivilege/plugin.conf") {
                            val originalDescription = Json.parseToJsonElement(bytes.decodeToString()).jsonObject
                            val release = JsonObject(originalDescription.getValue("identity").jsonObject + mapOf(
                                "authorPackage" to JsonPrimitive("dev.fixture.author"), "groupPackage" to JsonPrimitive("dev.fixture"),
                                "id" to JsonPrimitive(artifact), "versionCode" to JsonPrimitive(versionCode)))
                            val presentation = JsonObject(originalDescription.getValue("presentation").jsonObject + mapOf(
                                "versionCode" to JsonPrimitive(versionCode), "versionName" to JsonPrimitive(versionName)))
                            bytes = JsonObject(originalDescription + mapOf("identity" to release, "presentation" to presentation))
                                .toString().encodeToByteArray()
                            if (artifact == id) descriptor = bytes
                        }
                        output.putNextEntry(ZipEntry(entry.name)); output.write(bytes); output.closeEntry()
                    }
                }
            }
        }.toByteArray()
        ZipOutputStream(Files.newOutputStream(path)).use { output ->
            for (artifact in if (additionalFeature) listOf(id, "$id.extra") else listOf(id)) {
                val jar = releaseJar(artifact)
                val declaration = releaseDescriptions(ByteArrayOutputStream().also { carrier -> ZipOutputStream(carrier).use { one ->
                    one.putNextEntry(ZipEntry("plugin.jar")); one.write(jar); one.closeEntry()
                } }.toByteArray()).single().second.getValue("identity").jsonObject
                val contractHash = declaration.getValue("contractHash").jsonPrimitive.content
                output.putNextEntry(ZipEntry("dev/fixture/author/@group/dev/fixture/@plugin/$artifact/$versionCode/$contractHash/$artifact-android.jar"))
                output.write(jar); output.closeEntry()
            }
        }
        val release = pluginIdentityFromConf(Json.parseToJsonElement(descriptor.decodeToString()).jsonObject.getValue("identity").jsonObject, "repository fixture")
        fixtures[id to versionCode] = RepositoryReleaseIdentity(release, sha256(descriptor), sha256(Files.readAllBytes(path)))
        return path
    }

    private fun catalog(repositoryId: String, generation: Long, issuedAt: Long, expiresAt: Long,
        identity: RepositoryReleaseIdentity, archive: ByteArray): ByteArray {
        val entries = releaseDescriptions(archive).map { (_, description) ->
            val release = description.getValue("identity").jsonObject
            val releaseId = pluginIdentityFromConf(release, "catalog fixture")
            val hash = if (releaseId == identity.release) identity.descriptionSha256 else sha256(description.toString().encodeToByteArray())
            JsonObject(mapOf("identity" to release, "descriptionSha256" to JsonPrimitive(hash),
                "presentation" to description.getValue("presentation"),
                "archiveSha256" to JsonPrimitive(identity.archiveSha256), "archiveLength" to JsonPrimitive(archive.size),
                "locations" to JsonArray(listOf(JsonPrimitive(archiveUrl(identity)), JsonPrimitive(archiveUrl(identity) + "?mirror=1")))))
        }
        val raw = JsonObject(mapOf("schemaVersion" to JsonPrimitive(2), "repositoryId" to JsonPrimitive(repositoryId),
            "generation" to JsonPrimitive(generation), "issuedAtEpochMillis" to JsonPrimitive(issuedAt),
            "expiresAtEpochMillis" to JsonPrimitive(expiresAt), "entries" to JsonArray(entries))).toString().encodeToByteArray()
        candidates[sha256(raw)] = identity
        return raw
    }

    private fun releaseDescriptions(archive: ByteArray): List<Pair<ByteArray, JsonObject>> = buildList {
        ZipInputStream(archive.inputStream()).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (entry.isDirectory || !entry.name.endsWith(".jar")) continue
                val jar = zip.readBytes()
                ZipInputStream(jar.inputStream()).use { input ->
                    while (true) {
                        val nested = input.nextEntry ?: break
                        if (nested.name == "META-INF/lsprivilege/plugin.conf") {
                            add(jar to Json.parseToJsonElement(input.readBytes().decodeToString()).jsonObject)
                            break
                        }
                    }
                }
            }
        }
    }

    private fun signatureDocument(keyId: String, signature: ByteArray): ByteArray =
        """{"keyId":"$keyId","signature":"${Base64.getEncoder().encodeToString(signature)}"}""".encodeToByteArray()

    private fun sign(key: KeyPair, bytes: ByteArray): ByteArray = Signature.getInstance("Ed25519").run {
        initSign(key.private)
        update(bytes)
        sign()
    }

    private fun keyPair(): KeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

    private fun transport(
        catalog: ByteArray,
        key: KeyPair,
        archive: ByteArray,
        keyId: String = "release",
    ) = MapTransport(
        mapOf(
            "https://repo.example/repository-catalog.json" to catalog,
            "https://repo.example/repository-catalog.json.sig" to signatureDocument(keyId, sign(key, catalog)),
            archiveUrl(candidates.getValue(sha256(catalog))) to archive,
        ),
    )

    private inner class MapTransport(private val responses: Map<String, ByteArray>) : PluginRepositoryTransport {
        override fun open(request: PluginRepositoryHttpRequest): PluginRepositoryHttpResponse {
            val bytes = responses[request.url]
            return ByteResponse(if (bytes == null) 404 else 200, bytes ?: ByteArray(0))
        }
    }

    private class ByteResponse(
        override val statusCode: Int,
        private val bytes: ByteArray,
    ) : PluginRepositoryHttpResponse {
        override val contentLength: Long = bytes.size.toLong()
        override val body: InputStream = ByteArrayInputStream(bytes)
        override fun close() = body.close()
    }

    private inner class BlockingSignatureTransport(
        private val catalog: ByteArray,
        private val signature: ByteArray,
        private val signatureReached: CountDownLatch,
        private val releaseSignature: CountDownLatch,
    ) : PluginRepositoryTransport {
        override fun open(request: PluginRepositoryHttpRequest): PluginRepositoryHttpResponse = when {
            request.url.endsWith("/repository-catalog.json") -> ByteResponse(200, catalog)
            request.url.endsWith("/repository-catalog.json.sig") -> {
                signatureReached.countDown()
                assertTrue(releaseSignature.await(5, TimeUnit.SECONDS))
                ByteResponse(200, signature)
            }
            else -> ByteResponse(404, ByteArray(0))
        }
    }

    private inner class CallbackSignatureTransport(
        private val catalog: ByteArray,
        private val signature: ByteArray,
        private val onSignature: () -> Unit,
    ) : PluginRepositoryTransport {
        override fun open(request: PluginRepositoryHttpRequest): PluginRepositoryHttpResponse = when {
            request.url.endsWith("/repository-catalog.json") -> ByteResponse(200, catalog)
            request.url.endsWith("/repository-catalog.json.sig") -> {
                onSignature()
                ByteResponse(200, signature)
            }
            else -> ByteResponse(404, ByteArray(0))
        }
    }

    private class MidStreamFailureTransport(
        private val bytes: ByteArray,
        private val closed: AtomicBoolean,
    ) : PluginRepositoryTransport {
        override fun open(request: PluginRepositoryHttpRequest): PluginRepositoryHttpResponse =
            object : PluginRepositoryHttpResponse {
                override val statusCode = 200
                override val contentLength = bytes.size.toLong()
                override val body: InputStream = object : InputStream() {
                    private var first = true

                    override fun read(): Int {
                        val one = ByteArray(1)
                        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
                    }

                    override fun read(target: ByteArray, offset: Int, length: Int): Int {
                        if (!first) throw IOException("fixture connection reset")
                        first = false
                        val count = minOf(length, maxOf(1, bytes.size / 2))
                        bytes.copyInto(target, offset, 0, count)
                        return count
                    }
                }

                override fun close() {
                    closed.set(true)
                    body.close()
                }
            }
    }

    private class BlockingArchiveTransport(
        private val bytes: ByteArray,
        private val firstRead: CountDownLatch,
        private val responseClosed: CountDownLatch,
    ) : PluginRepositoryTransport {
        override fun open(request: PluginRepositoryHttpRequest): PluginRepositoryHttpResponse {
            val closed = AtomicBoolean()
            val registration = request.cancellation.invokeOnCancel {
                closed.set(true)
                responseClosed.countDown()
            }
            return object : PluginRepositoryHttpResponse {
            override val statusCode = 200
            override val contentLength = bytes.size.toLong()
            override val body: InputStream = object : InputStream() {
                private var offset = 0
                private var paused = false

                override fun read(): Int {
                    val one = ByteArray(1)
                    return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
                }

                override fun read(target: ByteArray, targetOffset: Int, length: Int): Int {
                    if (offset >= bytes.size) return -1
                    if (!paused) {
                        paused = true
                        val count = minOf(length, maxOf(1, bytes.size / 2))
                        bytes.copyInto(target, targetOffset, offset, offset + count)
                        offset += count
                        firstRead.countDown()
                        return count
                    }
                    while (!closed.get()) Thread.sleep(5)
                    throw IOException("response closed by cancellation")
                }
            }

                override fun close() {
                    if (closed.compareAndSet(false, true)) responseClosed.countDown()
                    registration.close()
                    body.close()
                }
            }
        }
    }

    private companion object {
        val NOW = System.currentTimeMillis()
        const val DAY = 24L * 60L * 60L * 1000L
    }
}
