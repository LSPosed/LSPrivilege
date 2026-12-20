package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef

class PluginManagementFoundationTest {
    @Test
    fun `fresh missing root is empty and persisted Registry is reused`() {
        val root = createTempDirectory("plugin-registry-empty")
        val registry = PluginRegistry(root)

        val rebuilt = registry.refresh()
        val reused = registry.refresh()

        assertTrue(rebuilt.records.isEmpty())
        assertEquals(PluginRegistryCacheCondition.REBUILT, rebuilt.cacheCondition)
        assertEquals(PluginRegistryCacheCondition.REUSED, reused.cacheCondition)
    }

    @Test
    fun `abnormal installation root is a catalog failure`() {
        val root = createTempDirectory("plugin-registry-abnormal-root")
        Files.writeString(root.resolve("plugins"), "not a directory")

        assertFailsWith<IllegalArgumentException> { PluginRegistry(root).refresh() }
    }

    @Test
    fun `symlink installation root is a catalog failure`() {
        val root = createTempDirectory("plugin-registry-symlink-root")
        val outside = createTempDirectory("plugin-registry-symlink-target")
        Files.createSymbolicLink(root.resolve("plugins"), outside)

        assertFailsWith<IllegalArgumentException> { PluginRegistry(root).refresh() }
    }

    @Test
    fun `unreadable installation root is not treated as empty`() {
        val root = createTempDirectory("plugin-registry-unreadable-root")
        val plugins = root.resolve("plugins")
        Files.createDirectory(plugins)
        Files.setPosixFilePermissions(plugins, PosixFilePermissions.fromString("---------"))
        try {
            assertFailsWith<IllegalStateException> { PluginRegistry(root).refresh() }
        } finally {
            Files.setPosixFilePermissions(plugins, PosixFilePermissions.fromString("rwx------"))
        }
    }

    @Test
    fun `manifest digest invalidates cache while payload changes still require runtime admission`() {
        val root = createTempDirectory("plugin-registry-digest")
        val payload = "catalog-payload".encodeToByteArray()
        val installed = installData(root, "dev.fixture.catalog", payload)
        val registry = PluginRegistry(root)

        assertEquals(PluginRegistryCacheCondition.REBUILT, registry.refresh().cacheCondition)
        assertEquals(PluginRegistryCacheCondition.REUSED, registry.refresh().cacheCondition)

        Files.write(installed.directory.resolve("payload.bin"), "changed".encodeToByteArray())
        assertEquals(PluginRegistryCacheCondition.REUSED, registry.refresh().cacheCondition)
        assertTrue(PluginInventoryScanner(root).scan().packages.isEmpty())
        assertEquals(1, PluginInventoryScanner(root).scan().invalid.size)

        Files.writeString(installed.directory.resolve("plugin.conf"), "broken manifest")
        val stale = registry.refresh()
        assertEquals(PluginRegistryCacheCondition.REBUILT, stale.cacheCondition)
        assertTrue(stale.valid.isEmpty())
        assertEquals(installed.directory.fileName.toString(), stale.invalid.single().relativeDirectory.substringAfterLast('/'))
        assertNotNull(stale.invalid.single().manifestDigest)
    }

    @Test
    fun `non regular manifest is invalid without fabricated identity`() {
        val root = createTempDirectory("plugin-registry-manifest-link")
        val version = root.resolve("plugins/example/backend/1-android-arm64")
        Files.createDirectories(version)
        val outside = root.resolve("outside.conf")
        Files.writeString(outside, "{}")
        Files.createSymbolicLink(version.resolve("plugin.conf"), outside)
        val directoryManifest = root.resolve("plugins/example/backend/2-android-arm64/plugin.conf")
        Files.createDirectories(directoryManifest)

        val snapshot = PluginRegistry(root).refresh()

        assertTrue(snapshot.valid.isEmpty())
        assertEquals(2, snapshot.invalid.size)
        snapshot.invalid.forEach { invalid ->
            assertNull(invalid.manifestDigest)
            assertTrue(invalid.diagnostic.contains("regular file"))
        }
    }

    @Test
    fun `corrupt cache rebuilds and cache persistence failure keeps scanned inventory`() {
        val root = createTempDirectory("plugin-registry-cache")
        val installed = installData(root, "dev.fixture.cache")
        val registry = PluginRegistry(root)
        registry.refresh()
        Files.writeString(root.resolve("plugin-registry.json"), "{")

        val rebuilt = registry.refresh()

        assertEquals(listOf(installed.identity), rebuilt.valid.map { it.identity })
        assertEquals(PluginRegistryCacheCondition.REBUILT, rebuilt.cacheCondition)

        Files.delete(root.resolve("plugin-registry.json"))
        Files.createDirectory(root.resolve("plugin-registry.json"))
        val notPersisted = registry.refresh()
        assertEquals(listOf(installed.identity), notPersisted.valid.map { it.identity })
        assertEquals(PluginRegistryCacheCondition.REBUILT_NOT_PERSISTED, notPersisted.cacheCondition)
        assertNotNull(notPersisted.persistenceDiagnostic)
    }

    @Test
    fun `Registry rebuild drops removed directories and includes additions`() {
        val root = createTempDirectory("plugin-registry-add-remove")
        val first = installData(root, "dev.fixture.first")
        val registry = PluginRegistry(root)
        assertEquals(listOf(first.identity), registry.refresh().valid.map { it.identity })
        val second = installData(root, "dev.fixture.second")

        val added = registry.refresh()
        deleteTree(first.directory)
        val removed = registry.refresh()

        assertEquals(PluginRegistryCacheCondition.REBUILT, added.cacheCondition)
        assertEquals(setOf(first.identity, second.identity), added.valid.map { it.identity }.toSet())
        assertEquals(PluginRegistryCacheCondition.REBUILT, removed.cacheCondition)
        assertEquals(listOf(second.identity), removed.valid.map { it.identity })
    }

    @Test
    fun `diagnostic selection read preserves facts while strict read fails closed`() {
        val root = createTempDirectory("plugin-selection-diagnostic")
        val installed = installData(root, "dev.fixture.selection")
        val store = PluginSelectionStore(root)
        store.write(selection(installed))
        val selectionPath = root.resolve("selections/dev.fixture/dev.fixture.selection.json")
        val selectionBytes = Files.readAllBytes(selectionPath)
        Files.delete(root.resolve("selections/enabled-installations.json"))

        val diagnostic = store.readDiagnostic()

        assertEquals(installed.identity, diagnostic.selections.getValue(installed.identity.coordinate).selected)
        assertIs<GlobalEnableDiagnostic.Missing>(diagnostic.globalEnable)
        assertContentEquals(selectionBytes, Files.readAllBytes(selectionPath))
        assertFailsWith<IllegalStateException> { store.readAll() }
        assertTrue(Files.notExists(root.resolve("selections/enabled-installations.json")))
    }

    @Test
    fun `corrupt global enable remains unchanged and strict execution read fails closed`() {
        val root = createTempDirectory("plugin-selection-corrupt-global")
        val installed = installData(root, "dev.fixture.corrupt.global")
        val store = PluginSelectionStore(root)
        store.write(selection(installed))
        val enabledPath = root.resolve("selections/enabled-installations.json")
        val corruptBytes = "{".encodeToByteArray()
        Files.write(enabledPath, corruptBytes)

        val diagnostic = store.readDiagnostic()
        val management = PluginManager(root, ANDROID_ARM64_HOST).managementSnapshot()

        assertIs<GlobalEnableDiagnostic.Corrupt>(diagnostic.globalEnable)
        assertNull(management.installations.single().globallyEnabled)
        assertContentEquals(corruptBytes, Files.readAllBytes(enabledPath))
        assertFailsWith<IllegalStateException> { store.readAll() }
        assertContentEquals(corruptBytes, Files.readAllBytes(enabledPath))
    }

    @Test
    fun `corrupt activation and dangling exact reference do not erase catalog or fall back`() {
        val root = createTempDirectory("plugin-management-dangling")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val v1 = manager.installExternal(dataPluginArchive(root.resolve("v1.zip"), "dev.fixture.dangling"))
        val v2 = manager.installExternal(dataPluginArchive(
            root.resolve("v2.zip"),
            "dev.fixture.dangling",
            versionCode = 2,
        ))
        PluginActivationStore(root).write(activation("domain-a", v1.identity))
        Files.createDirectories(root.resolve("plugin-activations"))
        Files.writeString(root.resolve("plugin-activations/domain-corrupt.json"), "{")
        deleteTree(v1.directory)

        val snapshot = manager.managementSnapshot()

        assertEquals(listOf(v2.identity), snapshot.registry.valid.map { it.identity })
        assertEquals(2, snapshot.activations.size)
        assertEquals(
            ActivationHealth.MISSING_INSTALLATION,
            snapshot.activations.single { it.hostDomainId == "domain-a" }.health,
        )
        assertEquals(
            ActivationHealth.CORRUPT_RECORD,
            snapshot.activations.single { it.storageKey == "domain-corrupt.json" }.health,
        )
        assertEquals(v2.identity, snapshot.selections.selections.getValue(v2.identity.coordinate).selected)
        assertEquals(
            ExactReferenceAvailability.PRESENT,
            snapshot.selectionStates.single().selectedAvailability,
        )
    }

    @Test
    fun `dangling and invalid selected identities remain explicit management facts`() {
        val missingRoot = createTempDirectory("plugin-management-missing-selection")
        val missing = installData(missingRoot, "dev.fixture.missing.selection")
        PluginSelectionStore(missingRoot).write(selection(missing))
        deleteTree(missing.directory)
        val missingSnapshot = PluginManager(missingRoot, ANDROID_ARM64_HOST).managementSnapshot()
        assertEquals(
            ExactReferenceAvailability.MISSING,
            missingSnapshot.selectionStates.single().selectedAvailability,
        )

        val invalidRoot = createTempDirectory("plugin-management-invalid-selection")
        val invalid = installData(invalidRoot, "dev.fixture.invalid.selection")
        PluginSelectionStore(invalidRoot).write(selection(invalid))
        Files.writeString(invalid.directory.resolve("plugin.conf"), "broken")
        val invalidSnapshot = PluginManager(invalidRoot, ANDROID_ARM64_HOST).managementSnapshot()
        assertEquals(
            ExactReferenceAvailability.INVALID_MANIFEST,
            invalidSnapshot.selectionStates.single().selectedAvailability,
        )
    }

    @Test
    fun `extension binding for another point is a management conflict`() {
        val root = createTempDirectory("plugin-management-wrong-point")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternal(dataPluginArchive(root.resolve("wrong-point.zip"), "dev.fixture.binding"))
        val (caller, otherPointContribution) = writeExtensionBindingManifest(installed)
        PluginActivationStore(root).write(
            activation("domain-point", installed.identity).copy(
                attack = caller,
                extensionSelections = listOf(
                    ExtensionBindingSelection(caller, "dev.fixture.binding.point-a", listOf(otherPointContribution)),
                ),
            ),
        )

        val activation = manager.managementSnapshot().activations.single()

        assertEquals(ActivationHealth.BINDING_CONFLICT, activation.health)
        assertEquals("dev.fixture.binding.point-a", activation.diagnostic)
    }

    @Test
    fun `operation implementation with another contract is a management conflict`() {
        val root = createTempDirectory("plugin-management-wrong-contract")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternal(dataPluginArchive(root.resolve("wrong-contract.zip"), "dev.fixture.operation"))
        val (caller, implementation) = writeOperationBindingManifest(installed)
        PluginActivationStore(root).write(
            activation("domain-operation", installed.identity).copy(
                attack = caller,
                operationSelections = listOf(
                    OperationBindingSelection(caller, "contract.wrong", implementation),
                ),
            ),
        )

        val activation = manager.managementSnapshot().activations.single()

        assertEquals(ActivationHealth.BINDING_CONFLICT, activation.health)
        assertEquals("contract.wrong", activation.diagnostic)
    }

    @Test
    fun `management snapshot holds one transaction boundary against activation write`() {
        val root = createTempDirectory("plugin-management-lock")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternal(dataPluginArchive(root.resolve("lock.zip"), "dev.fixture.lock"))
        val snapshotInsideLock = CountDownLatch(1)
        val releaseSnapshot = CountDownLatch(1)
        manager.afterRegistryRefreshForTest = {
            snapshotInsideLock.countDown()
            check(releaseSnapshot.await(5, TimeUnit.SECONDS))
        }
        val snapshotTask = FutureTask { manager.managementSnapshot() }
        Thread(snapshotTask, "management-snapshot").start()
        assertTrue(snapshotInsideLock.await(5, TimeUnit.SECONDS))

        val writeStarted = CountDownLatch(1)
        val writeTask = FutureTask {
            writeStarted.countDown()
            PluginActivationStore(root).write(activation("domain-a", installed.identity))
        }
        Thread(writeTask, "activation-write").start()
        assertTrue(writeStarted.await(5, TimeUnit.SECONDS))
        assertFalse(writeTask.isDone)
        releaseSnapshot.countDown()

        val before = snapshotTask.get(5, TimeUnit.SECONDS)
        writeTask.get(5, TimeUnit.SECONDS)
        manager.afterRegistryRefreshForTest = null
        val after = manager.managementSnapshot()

        assertTrue(before.activations.isEmpty())
        assertEquals(listOf("domain-a"), after.activations.mapNotNull { it.hostDomainId })
    }

    private fun installData(root: java.nio.file.Path, id: String, payload: ByteArray? = null) =
        PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(
            dataPluginArchive(root.resolve("$id.zip"), id, payload = payload),
        )

    private fun activation(domainId: String, identity: PluginPackageIdentity): PluginActivationRecord {
        val ref = ExactExtensionRef(identity.toApiIdentity(), "main", "lsprivilege.attack", "attack")
        return PluginActivationRecord(
            hostDomainId = domainId,
            executionDomain = ExecutionDomain.APP_UID,
            domainEnabledInstallations = setOf(identity),
            attack = ref,
            operationSelections = emptyList(),
            extensionSelections = emptyList(),
        )
    }

    private fun writeExtensionBindingManifest(
        installed: InstalledPluginPackage,
    ): Pair<ExactExtensionRef, ExactExtensionRef> {
        val pluginId = installed.identity.coordinate.pluginId
        val pointA = "$pluginId.point-a"
        val pointB = "$pluginId.point-b"
        writeCatalogManifest(
            installed,
            files = "[]",
            extensionPoints = """[{"id":"$pointA","interfaceClass":"fixture.PointA","cardinality":"ONE"},{"id":"$pointB","interfaceClass":"fixture.PointB","cardinality":"ONE"}]""",
            extensions = """[{"point":"$pointA","id":"caller","implementationClass":"fixture.Caller","properties":{}},{"point":"$pointB","id":"other","implementationClass":"fixture.Other","properties":{}}]""",
        )
        val plugin = installed.identity.toApiIdentity()
        return ExactExtensionRef(plugin, "main", pointA, "caller") to
            ExactExtensionRef(plugin, "main", pointB, "other")
    }

    private fun writeOperationBindingManifest(
        installed: InstalledPluginPackage,
    ): Pair<ExactExtensionRef, ExactExtensionRef> {
        val pluginId = installed.identity.coordinate.pluginId
        val callerPoint = "$pluginId.caller"
        val descriptor = installed.directory.resolve("META-INF/lsprivilege/operation-descriptors/contract.real.json")
        Files.createDirectories(descriptor.parent)
        val descriptorBytes = "{}".encodeToByteArray()
        Files.write(descriptor, descriptorBytes)
        writeCatalogManifest(
            installed,
            files = """[{"path":"META-INF/lsprivilege/operation-descriptors/contract.real.json","usage":"operation","sha256":"${sha256Hex(descriptorBytes)}"}]""",
            extensionPoints = """[{"id":"$callerPoint","interfaceClass":"fixture.CallerPoint","cardinality":"ONE"}]""",
            extensions = """[{"point":"$callerPoint","id":"caller","implementationClass":"fixture.Caller","properties":{}},{"point":"lsprivilege.operationSurface","id":"contract.real","properties":{"contractId":"contract.real","contributionClass":"fixture.RealContribution","dispatcherClass":"fixture.RealDispatcher","requestEncoderClass":"fixture.RealEncoder","descriptorResource":"META-INF/lsprivilege/operation-descriptors/contract.real.json"}}]""",
        )
        val plugin = installed.identity.toApiIdentity()
        return ExactExtensionRef(plugin, "main", callerPoint, "caller") to
            ExactExtensionRef(plugin, "main", "lsprivilege.operationSurface", "contract.real")
    }

    private fun writeCatalogManifest(
        installed: InstalledPluginPackage,
        files: String,
        extensionPoints: String,
        extensions: String,
    ) {
        val identity = installed.identity
        Files.writeString(
            installed.directory.resolve("plugin.conf"),
            """
                {"format":2,"apiVersion":2,"plugin":{"groupId":"${identity.coordinate.groupId}","pluginId":"${identity.coordinate.pluginId}","versionCode":${identity.versionCode},"versionName":"${identity.versionCode}"},"target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},"hostApi":{"major":2,"minMinor":0},"files":$files,"main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":[],"extensionPoints":$extensionPoints,"extensions":$extensions,"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
            """.trimIndent(),
        )
    }
}
