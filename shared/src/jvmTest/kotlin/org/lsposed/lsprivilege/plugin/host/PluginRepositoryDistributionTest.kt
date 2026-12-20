package org.lsposed.lsprivilege.plugin.host

import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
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
import org.lsposed.lsprivilege.plugin.host.distribution.PluginProvenanceDiagnostic
import org.lsposed.lsprivilege.plugin.host.distribution.PluginProvenanceStore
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
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val archive = Files.readAllBytes(dataPluginArchive(root.resolve("repository.zip"), "repo.install", versionCode = 2))
        val identity = identity("repo.install", 2)
        val key = keyPair()
        manager.putRepositoryConfig(config("primary", key))
        val catalog = catalog("primary", 7, NOW - 1_000, NOW + DAY, identity, archive)
        val transport = MapTransport(
            mapOf(
                "https://repo.example/catalog.json" to catalog,
                "https://repo.example/catalog.json.sig" to signatureDocument("release", sign(key, catalog)),
                "https://repo.example/packages/repo.install.zip" to archive,
            ),
        )

        manager.refreshRepository("primary", transport)
        val before = manager.refreshManagement()
        assertEquals(PluginUpdateCandidateKind.NOT_INSTALLED, before.updateCandidates.single().kind)
        val automaticRejected = assertFailsWith<PluginRepositoryException> {
            manager.prepareRepositoryInstall(
                PluginRepositoryInstallRequest("primary", 7, identity, explicit = false, allowDowngrade = false),
            )
        }
        assertEquals(PluginRepositoryFailureCode.AUTOMATIC_DOWNLOAD_DISABLED, automaticRejected.code)
        val ticket = manager.prepareRepositoryInstall(
            PluginRepositoryInstallRequest("primary", 7, identity, explicit = true, allowDowngrade = false),
        )
        val duplicate = assertFailsWith<PluginRepositoryException> {
            manager.prepareRepositoryInstall(
                PluginRepositoryInstallRequest("primary", 7, identity, explicit = true, allowDowngrade = false),
            )
        }
        assertEquals(PluginRepositoryFailureCode.DOWNLOAD_OWNED, duplicate.code)
        val installed = manager.installRepository(ticket, transport)
        val replay = assertFailsWith<PluginRepositoryException> { manager.installRepository(ticket, transport) }
        assertEquals(PluginRepositoryFailureCode.CANDIDATE_STALE, replay.code)

        assertEquals(identity, installed.identity)
        assertTrue(manager.selectionSnapshot().selections.isEmpty())
        assertTrue(manager.selectionSnapshot().globallyEnabledInstallations.isEmpty())
        val after = manager.refreshManagement()
        val provenance = assertIs<PluginProvenanceDiagnostic.Valid>(after.installations.single().provenance).record
        assertEquals(PluginArchiveSourceKind.REPOSITORY, provenance.source.kind)
        assertEquals("primary", provenance.source.repositoryId)
        assertEquals(7, provenance.source.catalogGeneration)
        assertEquals("release", provenance.source.verifiedKeyId)
        assertEquals(sha256(archive), provenance.archiveSha256)
        assertEquals(PluginDownloadStatus.COMPLETED, after.downloads.single().status)
        assertEquals(1, after.updateDecisions.count { it.accepted })
        assertEquals(2, after.updateDecisions.count { !it.accepted })
        assertEquals(PluginUpdateCandidateKind.INSTALLED, after.updateCandidates.single().kind)

        manager.setUpdatePolicy(PluginUpdatePolicy(automaticDownload = true), expectedRevision = 0)
        val policySnapshot = manager.refreshManagement()
        assertTrue(policySnapshot.updatePolicy.automaticDownload)
        assertEquals("update-policy", policySnapshot.repositoryAudit.single().kind)
    }

    @Test
    fun `failed refresh keeps last verified catalog and reports stale failure`() {
        val root = createTempDirectory("plugin-repository-lkg")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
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
                        "https://repo.example/catalog.json" to invalid,
                        "https://repo.example/catalog.json.sig" to signatureDocument("release", sign(key, first)),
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
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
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
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        manager.putRepositoryConfig(config("unsigned", keyPair()).copy(pinnedKeys = emptyList()))
        assertIs<PluginRepositoryConfigDiagnostic.Invalid>(
            manager.refreshManagement().repositories.single().config,
        )
        val local = manager.installExternal(dataPluginArchive(root.resolve("local.zip"), "local.free"))
        assertEquals("local.free", local.identity.coordinate.pluginId)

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
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val current = manager.installExternal(dataPluginArchive(root.resolve("current.zip"), "repo.integrity", 2))
        val olderArchive = Files.readAllBytes(dataPluginArchive(root.resolve("older.zip"), "repo.integrity", 1))
        val older = identity("repo.integrity", 1)
        val key = keyPair()
        manager.putRepositoryConfig(config("primary", key))
        val raw = catalog("primary", 5, NOW - 1_000, NOW + DAY, older, olderArchive)
        manager.refreshRepository("primary", transport(raw, key, olderArchive))

        val downgrade = assertFailsWith<PluginRepositoryException> {
            manager.prepareRepositoryInstall(
                PluginRepositoryInstallRequest("primary", 5, older, explicit = true, allowDowngrade = false),
            )
        }
        assertEquals(PluginRepositoryFailureCode.DOWNGRADE_NOT_ALLOWED, downgrade.code)
        assertFalse(manager.refreshManagement().updateDecisions.single().accepted)

        val ticket = manager.prepareRepositoryInstall(
            PluginRepositoryInstallRequest("primary", 5, older, explicit = true, allowDowngrade = true),
        )
        val replaced = transport(raw, key, olderArchive + 0x42)
        val mismatch = assertFailsWith<PluginRepositoryException> { manager.installRepository(ticket, replaced) }
        assertEquals(PluginRepositoryFailureCode.PACKAGE_DIGEST_MISMATCH, mismatch.code)
        assertEquals(setOf(current.identity), manager.inventory().packages.map { it.identity }.toSet())
        assertNull(manager.selectionSnapshot().selections[current.identity.coordinate])
        assertEquals(PluginDownloadStatus.FAILED, manager.refreshManagement().downloads.last().status)
    }

    @Test
    fun `download cancellation removes staging and publishes no installation`() {
        val root = createTempDirectory("plugin-repository-cancel")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val archive = Files.readAllBytes(dataPluginArchive(root.resolve("cancel.zip"), "repo.cancel"))
        val candidate = identity("repo.cancel", 1)
        val key = keyPair()
        manager.putRepositoryConfig(config("primary", key))
        val raw = catalog("primary", 8, NOW - 1_000, NOW + DAY, candidate, archive)
        manager.refreshRepository("primary", transport(raw, key, archive))
        val ticket = manager.prepareRepositoryInstall(
            PluginRepositoryInstallRequest("primary", 8, candidate, explicit = true, allowDowngrade = false),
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

        assertTrue(manager.inventory().packages.isEmpty())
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
            val manager = PluginManager(root, ANDROID_ARM64_HOST)
            val current = manager.installExternal(dataPluginArchive(root.resolve("current.zip"), "repo.provenance", 1))
            val provenanceStore = PluginProvenanceStore(root)
            val currentRecord = assertIs<PluginProvenanceDiagnostic.Valid>(provenanceStore.read(current.identity)).record
            when (state) {
                "valid" -> provenanceStore.write(
                    currentRecord.copy(
                        source = PluginArchiveSourceFact(
                            PluginArchiveSourceKind.REPOSITORY,
                            repositoryId = "primary",
                            catalogGeneration = 1,
                            verifiedKeyId = "release",
                        ),
                    ),
                )
                "missing" -> provenanceStore.delete(current.identity)
                "corrupt" -> {
                    val path = root.resolve("plugin-provenance/dev.fixture/repo.provenance/${current.identity.directoryName}.json")
                    Files.writeString(path, "not-json")
                }
            }
            val archive = Files.readAllBytes(dataPluginArchive(root.resolve("candidate.zip"), "repo.provenance", 2))
            val candidate = identity("repo.provenance", 2)
            val key = keyPair()
            manager.putRepositoryConfig(config("primary", key))
            val raw = catalog("primary", 2, NOW - 1_000, NOW + DAY, candidate, archive)
            manager.refreshRepository("primary", transport(raw, key, archive))
            manager.setUpdatePolicy(PluginUpdatePolicy(automaticDownload = true), expectedRevision = 0)
            if (state == "valid") {
                manager.prepareRepositoryInstall(
                    PluginRepositoryInstallRequest("primary", 2, candidate, explicit = false, allowDowngrade = false),
                )
                assertTrue(manager.refreshManagement().updateDecisions.last().accepted)
            } else {
                val error = assertFailsWith<PluginRepositoryException> {
                    manager.prepareRepositoryInstall(
                        PluginRepositoryInstallRequest("primary", 2, candidate, explicit = false, allowDowngrade = false),
                    )
                }
                assertEquals(PluginRepositoryFailureCode.PROVENANCE_UNKNOWN, error.code)
                assertFalse(manager.refreshManagement().updateDecisions.last().accepted)
                manager.prepareRepositoryInstall(
                    PluginRepositoryInstallRequest("primary", 2, candidate, explicit = true, allowDowngrade = false),
                )
            }
            assertEquals(setOf(current.identity), manager.inventory().packages.map { it.identity }.toSet())
            assertTrue(manager.selectionSnapshot().selections.isEmpty())
        }
    }

    @Test
    fun `invalid Ed25519 config is rejected before transport`() {
        val root = createTempDirectory("plugin-repository-key-validation")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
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
        assertIs<PluginRepositoryConfigDiagnostic.Valid>(manager.putRepositoryConfig(config("valid", keyPair())))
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
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val archive = Files.readAllBytes(dataPluginArchive(root.resolve("failure.zip"), "repo.failure"))
        val candidate = identity("repo.failure", 1)
        val key = keyPair()
        manager.putRepositoryConfig(config("primary", key))
        val raw = catalog("primary", 9, NOW - 1_000, NOW + DAY, candidate, archive)
        manager.refreshRepository("primary", transport(raw, key, archive))
        val ticket = manager.prepareRepositoryInstall(
            PluginRepositoryInstallRequest("primary", 9, candidate, explicit = true, allowDowngrade = false),
        )
        val responseClosed = AtomicBoolean()
        val error = assertFailsWith<PluginRepositoryException> {
            manager.installRepository(ticket, MidStreamFailureTransport(archive, responseClosed))
        }
        assertEquals(PluginRepositoryFailureCode.TRANSPORT, error.code)
        assertTrue(responseClosed.get())
        assertTrue(manager.inventory().packages.isEmpty())
        assertTrue(manager.selectionSnapshot().selections.isEmpty())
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

    private fun identity(id: String, version: Long) = PluginPackageIdentity(
        PluginCoordinate("dev.fixture", id),
        version,
        TargetModel(PlatformModel.ANDROID, ArchitectureModel.ARM64, 31),
    )

    private fun catalog(
        repositoryId: String,
        generation: Long,
        issuedAt: Long,
        expiresAt: Long,
        identity: PluginPackageIdentity,
        archive: ByteArray,
    ): ByteArray = """
        {"schemaVersion":1,"repositoryId":"$repositoryId","generation":$generation,"issuedAtEpochMillis":$issuedAt,"expiresAtEpochMillis":$expiresAt,"entries":[{"identity":{"groupId":"${identity.coordinate.groupId}","pluginId":"${identity.coordinate.pluginId}","versionCode":${identity.versionCode},"platform":"${identity.target.platform.name}","architecture":"${identity.target.architecture.name}","minimumPlatformVersion":${identity.target.minimumPlatformVersion}},"archiveUrl":"https://repo.example/packages/${identity.coordinate.pluginId}.zip","archiveLength":${archive.size},"archiveSha256":"${sha256(archive)}","changelog":null}]}
    """.trimIndent().encodeToByteArray()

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
            "https://repo.example/catalog.json" to catalog,
            "https://repo.example/catalog.json.sig" to signatureDocument(keyId, sign(key, catalog)),
            "https://repo.example/packages/${catalogPluginId(catalog)}.zip" to archive,
        ),
    )

    private fun catalogPluginId(catalog: ByteArray): String = Regex("\\\"pluginId\\\":\\\"([^\\\"]+)\\\"")
        .find(catalog.decodeToString())!!.groupValues[1]

    private class MapTransport(private val responses: Map<String, ByteArray>) : PluginRepositoryTransport {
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

    private class BlockingSignatureTransport(
        private val catalog: ByteArray,
        private val signature: ByteArray,
        private val signatureReached: CountDownLatch,
        private val releaseSignature: CountDownLatch,
    ) : PluginRepositoryTransport {
        override fun open(request: PluginRepositoryHttpRequest): PluginRepositoryHttpResponse = when {
            request.url.endsWith("/catalog.json") -> ByteResponse(200, catalog)
            request.url.endsWith("/catalog.json.sig") -> {
                signatureReached.countDown()
                assertTrue(releaseSignature.await(5, TimeUnit.SECONDS))
                ByteResponse(200, signature)
            }
            else -> ByteResponse(404, ByteArray(0))
        }
    }

    private class CallbackSignatureTransport(
        private val catalog: ByteArray,
        private val signature: ByteArray,
        private val onSignature: () -> Unit,
    ) : PluginRepositoryTransport {
        override fun open(request: PluginRepositoryHttpRequest): PluginRepositoryHttpResponse = when {
            request.url.endsWith("/catalog.json") -> ByteResponse(200, catalog)
            request.url.endsWith("/catalog.json.sig") -> {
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
