package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.lsposed.lsprivilege.plugin.testkit.PluginPackageFixtures

class PluginStateAndRecoveryTest {
    @Test
    fun `installer rejects legacy manifest json instead of falling back`() {
        val root = createTempDirectory("plugin-host-legacy-manifest")
        val archive = root.resolve("legacy.glplugin.zip")
        ZipOutputStream(Files.newOutputStream(archive)).use { zip ->
            zip.putNextEntry(ZipEntry("manifest.json"))
            zip.write("{}".encodeToByteArray())
            zip.closeEntry()
        }

        val failure = assertFailsWith<IllegalArgumentException> {
            PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(archive)
        }

        assertTrue(failure.message.orEmpty().contains("plugin.conf"))
    }

    @Test
    fun `same pluginId under different groups retains separate install selection and disable state`() {
        val root = createTempDirectory("plugin-coordinate-collision")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val alpha = manager.installExternalSelected(dataPluginArchive(
            root.resolve("alpha.glplugin.zip"), "shared", groupId = "com.alpha",
        ))
        val beta = manager.installExternalSelected(dataPluginArchive(
            root.resolve("beta.glplugin.zip"), "shared", groupId = "com.beta",
        ))

        assertEquals(setOf("com.alpha", "com.beta"), setOf(alpha.identity.coordinate.groupId, beta.identity.coordinate.groupId))
        assertEquals(setOf(alpha.identity.coordinate, beta.identity.coordinate), manager.selectionSnapshot().selections.keys)
        assertEquals(2, PluginInventoryScanner(root).scan().packages.size)

        manager.setDisabled(setOf(alpha.identity.coordinate))
        val disabled = DisabledPluginsStore(root).read() as DisabledPluginsSnapshot.Available
        assertEquals(setOf(alpha.identity.coordinate), disabled.coordinates)
        manager.unselect(alpha.identity.coordinate)
        val loaded = manager.buildPluginSet()
        assertEquals(listOf(beta.identity.coordinate), loaded.pluginSet.plugins.map { it.installed.identity.coordinate })
        loaded.pluginSet.close()
    }

    @Test
    fun `corrupt update metadata is reported without overriding global enablement`() {
        val root = createTempDirectory("plugin-host-selection")
        val store = PluginSelectionStore(root)
        val a = installData(root, "dev.fixture.a")
        val b = installData(root, "dev.fixture.b")
        store.write(selection(a))
        store.write(selection(b))
        Files.createDirectories(root.resolve("selections/dev.fixture"))
        Files.writeString(root.resolve("selections/dev.fixture/dev.fixture.a.json"), "{")

        val snapshot = store.readAll()

        assertEquals(setOf(a.identity.coordinate), snapshot.corruptCoordinates)
        assertEquals(b.identity, snapshot.selections.getValue(b.identity.coordinate).selected)
        assertNull(snapshot.selections[a.identity.coordinate])
        assertEquals(setOf(a.identity, b.identity), snapshot.globallyEnabledInstallations)

        val result = PluginSetResolver(
            ANDROID_ARM64_HOST,
            InstalledDirectoryRetention(root.resolve("plugins")),
        ).build(
            PluginInventoryScanner(root).scan(),
            snapshot,
            DisabledPluginsSnapshot.Available(emptySet()),
        )
        assertEquals(
            listOf("dev.fixture.a", "dev.fixture.b"),
            result.pluginSet.plugins.map { it.installed.identity.coordinate.pluginId }.sorted(),
        )
        result.pluginSet.close()
    }

    @Test
    fun `unreadable disabled state forces an empty minimal PluginSet`() {
        val root = createTempDirectory("plugin-host-disabled")
        val installed = installData(root, "dev.fixture.external")
        PluginSelectionStore(root).write(selection(installed))
        Files.createDirectory(root.resolve("disabled-plugins.txt"))
        val disabled = DisabledPluginsStore(root).read()

        val result = PluginSetResolver(
            ANDROID_ARM64_HOST,
            InstalledDirectoryRetention(root.resolve("plugins")),
        ).build(
            PluginInventoryScanner(root).scan(),
            PluginSelectionStore(root).readAll(),
            disabled,
        )

        assertIs<DisabledPluginsSnapshot.FailSafe>(disabled)
        assertTrue(result.pluginSet.plugins.isEmpty())
        assertTrue(result.minimalHostReason != null)
        result.pluginSet.close()
    }

    @Test
    fun `explicit disabled repair keeps fail-safe until abnormal state is isolated`() {
        val root = createTempDirectory("plugin-host-disabled-repair")
        val installed = installData(root, "dev.fixture.repair")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        manager.select(installed.identity, PluginSelectionSource.EXTERNAL)
        Files.createDirectory(root.resolve("disabled-plugins.txt"))

        val minimal = manager.buildPluginSet()
        assertTrue(minimal.pluginSet.plugins.isEmpty())
        manager.markReady(minimal.pluginSet)
        minimal.pluginSet.close()
        manager.repairDisabled(emptySet())
        val repaired = manager.buildPluginSet()

        assertNull(repaired.minimalHostReason)
        assertEquals(listOf("dev.fixture.repair"), repaired.pluginSet.plugins.map { it.installed.identity.coordinate.pluginId })
        repaired.pluginSet.close()
    }

    @Test
    fun `dangling disabled state link is fail-safe rather than treated as missing`() {
        val root = createTempDirectory("plugin-host-disabled-link")
        Files.createSymbolicLink(root.resolve("disabled-plugins.txt"), root.resolve("missing-disabled-state"))

        assertIs<DisabledPluginsSnapshot.FailSafe>(DisabledPluginsStore(root).read())
    }

    @Test
    fun `bundled directory committed before selection is reconciled without overriding disabled`() {
        val root = createTempDirectory("plugin-host-builtin")
        val archive = PluginPackageFixtures.validPackageArchive().writeTo(root.resolve("builtin.glplugin.zip"))
        val installed = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(archive)
        val disabled = DisabledPluginsStore(root).also { it.replace(setOf(installed.identity.coordinate)) }

        val created = PluginSelectionStore(root).reconcileBundled(
            inventory = PluginInventoryScanner(root).scan(),
            bundledIdentities = setOf(installed.identity),
            compatibility = ANDROID_ARM64_HOST,
            disabled = disabled.read(),
        )

        assertEquals(installed.identity, created.single().selected)
        val result = PluginSetResolver(
            ANDROID_ARM64_HOST,
            InstalledDirectoryRetention(root.resolve("plugins")),
        ).build(
            PluginInventoryScanner(root).scan(),
            PluginSelectionStore(root).readAll(),
            disabled.read(),
        )
        assertTrue(result.pluginSet.plugins.isEmpty())
        assertEquals("plugin is disabled", result.unavailable[installed.identity.coordinate])
        result.pluginSet.close()
    }

    @Test
    fun `bundled reconciliation never selects an unrelated external directory`() {
        val root = createTempDirectory("plugin-host-builtin-scope")
        val bundled = installData(root, "dev.fixture.bundled")
        installData(root, "dev.fixture.external")

        val created = PluginSelectionStore(root).reconcileBundled(
            inventory = PluginInventoryScanner(root).scan(),
            bundledIdentities = setOf(bundled.identity),
            compatibility = ANDROID_ARM64_HOST,
            disabled = DisabledPluginsSnapshot.Available(emptySet()),
        )

        assertEquals(listOf(bundled.identity.coordinate), created.map { it.coordinate })
        assertEquals(setOf(bundled.identity.coordinate), PluginSelectionStore(root).readAll().selections.keys)
    }

    @Test
    fun `bundled install failure keeps earlier packages and retry reconciles both`() {
        val root = createTempDirectory("plugin-host-bundle-retry")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val existing = manager.installExternalSelected(
            dataPluginArchive(root.resolve("existing.glplugin.zip"), "dev.fixture.bundle.existing"),
        )
        val selectionsBefore = manager.selectionSnapshot()
        val firstArchive = dataPluginArchive(root.resolve("first.glplugin.zip"), "dev.fixture.bundle.first")
        val secondArchive = root.resolve("second.glplugin.zip").also { Files.writeString(it, "not a ZIP archive") }

        assertFailsWith<IllegalArgumentException> {
            manager.installBundled(listOf(firstArchive, secondArchive))
        }

        val firstInstalled = PluginDirectoryReader.read(
            root.resolve("plugins/dev.fixture/dev.fixture.bundle.first/1-android-arm64-31"),
        )
        assertTrue(Files.isRegularFile(firstInstalled.directory.resolve("plugin.conf")))
        assertEquals(selectionsBefore, manager.selectionSnapshot())
        assertEquals(2, PluginInventoryScanner(root).scan().packages.size)

        dataPluginArchive(secondArchive, "dev.fixture.bundle.second")
        val retry = manager.installBundled(listOf(firstArchive, secondArchive))

        assertEquals(
            setOf("dev.fixture.bundle.first", "dev.fixture.bundle.second"),
            retry.map { it.identity.coordinate.pluginId }.toSet(),
        )
        assertEquals(
            setOf("dev.fixture.bundle.existing", "dev.fixture.bundle.first", "dev.fixture.bundle.second"),
            PluginSelectionStore(root).readAll().selections.values
                .map { it.coordinate.pluginId }
                .toSet(),
        )
        val reconciled = PluginSelectionStore(root).readAll().selections
        listOf("dev.fixture.bundle.first", "dev.fixture.bundle.second").forEach { pluginId ->
            val selection = reconciled.values.single { it.coordinate.pluginId == pluginId }
            val installed = retry.single { it.identity.coordinate.pluginId == pluginId }
            assertEquals(PluginSelectionSource.BUNDLED, selection.source)
            assertEquals(installed.identity, selection.selected)
        }
        assertEquals(3, PluginInventoryScanner(root).scan().packages.size)
        assertTrue(manager.selectionSnapshot().selections[existing.identity.coordinate]?.selected == existing.identity)
    }

    @Test
    fun `same identity replacement waits until active PluginSet releases it`() {
        val root = createTempDirectory("plugin-host-retained-replacement")
        val payloadA = "old-payload".encodeToByteArray()
        val payloadB = "replacement-payload".encodeToByteArray()
        val archiveA = dataPluginArchive(
            root.resolve("same-a.glplugin.zip"),
            "dev.fixture.retained",
            payload = payloadA,
        )
        val archiveB = dataPluginArchive(
            root.resolve("same-b.glplugin.zip"),
            "dev.fixture.retained",
            mainMinimumPlatformVersion = 32,
            payload = payloadB,
        )
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installedA = manager.installExternalSelected(archiveA)
        val active = manager.buildPluginSet()
        val retainedA = active.pluginSet.plugins.single().installed
        val manifestBytesA = Files.readAllBytes(installedA.directory.resolve("plugin.conf"))
        val inventoryA = PluginInventoryScanner(root).scan()
        val installer = PluginPackageInstaller(
            root,
            ANDROID_ARM64_HOST,
            InstalledDirectoryRetention(root.resolve("plugins")),
        )

        val failure = assertFailsWith<IllegalArgumentException> { installer.install(archiveB) }

        assertTrue(failure.message.orEmpty().contains("retained by an active PluginSet"))
        assertEquals(manifestBytesA.toList(), Files.readAllBytes(installedA.directory.resolve("plugin.conf")).toList())
        assertEquals(payloadA.toList(), Files.readAllBytes(installedA.directory.resolve("payload.bin")).toList())
        assertEquals(retainedA.admitted.manifest, PluginDirectoryReader.read(installedA.directory).admitted.manifest)
        assertEquals(inventoryA, PluginInventoryScanner(root).scan())

        active.pluginSet.close()
        val installedB = installer.install(archiveB)

        assertEquals(installedA.identity, installedB.identity)
        assertEquals(32, installedB.admitted.manifest.main.target?.minimumPlatformVersion)
        assertEquals(payloadB.toList(), Files.readAllBytes(installedB.directory.resolve("payload.bin")).toList())
        assertEquals(1, PluginInventoryScanner(root).scan().packages.count { it.identity == installedB.identity })
    }

    @Test
    fun `interrupted startup produces one minimal Host then consumes stale marker`() {
        val root = createTempDirectory("plugin-host-startup")
        val installed = installData(root, "dev.fixture.startup")
        PluginSelectionStore(root).write(selection(installed))
        val interrupted = PluginManager(root, ANDROID_ARM64_HOST).buildPluginSet()
        assertNull(interrupted.minimalHostReason)
        interrupted.pluginSet.close()

        val afterCrash = PluginManager(root, ANDROID_ARM64_HOST).buildPluginSet()
        assertTrue(afterCrash.pluginSet.plugins.isEmpty())
        assertTrue(afterCrash.minimalHostReason != null)
        afterCrash.pluginSet.close()

        val recovered = PluginManager(root, ANDROID_ARM64_HOST).buildPluginSet()
        assertNull(recovered.minimalHostReason)
        assertEquals(installed.identity, recovered.pluginSet.plugins.single().installed.identity)
        assertNull(PluginManager(root, ANDROID_ARM64_HOST).selectionSnapshot().selections
            .getValue(installed.identity.coordinate).lastKnownGood)
        recovered.pluginSet.close()
    }

    @Test
    fun `controlled activation failure clears only its attempt without changing selection or LKG`() {
        val root = createTempDirectory("plugin-host-controlled-startup-failure")
        val installed = installData(root, "dev.fixture.controlled")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        manager.select(installed.identity, PluginSelectionSource.EXTERNAL)

        val failedAttempt = manager.buildPluginSet()
        assertNull(failedAttempt.minimalHostReason)
        // Android activation restore/open failures call this after closing their runtime owners.
        failedAttempt.pluginSet.close()
        manager.markStartupFailed(failedAttempt.pluginSet)

        val repaired = manager.buildPluginSet()
        assertNull(repaired.minimalHostReason)
        assertEquals(installed.identity, repaired.pluginSet.plugins.single().installed.identity)
        val selection = manager.selectionSnapshot().selections.getValue(installed.identity.coordinate)
        assertEquals(installed.identity, selection.selected)
        assertNull(selection.lastKnownGood)
        manager.markReady(repaired.pluginSet)
        assertEquals(installed.identity, manager.selectionSnapshot().selections
            .getValue(installed.identity.coordinate).lastKnownGood)
        repaired.pluginSet.close()
    }

    @Test
    fun `late controlled failure cannot clear a newer startup marker`() {
        val root = createTempDirectory("plugin-host-attempt-identity")
        val installed = installData(root, "dev.fixture.attempt")
        PluginSelectionStore(root).write(selection(installed))
        val firstManager = PluginManager(root, ANDROID_ARM64_HOST)
        val firstAttempt = firstManager.buildPluginSet()

        val secondManager = PluginManager(root, ANDROID_ARM64_HOST)
        val safeMinimal = secondManager.buildPluginSet()
        assertTrue(safeMinimal.minimalHostReason != null)
        safeMinimal.pluginSet.close()
        val newerAttempt = secondManager.buildPluginSet()
        assertNull(newerAttempt.minimalHostReason)

        firstAttempt.pluginSet.close()
        firstManager.markStartupFailed(firstAttempt.pluginSet)

        val afterNewerAttempt = secondManager.buildPluginSet()
        assertTrue(afterNewerAttempt.minimalHostReason != null)
        afterNewerAttempt.pluginSet.close()
        val recovered = secondManager.buildPluginSet()
        assertNull(recovered.minimalHostReason)
        recovered.pluginSet.close()
        newerAttempt.pluginSet.close()
    }

    @Test
    fun `rollback is explicit and only selects an intact last-known-good payload`() {
        val root = createTempDirectory("plugin-host-rollback")
        val v1 = installData(root, "dev.fixture.rollback")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        manager.select(v1.identity, PluginSelectionSource.EXTERNAL)
        val first = manager.buildPluginSet()
        manager.markReady(first.pluginSet)
        first.pluginSet.close()
        val v2 = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(
            dataPluginArchive(
                root.resolve("rollback-v2.glplugin.zip"),
                "dev.fixture.rollback",
                versionCode = 2,
            ),
        )
        manager.select(v2.identity, PluginSelectionSource.EXTERNAL)

        val rolledBack = manager.rollbackToLastKnownGood(v2.identity.coordinate)

        assertEquals(v1.identity, rolledBack.identity)
        assertEquals(v1.identity, manager.selectionSnapshot().selections.getValue(v1.identity.coordinate).selected)
    }

    @Test
    fun `markReady never overwrites a newer selection and missing payload never auto-rolls back`() {
        val root = createTempDirectory("plugin-host-ready-race")
        val v1 = installData(root, "dev.fixture.ready")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        manager.select(v1.identity, PluginSelectionSource.EXTERNAL)
        val v1Set = manager.buildPluginSet()
        assertNull(manager.selectionSnapshot().selections.getValue(v1.identity.coordinate).lastKnownGood)
        val v2 = PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(
            dataPluginArchive(root.resolve("ready-v2.glplugin.zip"), v1.identity.coordinate.pluginId, versionCode = 2),
        )
        manager.select(v2.identity, PluginSelectionSource.EXTERNAL)

        manager.markReady(v1Set.pluginSet)

        val afterReady = manager.selectionSnapshot().selections.getValue(v1.identity.coordinate)
        assertEquals(v2.identity, afterReady.selected)
        assertNull(afterReady.lastKnownGood)
        v1Set.pluginSet.close()

        manager.select(v1.identity, PluginSelectionSource.EXTERNAL)
        val readyV1Set = manager.buildPluginSet()
        manager.markReady(readyV1Set.pluginSet)
        readyV1Set.pluginSet.close()
        manager.select(v2.identity, PluginSelectionSource.EXTERNAL)
        Files.writeString(v2.directory.resolve("plugin.conf"), "damaged")
        val unavailable = manager.buildPluginSet()
        assertTrue(v1.identity.coordinate in unavailable.unavailable)
        val failedSelection = manager.selectionSnapshot().selections.getValue(v1.identity.coordinate)
        assertEquals(v2.identity, failedSelection.selected)
        assertEquals(v1.identity, failedSelection.lastKnownGood)
        unavailable.pluginSet.close()

        Files.writeString(v1.directory.resolve("plugin.conf"), "damaged")
        assertFailsWith<IllegalArgumentException> { manager.rollbackToLastKnownGood(v1.identity.coordinate) }
    }

    @Test
    fun `deferred uninstall marker survives manager restart`() {
        val root = createTempDirectory("plugin-host-deferred-delete")
        val installed = installData(root, "dev.fixture.deferred")
        val firstRetention = InstalledDirectoryRetention(root.resolve("plugins"))
        val store = PluginSelectionStore(root).also { it.write(selection(installed)) }
        val active = PluginSetResolver(ANDROID_ARM64_HOST, firstRetention).build(
            PluginInventoryScanner(root).scan(),
            store.readAll(),
            DisabledPluginsSnapshot.Available(emptySet()),
        )
        assertTrue(!firstRetention.requestDeletion(installed.directory, installed.identity))

        InstalledDirectoryRetention.resetForProcessRestartForTest(root.resolve("plugins"))
        val restarted = InstalledDirectoryRetention(root.resolve("plugins"))
        assertTrue(restarted.recoverPendingDeletions().isEmpty())
        assertTrue(Files.notExists(installed.directory))
        active.pluginSet.close()
    }

    @Test
    fun `failed deferred cleanup keeps marker for a later retry`() {
        val root = createTempDirectory("plugin-host-deferred-retry")
        val installed = installData(root, "dev.fixture.retry")
        val retention = InstalledDirectoryRetention(root.resolve("plugins"))
        val store = PluginSelectionStore(root).also { it.write(selection(installed)) }
        val active = PluginSetResolver(ANDROID_ARM64_HOST, retention).build(
            PluginInventoryScanner(root).scan(),
            store.readAll(),
            DisabledPluginsSnapshot.Available(emptySet()),
        )
        assertTrue(!retention.requestDeletion(installed.directory, installed.identity))
        val markerRoot = root.resolve("pending-deletions")
        Files.setPosixFilePermissions(markerRoot, PosixFilePermissions.fromString("r-x------"))

        assertFailsWith<Exception> { active.pluginSet.close() }
        assertTrue(Files.list(markerRoot).use { paths -> paths.anyMatch { it.fileName.toString().endsWith(".pending") } })

        Files.setPosixFilePermissions(markerRoot, PosixFilePermissions.fromString("rwx------"))
        InstalledDirectoryRetention.resetForProcessRestartForTest(root.resolve("plugins"))
        val restarted = InstalledDirectoryRetention(root.resolve("plugins"))
        assertTrue(restarted.recoverPendingDeletions().isEmpty())
        assertTrue(Files.notExists(installed.directory))
    }

    @Test
    fun `restart revalidates tombstone identity before deletion`() {
        val root = createTempDirectory("plugin-host-tombstone-identity")
        val installed = installData(root, "dev.fixture.tombstone")
        val retention = InstalledDirectoryRetention(root.resolve("plugins"))
        val retained = retention.retain(listOf(installed.directory))
        assertTrue(!retention.requestDeletion(installed.directory, installed.identity))

        val marker = Files.list(root.resolve("pending-deletions")).use { paths ->
            paths.filter { it.fileName.toString().endsWith(".pending") }.toList().single()
        }
        val tombstone = marker.resolveSibling(marker.fileName.toString().removeSuffix(".pending") + ".payload")
        Files.move(installed.directory, tombstone)
        Files.writeString(tombstone.resolve("plugin.conf"), "damaged")

        InstalledDirectoryRetention.resetForProcessRestartForTest(root.resolve("plugins"))
        val failures = InstalledDirectoryRetention(root.resolve("plugins")).recoverPendingDeletions()
        assertEquals(1, failures.size)
        assertTrue(Files.isDirectory(tombstone))
        assertTrue(Files.isRegularFile(marker))
        assertFailsWith<IllegalArgumentException> { retained.close() }
    }

    @Test
    fun `restart deletes an exact tombstone left after atomic move`() {
        val root = createTempDirectory("plugin-host-tombstone-retry")
        val installed = installData(root, "dev.fixture.tombstone.retry")
        val retention = InstalledDirectoryRetention(root.resolve("plugins"))
        val retained = retention.retain(listOf(installed.directory))
        assertTrue(!retention.requestDeletion(installed.directory, installed.identity))

        val marker = Files.list(root.resolve("pending-deletions")).use { paths ->
            paths.filter { it.fileName.toString().endsWith(".pending") }.toList().single()
        }
        val tombstone = marker.resolveSibling(marker.fileName.toString().removeSuffix(".pending") + ".payload")
        Files.move(installed.directory, tombstone)

        InstalledDirectoryRetention.resetForProcessRestartForTest(root.resolve("plugins"))
        assertTrue(InstalledDirectoryRetention(root.resolve("plugins")).recoverPendingDeletions().isEmpty())
        assertTrue(Files.notExists(tombstone))
        assertTrue(Files.notExists(marker))
        retained.close()
    }

    @Test
    fun `install and inventory build serialize across replacement backup`() {
        val root = createTempDirectory("plugin-host-replacement-race")
        val archiveA = dataPluginArchive(root.resolve("a.glplugin.zip"), "dev.fixture.race")
        val archiveB = dataPluginArchive(
            root.resolve("b.glplugin.zip"),
            "dev.fixture.race",
            mainMinimumPlatformVersion = 32,
        )
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installedA = manager.installExternalSelected(archiveA)
        val oldSet = manager.buildPluginSet()
        manager.markReady(oldSet.pluginSet)
        val oldManifest = oldSet.pluginSet.plugins.single().installed.admitted.manifest
        oldSet.pluginSet.close()

        val backupMoved = CountDownLatch(1)
        val allowPublish = CountDownLatch(1)
        val installer = PluginPackageInstaller(
            root,
            ANDROID_ARM64_HOST,
            InstalledDirectoryRetention(root.resolve("plugins")),
        )
        installer.beforeReplacementPublishForTest = {
            backupMoved.countDown()
            check(allowPublish.await(5, TimeUnit.SECONDS))
        }
        val install = FutureTask { installer.install(archiveB) }
        Thread(install, "plugin-coordinate-install").start()
        assertTrue(backupMoved.await(5, TimeUnit.SECONDS))

        val buildStarted = CountDownLatch(1)
        val build = FutureTask {
            buildStarted.countDown()
            manager.buildPluginSet()
        }
        Thread(build, "plugin-set-build").start()
        assertTrue(buildStarted.await(5, TimeUnit.SECONDS))
        assertFalse(build.isDone)
        allowPublish.countDown()

        val installedB = install.get(5, TimeUnit.SECONDS)
        val newSet = build.get(5, TimeUnit.SECONDS)
        assertEquals(installedA.identity, installedB.identity)
        assertEquals(oldManifest, installedA.admitted.manifest)
        assertNull(oldManifest.main.target?.minimumPlatformVersion)
        assertEquals(
            32,
            newSet.pluginSet.plugins.single().installed.admitted.manifest.main.target?.minimumPlatformVersion,
        )
        assertEquals(installedB.admitted.manifest, newSet.pluginSet.plugins.single().installed.admitted.manifest)
        assertTrue(Files.isRegularFile(installedB.directory.resolve("plugin.conf")))
        newSet.pluginSet.close()
    }

    @Test
    fun `replacement failure restores A and next install recovers a crash backup`() {
        val root = createTempDirectory("plugin-host-replacement-recovery")
        val archiveA = dataPluginArchive(root.resolve("recovery-a.glplugin.zip"), "dev.fixture.recovery")
        val archiveB = dataPluginArchive(
            root.resolve("recovery-b.glplugin.zip"),
            "dev.fixture.recovery",
            mainMinimumPlatformVersion = 32,
        )
        val installer = PluginPackageInstaller(root, ANDROID_ARM64_HOST)
        val installedA = installer.install(archiveA)
        installer.beforeReplacementPublishForTest = { error("injected publish failure") }

        assertFailsWith<IllegalStateException> { installer.install(archiveB) }
        assertEquals(
            installedA.admitted.manifest,
            PluginDirectoryReader.read(installedA.directory).admitted.manifest,
        )
        assertTrue(Files.isRegularFile(installedA.directory.resolve("plugin.conf")))

        installer.beforeReplacementPublishForTest = null
        val backup = installedA.directory.resolveSibling(
            "${installedA.directory.fileName}.replace-${UUID.randomUUID()}",
        )
        Files.move(installedA.directory, backup, StandardCopyOption.ATOMIC_MOVE)
        val installedB = installer.install(archiveB)

        assertEquals(installedA.identity, installedB.identity)
        assertEquals(32, installedB.admitted.manifest.main.target?.minimumPlatformVersion)
        assertTrue(Files.notExists(backup))
        assertTrue(Files.isRegularFile(installedB.directory.resolve("plugin.conf")))
    }

    @Test
    fun `restart consumes pending uninstall marker before same coordinate reinstall`() {
        val root = createTempDirectory("plugin-host-marker-reinstall")
        val archiveA = dataPluginArchive(root.resolve("marker-a.glplugin.zip"), "dev.fixture.marker")
        val archiveB = dataPluginArchive(
            root.resolve("marker-b.glplugin.zip"),
            "dev.fixture.marker",
            mainMinimumPlatformVersion = 32,
        )
        val firstManager = PluginManager(root, ANDROID_ARM64_HOST)
        val installedA = firstManager.installExternalSelected(archiveA)
        val oldSet = firstManager.buildPluginSet()
        firstManager.markReady(oldSet.pluginSet)
        assertFalse(firstManager.requestUninstall(installedA.identity))
        val markerRoot = root.resolve("pending-deletions")
        assertTrue(Files.list(markerRoot).use { paths -> paths.anyMatch { it.fileName.toString().endsWith(".pending") } })

        InstalledDirectoryRetention.resetForProcessRestartForTest(root.resolve("plugins"))
        val restartedManager = PluginManager(root, ANDROID_ARM64_HOST)
        val installedB = restartedManager.installExternalSelected(archiveB)
        val result = restartedManager.buildPluginSet()

        assertEquals(installedA.identity, installedB.identity)
        assertEquals(installedB.admitted.manifest, result.pluginSet.plugins.single().installed.admitted.manifest)
        assertTrue(Files.list(markerRoot).use { paths -> paths.noneMatch { it.fileName.toString().endsWith(".pending") } })
        assertEquals(32, result.pluginSet.plugins.single().installed.admitted.manifest.main.target?.minimumPlatformVersion)
        result.pluginSet.close()
        oldSet.pluginSet.close()
    }

    @Test
    fun `disabled and selection changes affect only a later PluginSet`() {
        val root = createTempDirectory("plugin-host-next-set")
        val installed = installData(root, "dev.fixture.next")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        manager.select(installed.identity, PluginSelectionSource.EXTERNAL)
        val current = manager.buildPluginSet()
        manager.markReady(current.pluginSet)
        manager.setDisabled(setOf(installed.identity.coordinate))

        assertEquals(listOf(installed.identity.coordinate.pluginId), current.pluginSet.plugins.map { it.installed.identity.coordinate.pluginId })
        val next = manager.buildPluginSet()
        assertTrue(next.pluginSet.plugins.isEmpty())
        next.pluginSet.close()
        current.pluginSet.close()
    }

    private fun installData(root: java.nio.file.Path, id: String): InstalledPluginPackage {
        val archive = dataPluginArchive(root.resolve("$id.glplugin.zip"), id)
        return PluginPackageInstaller(root, ANDROID_ARM64_HOST).install(archive)
    }
}
