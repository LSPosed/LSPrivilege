package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginMessages
import kotlinx.coroutines.flow.MutableStateFlow

class PluginManagementFoundationTest {
    @Test
    fun `external install does not change selection or global enablement`() {
        val root = createTempDirectory("plugin-management-external-install")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)

        val installed = manager.installExternal(
            dataPluginArchive(root.resolve("external.zip"), "dev.fixture.external.install"),
        )

        val state = manager.selectionSnapshot()
        assertTrue(state.selections.isEmpty())
        assertTrue(state.globallyEnabledInstallations.isEmpty())
        assertEquals(listOf(installed.identity), manager.refreshManagement().installations.map { it.identity })
    }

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
        val v1 = manager.installExternalSelected(dataPluginArchive(root.resolve("v1.zip"), "dev.fixture.dangling"))
        val v2 = manager.installExternalSelected(dataPluginArchive(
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
        val installed = manager.installExternalSelected(dataPluginArchive(root.resolve("wrong-point.zip"), "dev.fixture.binding"))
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
        val installed = manager.installExternalSelected(attackPackageArchive(root.resolve("wrong-contract.zip")))
        val operation = ExactExtensionRef(
            installed.identity.toApiIdentity(), "main", "lsprivilege.operationSurface", "attack",
        )
        PluginActivationStore(root).write(
            attackActivation("domain-operation", installed.identity).copy(
                operationSelections = listOf(
                    OperationBindingSelection(operation, "contract.wrong", operation),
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
        val installed = manager.installExternalSelected(dataPluginArchive(root.resolve("lock.zip"), "dev.fixture.lock"))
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

    @Test
    fun `activation CRUD full-admits exact package and enforces revision`() {
        val root = createTempDirectory("plugin-management-activation-crud")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(attackPackageArchive(root.resolve("attack.zip")))
        val record = attackActivation("domain-a", installed.identity)

        val created = assertIs<ActivationMutationResult.Applied>(manager.putActivation(record, expectedRevision = 0))
        val updated = assertIs<ActivationMutationResult.Applied>(manager.putActivation(record, created.revision))
        val rejected = assertIs<ActivationMutationResult.Rejected>(manager.putActivation(record, created.revision))

        assertEquals(1, created.revision)
        assertEquals(2, updated.revision)
        assertEquals(PluginManagementFailureCode.REVISION_CONFLICT, rejected.code)
        assertEquals(updated.revision, rejected.currentRevision)
        val management = manager.refreshManagement().activations.single()
        assertEquals(record, management.record)
        assertEquals(updated.revision, management.revision)
        assertEquals(ActivationHealth.VALID, management.health)
        val actions = manager.refreshManagement().actions
        assertEquals(setOf(PluginActionKind.ATTACK_RUN, PluginActionKind.OPERATION), actions.map { it.kind }.toSet())
        assertTrue(actions.all { it.requiredDomains == setOf(ExecutionDomain.APP_UID) })
        assertTrue(actions.all { it.unavailableReason == null })

        val staleDelete = manager.deleteActivation(record.hostDomainId, created.revision)
        assertFalse(staleDelete.deleted)
        assertEquals(updated.revision, staleDelete.previousRevision)
        val deleted = manager.deleteActivation(record.hostDomainId, updated.revision)
        assertTrue(deleted.deleted)
        assertTrue(manager.refreshManagement().activations.isEmpty())
    }

    @Test
    fun `activation mutation rejects every stale full-admission input and preserves old record`() {
        val mutations = listOf<Pair<String, (InstalledPluginPackage) -> Unit>>(
            "operation-descriptor" to { installed ->
                Files.writeString(
                    installed.directory.resolve(
                        "META-INF/lsprivilege/operation-descriptors/dev.lsprivilege.hostfixture_main_attack.json",
                    ),
                    "{}",
                )
            },
            "code-root" to { installed ->
                val codeRoot = installed.directory.resolve("fixture.jar")
                Files.setPosixFilePermissions(codeRoot, PosixFilePermissions.fromString("rw-r--r--"))
                Files.write(codeRoot, "changed code root".encodeToByteArray())
            },
            "payload-layout" to { installed ->
                Files.writeString(installed.directory.resolve("undeclared.bin"), "extra")
            },
            "applicable-digest" to { installed ->
                Files.writeString(installed.directory.resolve("payload.bin"), "changed payload")
            },
        )
        mutations.forEach { (name, mutate) ->
            val root = createTempDirectory("plugin-management-full-admission-$name")
            val manager = PluginManager(root, ANDROID_ARM64_HOST)
            val installed = manager.installExternalSelected(attackPackageArchive(root.resolve("attack.zip")))
            val original = attackActivation("domain-a", installed.identity)
            val created = assertIs<ActivationMutationResult.Applied>(manager.putActivation(original, 0))
            val activationPath = root.resolve("plugin-activations/domain-a.json")
            val activationBytes = Files.readAllBytes(activationPath)
            mutate(installed)

            val rejected = assertIs<ActivationMutationResult.Rejected>(
                manager.putActivation(
                    original.copy(executionDomain = ExecutionDomain.SHIZUKU_SHELL),
                    created.revision,
                ),
                name,
            )

            assertEquals(PluginManagementFailureCode.INVALID_INSTALLATION, rejected.code, name)
            assertContentEquals(activationBytes, Files.readAllBytes(activationPath), name)
            assertEquals(original, PluginActivationStore(root).read("domain-a"), name)
            assertEquals(
                ActivationHealth.INVALID_INSTALLATION,
                manager.refreshManagement().activations.single().health,
                name,
            )
        }
    }

    @Test
    fun `activation mutation maps duplicate selections to a rejection without rewriting authority`() {
        val root = createTempDirectory("plugin-management-duplicate-binding")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(attackPackageArchive(root.resolve("attack.zip")))
        val original = attackActivation("domain-a", installed.identity)
        val created = assertIs<ActivationMutationResult.Applied>(manager.putActivation(original, 0))
        val activationPath = root.resolve("plugin-activations/domain-a.json")
        val activationBytes = Files.readAllBytes(activationPath)
        val duplicates = listOf(
            original.copy(operationSelections = original.operationSelections + original.operationSelections.single()),
            original.copy(extensionSelections = original.extensionSelections + original.extensionSelections.single()),
        )

        duplicates.forEach { duplicate ->
            val rejected = assertIs<ActivationMutationResult.Rejected>(
                manager.putActivation(duplicate, created.revision),
            )
            assertEquals(PluginManagementFailureCode.BINDING_CONFLICT, rejected.code)
            assertEquals(created.revision, rejected.currentRevision)
            assertContentEquals(activationBytes, Files.readAllBytes(activationPath))
            val stored = assertNotNull(PluginActivationStore(root).readVersioned("domain-a"))
            assertEquals(created.record, stored.record)
            assertEquals(created.revision, stored.revision)
        }
    }

    @Test
    fun `activation mutation leaves an open Runtime usable on success and rejection`() {
        val root = createTempDirectory("plugin-management-live-runtime")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(attackPackageArchive(root.resolve("attack.zip")))
        val built = manager.buildRuntime(
            JvmModuleClassLoaderFactory(),
            PluginRuntimeEnvironment(
                messages = object : PluginMessages {
                    override val locale = MutableStateFlow("en-CA")
                    override fun message(
                        key: String,
                        arguments: Map<String, org.lsposed.lsprivilege.plugin.api.PluginValue>,
                    ) = key
                },
                loggerProvider = org.apache.logging.log4j.LogManager::getLogger,
            ),
        )
        val runtime = assertNotNull(built.runtime, built.minimalHostReason)
        assertSame(runtime, built.runtime)
        manager.markReady(runtime.pluginSet)
        try {
            val original = attackActivation("domain-a", installed.identity)
            val created = assertIs<ActivationMutationResult.Applied>(manager.putActivation(original, 0))
            runtime.openDataRuntime(noOpDataIo()).close()
            val activationPath = root.resolve("plugin-activations/domain-a.json")
            val activationBytes = Files.readAllBytes(activationPath)
            Files.writeString(
                installed.directory.resolve(
                    "META-INF/lsprivilege/operation-descriptors/dev.lsprivilege.hostfixture_main_attack.json",
                ),
                "{}",
            )

            val rejected = assertIs<ActivationMutationResult.Rejected>(
                manager.putActivation(
                    original.copy(executionDomain = ExecutionDomain.SHIZUKU_SHELL),
                    created.revision,
                ),
            )

            assertEquals(PluginManagementFailureCode.INVALID_INSTALLATION, rejected.code)
            assertContentEquals(activationBytes, Files.readAllBytes(activationPath))
            runtime.openDataRuntime(noOpDataIo()).close()
            assertSame(runtime, built.runtime)
        } finally {
            runtime.close()
        }
    }

    @Test
    fun `repair changes only named unhealthy authority`() {
        val root = createTempDirectory("plugin-management-repair")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(dataPluginArchive(root.resolve("data.zip"), "dev.fixture.repair"))
        deleteTree(installed.directory)
        Files.createDirectories(root.resolve("plugin-activations"))
        Files.writeString(root.resolve("plugin-activations/broken.json"), "{")
        val corruptSelection = root.resolve("selections/dev.fixture/corrupt.json")
        Files.writeString(corruptSelection, "{")
        val enabledPath = root.resolve("selections/enabled-installations.json")
        val enabledBytes = Files.readAllBytes(enabledPath)
        val activationPath = root.resolve("plugin-activations/broken.json")
        val activationBytes = Files.readAllBytes(activationPath)

        val before = manager.refreshManagement()
        assertEquals(ExactReferenceAvailability.MISSING, before.selectionStates.single().selectedAvailability)
        assertEquals(ActivationHealth.CORRUPT_RECORD, before.activations.single().health)
        assertTrue(before.selections.corruptRecords.any { it.relativePath == "dev.fixture/corrupt.json" })

        val selectionRepair = manager.repair(
            PluginRepairCommand.ClearDanglingSelection(
                installed.identity.coordinate,
                SelectionReferenceField.SELECTED,
            ),
        )
        assertContentEquals(enabledBytes, Files.readAllBytes(enabledPath))
        assertContentEquals(activationBytes, Files.readAllBytes(activationPath))
        assertTrue(Files.notExists(installed.directory))
        val activationRepair = manager.repair(PluginRepairCommand.ClearActivation("broken.json"))
        val corruptSelectionRepair = manager.repair(
            PluginRepairCommand.ClearCorruptSelection("dev.fixture/corrupt.json"),
        )
        val registryRepair = manager.repair(PluginRepairCommand.RebuildRegistry)

        assertTrue(selectionRepair.changed)
        assertTrue(activationRepair.changed)
        assertTrue(corruptSelectionRepair.changed)
        assertTrue(registryRepair.changed)
        val after = manager.refreshManagement()
        assertNull(after.selectionStates.single().selected)
        assertTrue(after.activations.isEmpty())
    }

    @Test
    fun `shortcut keeps exact action and never falls back to another version`() {
        val root = createTempDirectory("plugin-management-shortcut")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val v1 = manager.installExternalSelected(attackPackageArchive(root.resolve("attack-v1.zip"), versionCode = 1))
        manager.installExternalSelected(attackPackageArchive(root.resolve("attack-v2.zip"), versionCode = 2))
        val v1Action = manager.refreshManagement().actions.single {
            it.kind == PluginActionKind.ATTACK_RUN && it.exactOwner.plugin.toPackageIdentity() == v1.identity
        }
        val shortcut = PluginShortcutRecord(
            "run-v1",
            PluginActionReference(
                v1Action.actionId,
                v1Action.exactOwner,
                v1Action.kind,
                v1Action.dispatchKey,
            ),
        )

        assertNull(manager.putShortcut(shortcut).unavailableReason)
        assertEquals(v1Action, manager.resolveShortcut("run-v1")?.descriptor)
        assertTrue(manager.requestUninstall(v1.identity))

        val unavailable = assertNotNull(manager.resolveShortcut("run-v1"))
        assertNull(unavailable.descriptor)
        assertEquals("missing exact action target", unavailable.unavailableReason)
        assertEquals(2, manager.refreshManagement().installations.single().identity.versionCode)
    }

    @Test
    fun `active uninstall is visible as pending until holder closes`() {
        val root = createTempDirectory("plugin-management-pending-delete")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(dataPluginArchive(root.resolve("data.zip"), "dev.fixture.pending"))
        val pluginSet = manager.buildPluginSet().pluginSet
        val selectionPath = root.resolve("selections/dev.fixture/dev.fixture.pending.json")
        val enabledPath = root.resolve("selections/enabled-installations.json")
        val selectionBytes = Files.readAllBytes(selectionPath)
        val enabledBytes = Files.readAllBytes(enabledPath)

        assertFalse(manager.requestUninstall(installed.identity))
        assertContentEquals(selectionBytes, Files.readAllBytes(selectionPath))
        assertContentEquals(enabledBytes, Files.readAllBytes(enabledPath))
        assertEquals(installed.identity, manager.selectionSnapshot().selections.getValue(installed.identity.coordinate).selected)
        assertTrue(installed.identity in manager.selectionSnapshot().globallyEnabledInstallations)
        val pending = manager.refreshManagement().pendingDeletions.single()
        assertEquals(installed.identity, pending.identity)
        assertEquals(true, pending.retained)
        assertTrue(Files.exists(installed.directory))

        pluginSet.close()

        assertTrue(Files.notExists(installed.directory))
        assertTrue(manager.refreshManagement().pendingDeletions.isEmpty())
    }

    private fun noOpDataIo() = object : PluginDataIo {
        override suspend fun openImport(request: PluginDataImportRequest) = null
        override suspend fun openExport(request: PluginDataExportRequest) = null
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

    private fun attackActivation(domainId: String, identity: PluginPackageIdentity): PluginActivationRecord {
        val operation = ExactExtensionRef(
            identity.toApiIdentity(), "main", "lsprivilege.operationSurface", "attack",
        )
        val attack = ExactExtensionRef(
            identity.toApiIdentity(), "main", "lsprivilege.attack", "fixture-attack",
        )
        return PluginActivationRecord(
            hostDomainId = domainId,
            executionDomain = ExecutionDomain.APP_UID,
            domainEnabledInstallations = setOf(identity),
            attack = attack,
            operationSelections = listOf(OperationBindingSelection(operation, "attack", operation)),
            extensionSelections = listOf(ExtensionBindingSelection(operation, "lsprivilege.attack", listOf(attack))),
        )
    }

    private fun attackPackageArchive(path: Path, versionCode: Long = 1): Path {
        val codeRoot = Path.of(requireNotNull(System.getProperty("lsprivilege.host.fixture.jar")))
        val codeBytes = Files.readAllBytes(codeRoot)
        val descriptorPath =
            "META-INF/lsprivilege/operation-descriptors/dev.lsprivilege.hostfixture_main_attack.json"
        val descriptorBytes = requireNotNull(
            Thread.currentThread().contextClassLoader.getResourceAsStream(descriptorPath),
        ).use { it.readBytes() }
        val payloadBytes = "fixture payload".encodeToByteArray()
        val operationFragment = requireNotNull(
            Thread.currentThread().contextClassLoader.getResourceAsStream(
                "META-INF/lsprivilege/operations/dev.lsprivilege.hostfixture_main_attack.json",
            ),
        ).use { input ->
            input.readBytes().decodeToString().trim().replaceFirst("{\"moduleId\":\"main\",", "{")
        }
        val manifest = """
            {"format":2,"apiVersion":2,
             "plugin":{"groupId":"dev.lsprivilege.hostfixture","pluginId":"dev.lsprivilege.hostfixture","versionCode":$versionCode,"versionName":"$versionCode"},
             "target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},
             "hostApi":{"major":2,"minMinor":0},
             "files":[
               {"path":"fixture.jar","usage":"code","sha256":"${sha256Hex(codeBytes)}"},
               {"path":"$descriptorPath","usage":"module-registration","sha256":"${sha256Hex(descriptorBytes)}"},
               {"path":"payload.bin","usage":"resource","sha256":"${sha256Hex(payloadBytes)}"}
             ],
             "main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":["fixture.jar"],
               "extensionPoints":[{"id":"lsprivilege.attack","interfaceClass":"org.lsposed.lsprivilege.plugin.api.AttackDefinition","cardinality":"MANY"}],
               "extensions":[
                 {"point":"lsprivilege.attack","id":"fixture-attack","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureAttackDefinition","properties":{"operationContractId":"attack"}},
                 $operationFragment
               ],"nativeLibraries":[],"resources":[{"id":"payload","path":"payload.bin"}],"i18n":[]},"content":[]}
        """.trimIndent()
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry("plugin.conf"))
            zip.write(manifest.encodeToByteArray())
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("fixture.jar"))
            zip.write(codeBytes)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry(descriptorPath))
            zip.write(descriptorBytes)
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("payload.bin"))
            zip.write(payloadBytes)
            zip.closeEntry()
        }
        return path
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
