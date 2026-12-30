package org.lsposed.lsprivilege.data.plugin

import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.AppBuildInfo
import org.lsposed.lsprivilege.AppContainer
import org.lsposed.lsprivilege.PluginAttackSelectionResult
import org.lsposed.lsprivilege.PluginRunPhase
import org.lsposed.lsprivilege.PluginRunReadiness
import org.lsposed.lsprivilege.plugin.api.AttackStatusKind
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity
import org.lsposed.lsprivilege.plugin.host.PluginManager
import org.lsposed.lsprivilege.plugin.host.PluginRunLauncher
import org.lsposed.lsprivilege.plugin.host.StandardDomainRecord
import org.lsposed.lsprivilege.plugin.host.StandardDomainDiagnostic
import org.lsposed.lsprivilege.testing.SharedComposeTestActivity
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.ui.kit.MaterialKit
import org.lsposed.lsprivilege.ui.theme.LSPrivilegeAppTheme

@RunWith(AndroidJUnit4::class)
class DiagnoseAppContainerRunOwnerDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<SharedComposeTestActivity>()

    @Test
    fun realOwnerKeepsTheConfiguredDiagnoseSessionWhenItsPanelLeavesComposition() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val application = compose.activity.applicationContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-app-owner-").toRealPath().toFile()
        val testAssets = instrumentation.context.assets
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun getAssets() = testAssets
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = root.resolve("cache").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").resolve(type.orEmpty()).apply { mkdirs() }
        }
        val launches = AtomicInteger()
        val launcher = PluginRunLauncher {
            launches.incrementAndGet()
            error("The UI lifecycle Diagnose definition must not invoke Container or native execution")
        }
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
        AndroidPluginHostBootstrap(context, launcher).importBundled()
        val distributions = manager.managementSnapshot().standardDistributions
        val installations = listOf("diagnose", "diagnose-plan-provider").map { artifact ->
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            testAssets.open("lsprivilege-plugins/archives/$artifact-1.0.0-android.zip").use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            val distribution = distributions.single { it.archiveSha256 == sha }
            InstalledFeatureIdentity(sha, distribution.releases.single { it.identity.artifactId == artifact }.identity)
        }.toSet()
        assertEquals(setOf("diagnose", "diagnose-plan-provider"), installations.map { it.release.artifactId }.toSet())
        installations.forEach { manager.setFeatureGloballyEnabled(it, true) }
        manager.putStandardDomain(StandardDomainRecord("default-app-uid", ExecutionDomain.APP_UID, installations), 0)

        val container = AppContainer(
            context,
            AppBuildInfo(application.packageName, "device-test", 1, false, "${application.packageName}.fileprovider"),
            launcher,
        )
        val showRunPanel = mutableStateOf(true)
        Log.i(LOG_TAG, "TEST_ROOT=${root.absolutePath}")
        try {
            compose.setContent {
                CompositionLocalProvider(LocalUiKit provides MaterialKit) {
                    LSPrivilegeAppTheme(uiMode = UiMode.Material) {
                        if (showRunPanel.value) container.PluginRunPanel { }
                        else Text("Another page", modifier = Modifier.testTag(OFF_PAGE_TAG))
                    }
                }
            }
            compose.waitUntil(60_000) {
                val state = container.pluginRunState.value
                state.controller.readiness != PluginRunReadiness.Loading
            }
            assertEquals(container.pluginRunState.value.controller.reason,
                PluginRunReadiness.NoAttackSelected, container.pluginRunState.value.controller.readiness)
            val entries = container.pluginRunState.value.attacks
            assertEquals(2, entries.size)
            val lifecycle = entries.single { it.exactRef.extensionId == "diagnose.ui-lifecycle" }
            val original = entries.single { it.exactRef != lifecycle.exactRef }
            assertEquals(original.exactRef.module.plugin, lifecycle.exactRef.module.plugin)

            assertEquals(PluginAttackSelectionResult.Selected, runBlocking { container.selectAttack(original.exactRef) })
            assertEquals(original.exactRef, container.pluginRunState.value.selectedAttack)
            assertEquals(AttackStatusKind.Unknown, container.pluginRunState.value.status.kind)
            assertEquals(PluginAttackSelectionResult.Selected, runBlocking { container.selectAttack(lifecycle.exactRef) })
            val unconfigured = container.pluginRunState.value
            assertEquals(lifecycle.exactRef, unconfigured.selectedAttack)
            assertEquals(AttackStatusKind.MissingConfiguration, unconfigured.status.kind)
            assertEquals(PluginRunReadiness.Ready, unconfigured.controller.readiness)
            assertTrue("Plugin status does not create another Host run admission gate", unconfigured.controller.canRequestRun)
            assertFalse(unconfigured.preparing)

            compose.onNodeWithTag(CONFIGURE_TAG).assertIsDisplayed().performClick()
            compose.waitUntil(10_000) { container.pluginRunState.value.status.kind == AttackStatusKind.Supported }
            val configuredProfile = container.pluginRunState.value.selectedUiProfile
            assertEquals(1, container.pluginRunState.value.uiProfiles.size)
            assertEquals(container.pluginRunState.value.uiProfiles.single().exactRef, configuredProfile)

            // A newly ineligible candidate fails without invalidating the already captured session.
            val stored = (manager.standardDomain("default-app-uid") as StandardDomainDiagnostic.Valid).stored
            val excluded = manager.putStandardDomain(
                StandardDomainRecord("default-app-uid", ExecutionDomain.APP_UID, emptySet()), stored.revision,
            )
            assertTrue(runBlocking { container.selectAttack(original.exactRef) } is PluginAttackSelectionResult.Failed)
            assertEquals(lifecycle.exactRef, container.pluginRunState.value.selectedAttack)
            assertEquals(configuredProfile, container.pluginRunState.value.selectedUiProfile)
            assertEquals(AttackStatusKind.Supported, container.pluginRunState.value.status.kind)
            assertFalse(container.pluginRunState.value.preparing)
            manager.putStandardDomain(stored.record, excluded.revision)

            compose.runOnIdle { showRunPanel.value = false }
            compose.onNodeWithTag(OFF_PAGE_TAG).assertIsDisplayed()
            compose.onNodeWithTag(CONFIGURE_TAG).assertDoesNotExist()
            assertEquals(AttackStatusKind.Supported, container.pluginRunState.value.status.kind)
            compose.runOnIdle { showRunPanel.value = true }
            compose.onNodeWithTag(CONFIGURE_TAG).assertIsDisplayed()
            assertEquals(AttackStatusKind.Supported, container.pluginRunState.value.status.kind)
            assertEquals(configuredProfile, container.pluginRunState.value.selectedUiProfile)

            compose.runOnIdle {
                assertTrue(container.pluginRunState.value.controller.requestRunIfReady())
                assertEquals(PluginRunPhase.Running, container.pluginRunState.value.controller.phase)
                showRunPanel.value = false
            }
            assertEquals(PluginAttackSelectionResult.Busy, runBlocking { container.selectAttack(original.exactRef) })
            compose.onNodeWithTag(OFF_PAGE_TAG).assertIsDisplayed()
            assertEquals("The real panel must leave composition before the delayed run ends",
                PluginRunPhase.Running, container.pluginRunState.value.controller.phase)
            assertEquals(lifecycle.exactRef, container.pluginRunState.value.selectedAttack)
            assertFalse(container.pluginRunState.value.preparing)

            val completed = runBlocking {
                withTimeout(15_000) {
                    container.pluginRunState.first { it.controller.phase != PluginRunPhase.Running }
                }
            }
            assertEquals(PluginRunPhase.Outcome, completed.controller.phase)
            assertEquals(lifecycle.exactRef, completed.selectedAttack)
            assertEquals(configuredProfile, completed.selectedUiProfile)
            assertEquals(AttackStatusKind.Supported, completed.status.kind)
            assertEquals(0, launches.get())
            compose.runOnIdle { showRunPanel.value = true }
            compose.onNodeWithTag(RESULT_TAG).assertIsDisplayed().assertTextEquals("Finished")
            compose.onNodeWithTag(CONFIGURE_TAG).assertDoesNotExist()
            assertEquals("A later selection must capture the restored domain without restarting the Host",
                PluginAttackSelectionResult.Selected, runBlocking { container.selectAttack(original.exactRef) })
            assertEquals(original.exactRef, container.pluginRunState.value.selectedAttack)
        } finally {
            compose.runOnIdle { showRunPanel.value = false }
            val idle = runBlocking {
                withTimeoutOrNull(15_000) {
                    container.pluginRunState.first { it.controller.phase != PluginRunPhase.Running }
                }
            }
            if (idle != null) {
                when (val state = container.pluginHostState.value) {
                    is PluginHostBootstrapState.Ready -> state.runtime.close()
                    is PluginHostBootstrapState.NoAttackSelected -> state.runtime.close()
                    else -> Unit
                }
            } else Log.w(LOG_TAG, "Run is still active; leaving its owner open")
            // AppContainer's application scopes remain alive until the instrumentation process exits.
            Log.i(LOG_TAG, "PROCESS_EXIT_CLEANUP_ROOT=${root.absolutePath}")
        }
    }

    @Test
    fun cancelledAndSupersededPreparationKeepTheConfiguredRunningOwner() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val application = compose.activity.applicationContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-owner-race-").toRealPath().toFile()
        val testAssets = instrumentation.context.assets
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun getAssets() = testAssets
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = root.resolve("cache").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").resolve(type.orEmpty()).apply { mkdirs() }
        }
        val launches = AtomicInteger()
        val launcher = PluginRunLauncher {
            launches.incrementAndGet()
            error("The UI lifecycle Diagnose definition must not invoke Container or native execution")
        }
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
        AndroidPluginHostBootstrap(context, launcher).importBundled()
        val distributions = manager.managementSnapshot().standardDistributions
        val installations = listOf("diagnose", "diagnose-plan-provider").map { artifact ->
            val digest = java.security.MessageDigest.getInstance("SHA-256")
            testAssets.open("lsprivilege-plugins/archives/$artifact-1.0.0-android.zip").use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    digest.update(buffer, 0, count)
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            val distribution = distributions.single { it.archiveSha256 == sha }
            InstalledFeatureIdentity(sha, distribution.releases.single { it.identity.artifactId == artifact }.identity)
        }.toSet()
        assertEquals(setOf("diagnose", "diagnose-plan-provider"), installations.map { it.release.artifactId }.toSet())
        installations.forEach { manager.setFeatureGloballyEnabled(it, true) }
        manager.putStandardDomain(StandardDomainRecord("default-app-uid", ExecutionDomain.APP_UID, installations), 0)

        val container = AppContainer(
            context,
            AppBuildInfo(application.packageName, "device-test", 1, false, "${application.packageName}.fileprovider"),
            launcher,
        )
        val visible = mutableStateOf(true)
        val requests = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Default)
        try {
            compose.setContent {
                CompositionLocalProvider(LocalUiKit provides MaterialKit) {
                    LSPrivilegeAppTheme(uiMode = UiMode.Material) {
                        if (visible.value) container.PluginRunPanel { }
                    }
                }
            }
            compose.waitUntil(60_000) {
                container.pluginRunState.value.controller.readiness == PluginRunReadiness.NoAttackSelected
            }
            val entries = container.pluginRunState.value.attacks
            val original = entries.single { it.exactRef.extensionId != "diagnose.ui-lifecycle" }
            val lifecycle = entries.single { it.exactRef.extensionId == "diagnose.ui-lifecycle" }
            assertEquals(PluginAttackSelectionResult.Selected, runBlocking { container.selectAttack(lifecycle.exactRef) })
            compose.onNodeWithTag(CONFIGURE_TAG).performClick()
            compose.waitUntil(10_000) { container.pluginRunState.value.status.kind == AttackStatusKind.Supported }
            val profile = container.pluginRunState.value.selectedUiProfile
            val runtime = (container.pluginHostState.value as PluginHostBootstrapState.Ready).runtime
            val before = (manager.standardDomain("default-app-uid") as StandardDomainDiagnostic.Valid).stored
            lateinit var cancelled: kotlinx.coroutines.Deferred<PluginAttackSelectionResult>
            org.lsposed.lsprivilege.plugin.host.PluginStoreTransactionLock.withLock(
                context.noBackupFilesDir.toPath().resolve("plugin-runtime"),
            ) {
                cancelled = requests.async { container.selectAttack(original.exactRef) }
                compose.waitUntil(10_000) { container.pluginRunState.value.preparing }
                assertFalse(cancelled.isCompleted)
                assertTrue(container.pluginRunState.value.controller.canRequestRun)
                cancelled.cancel()
            }
            runBlocking { withTimeout(30_000) { cancelled.join() } }
            assertTrue(cancelled.isCancelled)
            assertFalse(container.pluginRunState.value.preparing)
            assertEquals(lifecycle.exactRef, container.pluginRunState.value.selectedAttack)
            assertEquals(profile, container.pluginRunState.value.selectedUiProfile)
            assertEquals(AttackStatusKind.Supported, container.pluginRunState.value.status.kind)
            assertEquals(before.revision, (manager.standardDomain("default-app-uid") as StandardDomainDiagnostic.Valid).stored.revision)
            org.junit.Assert.assertSame(runtime, (container.pluginHostState.value as PluginHostBootstrapState.Ready).runtime)

            lateinit var stale: kotlinx.coroutines.Deferred<PluginAttackSelectionResult>
            org.lsposed.lsprivilege.plugin.host.PluginStoreTransactionLock.withLock(
                context.noBackupFilesDir.toPath().resolve("plugin-runtime"),
            ) {
                stale = requests.async { container.selectAttack(original.exactRef) }
                compose.waitUntil(10_000) { container.pluginRunState.value.preparing }
                assertFalse(stale.isCompleted)
                compose.runOnIdle {
                    assertTrue(container.pluginRunState.value.controller.requestRunIfReady())
                    assertEquals(PluginRunPhase.Running, container.pluginRunState.value.controller.phase)
                }
            }
            val result = runBlocking { withTimeout(30_000) { stale.await() } }
            assertTrue("A prepared candidate cannot replace the owner whose run started: $result",
                result == PluginAttackSelectionResult.Superseded || result == PluginAttackSelectionResult.Busy)
            val after = (manager.standardDomain("default-app-uid") as StandardDomainDiagnostic.Valid).stored
            assertEquals(before.revision, after.revision)
            assertEquals(before.record.caller, after.record.caller)
            org.junit.Assert.assertSame(runtime, (container.pluginHostState.value as PluginHostBootstrapState.Ready).runtime)
            assertEquals(lifecycle.exactRef, container.pluginRunState.value.selectedAttack)
            assertEquals(profile, container.pluginRunState.value.selectedUiProfile)
            assertFalse(container.pluginRunState.value.preparing)
            val finished = runBlocking { withTimeout(15_000) {
                container.pluginRunState.first { it.controller.phase != PluginRunPhase.Running }
            } }
            assertEquals(PluginRunPhase.Outcome, finished.controller.phase)
            assertEquals(AttackStatusKind.Supported, finished.status.kind)
            compose.onNodeWithTag(RESULT_TAG).assertIsDisplayed().assertTextEquals("Finished")
            assertEquals(0, launches.get())
        } finally {
            requests.cancel()
            compose.runOnIdle { visible.value = false }
            Log.i(LOG_TAG, "PROCESS_EXIT_CLEANUP_ROOT=${root.absolutePath}")
        }
    }

    private companion object {
        const val LOG_TAG = "DiagnoseAppRunOwnerTest"
        const val CONFIGURE_TAG = "diagnose.ui-lifecycle.configure"
        const val RESULT_TAG = "diagnose.ui-lifecycle.result"
        const val OFF_PAGE_TAG = "diagnose.owner.off-run-page"
    }
}
