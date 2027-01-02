package org.lsposed.lsprivilege.data.plugin

import android.content.Context
import android.content.ContextWrapper
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackStatusKind
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity
import org.lsposed.lsprivilege.plugin.host.PluginManager
import org.lsposed.lsprivilege.plugin.host.PluginRunLauncher
import org.lsposed.lsprivilege.plugin.host.StandardDomainRecord
import org.lsposed.lsprivilege.plugin.host.StandardDomainDiagnostic
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.ui.kit.MaterialKit
import org.lsposed.lsprivilege.ui.theme.LSPrivilegeAppTheme

@RunWith(AndroidJUnit4::class)
class DiagnoseAppContainerRunOwnerDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun diagnoseExecutionDialogKeepsInteractionAndTerminalContentInBothThemes() {
        val application = compose.activity.applicationContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-app-owner-").toRealPath().toFile()
        val testAssets = application.assets
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun registerComponentCallbacks(callback: android.content.ComponentCallbacks) = application.registerComponentCallbacks(callback)
            override fun unregisterComponentCallbacks(callback: android.content.ComponentCallbacks) = application.unregisterComponentCallbacks(callback)
            override fun getAssets() = testAssets
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = root.resolve("cache").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").resolve(type.orEmpty()).apply { mkdirs() }
        }
        val launches = AtomicInteger()
        val workerLauncher = org.lsposed.lsprivilege.data.runhost.client.AndroidPluginRunLauncher(application)
        var terminalGate: kotlinx.coroutines.CompletableDeferred<Unit>? = null
        var terminalHeld = kotlinx.coroutines.CompletableDeferred<Unit>()
        val launcher = PluginRunLauncher { snapshot ->
            launches.incrementAndGet()
            val actual = workerLauncher.start(snapshot)
            val gate = terminalGate
            val held = terminalHeld
            object : org.lsposed.lsprivilege.plugin.host.PluginRunHandle by actual {
                override suspend fun await(): org.lsposed.lsprivilege.plugin.host.PluginRunTerminal = try {
                    actual.await()
                } finally {
                    if (gate != null) kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        held.complete(Unit)
                        gate.await()
                    }
                }
            }
        }
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
        AndroidPluginHostBootstrap(context, launcher).importBundled()
        val installed = manager.managementSnapshot().standardPlugins.keys
        val installations = listOf("diagnose", "diagnose-plan-provider").map { artifact ->
            installed.single { it.release.id == artifact }
        }.toSet()
        assertEquals(setOf("diagnose", "diagnose-plan-provider"), installations.map { it.release.id }.toSet())
        installations.forEach { manager.setFeatureGloballyEnabled(it, true) }
        manager.putStandardDomain(StandardDomainRecord("default-app-uid", ExecutionDomain.APP_UID, installations), 0)

        val container = AppContainer(
            context,
            AppBuildInfo(application.packageName, "device-test", 1, false, "${application.packageName}.fileprovider"),
            launcher,
        )
        val mode = mutableStateOf(UiMode.Material)
        val shown = mutableStateOf(true)
        val key = "lsprivilege.diagnose.dialogScenario"
        val previous = System.getProperty(key)
        val instrumentation = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
        val previousLocales = android.os.LocaleList.getDefault()
        fun tapOutsideDialog() {
            val frame = android.graphics.Rect()
            compose.runOnUiThread { compose.activity.window.decorView.getWindowVisibleDisplayFrame(frame) }
            check(frame.width() > 0 && frame.height() > 0)
            // Inside the app's visible window, but left of both native dialog card margins.
            instrumentation.uiAutomation.executeShellCommand("input tap ${frame.left + 1} ${frame.centerY()}").use { descriptor ->
                android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).readBytes()
            }
        }
        try {
            android.os.LocaleList.setDefault(android.os.LocaleList(java.util.Locale.ENGLISH))
            compose.setContent {
                if (shown.value) CompositionLocalProvider(
                    org.lsposed.lsprivilege.ui.LocalUiMode provides mode.value,
                    LocalUiKit provides if (mode.value == UiMode.Material) MaterialKit else org.lsposed.lsprivilege.ui.kit.MiuixKit,
                ) {
                    LSPrivilegeAppTheme(uiMode = mode.value) {
                        container.PluginRunPanel { }
                        container.PluginRunDialog()
                    }
                }
            }
            compose.waitUntil(60_000) {
                val state = container.pluginRunState.value
                state.attacks.size == 2 && state.controller.readiness == PluginRunReadiness.NoAttackSelected
            }
            val target = container.pluginRunState.value.attacks.single { it.exactRef.extensionId == "diagnose.ui-lifecycle" }
            val layoutOnly = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("dialogLayoutOnly") == "true"
            val scenarios = if (layoutOnly) listOf("success") else listOf("success", "cancel", "failure")
            val selectedTheme = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("dialogTheme")
            val themes = listOf(UiMode.Material, UiMode.Miuix).filter { selectedTheme == null || it.name == selectedTheme }
            check(themes.isNotEmpty())
            for (theme in themes) {
                compose.runOnIdle { mode.value = theme }
                for (scenario in scenarios) {
                    terminalGate = if (scenario == "cancel") kotlinx.coroutines.CompletableDeferred() else null
                    terminalHeld = kotlinx.coroutines.CompletableDeferred()
                    System.setProperty(key, scenario)
                    assertEquals(PluginAttackSelectionResult.Selected, runBlocking { container.selectAttack(target.exactRef) })
                    compose.onNodeWithTag(CONFIGURE_TAG).assertIsDisplayed().performClick()
                    compose.runOnIdle { assertTrue(container.pluginRunState.value.controller.requestRunIfReady()) }
                    compose.waitUntil(60_000) {
                        compose.onAllNodesWithText("Waiting for confirmation").fetchSemanticsNodes().isNotEmpty()
                    }
                    compose.onNodeWithTag("run.execution.dialog").assertIsDisplayed()
                    compose.onNodeWithText("Running…").assertIsDisplayed()
                    instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                    tapOutsideDialog()
                    compose.onNodeWithTag("run.execution.dialog").assertIsDisplayed()
                    compose.onNodeWithTag("diagnose.dialog.logs").performScrollToIndex(39)
                    compose.onNodeWithText("Diagnostic log 39").assertIsDisplayed()
                    compose.onNodeWithTag("diagnose.dialog.continue").assertIsDisplayed()
                    if (scenario == "success" && androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("dialogBackground") == "true") {
                        val before = launches.get()
                        val component = android.content.ComponentName(compose.activity, compose.activity.javaClass).flattenToString()
                        instrumentation.uiAutomation.executeShellCommand("input keyevent KEYCODE_HOME").use { descriptor ->
                            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).readBytes()
                        }
                        compose.waitUntil(10_000) { !compose.activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED) }
                        instrumentation.uiAutomation.executeShellCommand("am start -n $component -f 0x20000").use { descriptor ->
                            android.os.ParcelFileDescriptor.AutoCloseInputStream(descriptor).readBytes()
                        }
                        compose.waitUntil(10_000) { compose.activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) }
                        compose.onNodeWithTag("run.execution.dialog").assertIsDisplayed()
                        compose.onNodeWithTag("diagnose.dialog.continue").assertIsDisplayed()
                        assertEquals(before, launches.get())
                    }
                    val screenshot = instrumentation.uiAutomation.takeScreenshot()
                    java.io.File(application.getExternalFilesDir(null), "dialog-${theme.name}-$scenario.png").outputStream().use {
                        screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    screenshot.recycle()
                    if (scenario == "cancel") {
                        compose.onNodeWithText("Stop").performClick()
                        compose.waitUntil(30_000) { terminalHeld.isCompleted }
                        assertEquals(PluginRunPhase.Running, container.pluginRunState.value.controller.phase)
                        instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                        compose.onNodeWithTag("run.execution.dialog").assertIsDisplayed()
                        terminalGate!!.complete(Unit)
                    } else compose.onNodeWithTag("diagnose.dialog.continue").performClick()
                    compose.waitUntil(60_000) { container.pluginRunState.value.controller.phase != PluginRunPhase.Running }
                    compose.onNodeWithTag("run.execution.dialog").assertIsDisplayed()
                    if (scenario == "success") {
                        compose.onNodeWithTag(RESULT_TAG).assertIsDisplayed().assertTextEquals("Finished")
                        compose.onNodeWithText("Run finished").assertIsDisplayed()
                    } else {
                        assertEquals(PluginRunPhase.InfrastructureFailure, container.pluginRunState.value.controller.phase)
                        compose.onNodeWithText(if (scenario == "cancel") "Stopped" else "Could not complete the run").assertIsDisplayed()
                    }
                    val terminalImage = instrumentation.uiAutomation.takeScreenshot()
                    java.io.File(application.getExternalFilesDir(null), "dialog-${theme.name}-$scenario-terminal.png").outputStream().use {
                        terminalImage.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    terminalImage.recycle()
                    if (scenario == "failure") tapOutsideDialog()
                    else instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                    compose.waitUntil(10_000) { compose.onAllNodesWithTag("run.execution.dialog").fetchSemanticsNodes().isEmpty() }
                    compose.onNodeWithTag(CONFIGURE_TAG).assertIsDisplayed()
                }
            }
            assertEquals(themes.size * scenarios.size, launches.get())
        } finally {
            terminalGate?.complete(Unit)
            android.os.LocaleList.setDefault(previousLocales)
            if (previous == null) System.clearProperty(key) else System.setProperty(key, previous)
            compose.runOnIdle { shown.value = false }
            workerLauncher.close()
        }
    }

    @Test
    fun realOwnerKeepsTheConfiguredDiagnoseDefinitionWhenItsPanelLeavesComposition() {
        val application = compose.activity.applicationContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-app-owner-").toRealPath().toFile()
        val testAssets = application.assets
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun registerComponentCallbacks(callback: android.content.ComponentCallbacks) = application.registerComponentCallbacks(callback)
            override fun unregisterComponentCallbacks(callback: android.content.ComponentCallbacks) = application.unregisterComponentCallbacks(callback)
            override fun getAssets() = testAssets
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = root.resolve("cache").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").resolve(type.orEmpty()).apply { mkdirs() }
        }
        val launches = AtomicInteger()
        val workerLauncher = org.lsposed.lsprivilege.data.runhost.client.AndroidPluginRunLauncher(application)
        val launcher = PluginRunLauncher { snapshot ->
            launches.incrementAndGet()
            workerLauncher.start(snapshot)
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
            InstalledFeatureIdentity( distribution.releases.single { it.identity.id == artifact }.identity)
        }.toSet()
        assertEquals(setOf("diagnose", "diagnose-plan-provider"), installations.map { it.release.id }.toSet())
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
                        if (showRunPanel.value) { container.PluginRunPanel { }; container.PluginRunDialog() }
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
            assertEquals(AttackStatusKind.Unavailable, container.pluginRunState.value.status.kind)
            assertEquals(PluginAttackSelectionResult.Selected, runBlocking { container.selectAttack(lifecycle.exactRef) })
            val unconfigured = container.pluginRunState.value
            assertEquals(lifecycle.exactRef, unconfigured.selectedAttack)
            assertEquals(AttackStatusKind.Unavailable, unconfigured.status.kind)
            assertEquals(PluginRunReadiness.Ready, unconfigured.controller.readiness)
            assertTrue("Plugin status does not create another Host run admission gate", unconfigured.controller.canRequestRun)
            assertFalse(unconfigured.preparing)

            compose.onNodeWithTag(CONFIGURE_TAG).assertIsDisplayed().performClick()
            compose.waitUntil(10_000) { container.pluginRunState.value.status.kind == AttackStatusKind.Available }

            // A newly ineligible candidate fails without invalidating the already captured definition.
            val stored = (manager.standardDomain("default-app-uid") as StandardDomainDiagnostic.Valid).stored
            val excluded = manager.putStandardDomain(
                StandardDomainRecord("default-app-uid", ExecutionDomain.APP_UID, emptySet()), stored.revision,
            )
            assertTrue(runBlocking { container.selectAttack(original.exactRef) } is PluginAttackSelectionResult.Failed)
            assertEquals(lifecycle.exactRef, container.pluginRunState.value.selectedAttack)
            assertEquals(AttackStatusKind.Available, container.pluginRunState.value.status.kind)
            assertFalse(container.pluginRunState.value.preparing)
            manager.putStandardDomain(stored.record, excluded.revision)

            compose.runOnIdle { showRunPanel.value = false }
            compose.onNodeWithTag(OFF_PAGE_TAG).assertIsDisplayed()
            compose.onNodeWithTag(CONFIGURE_TAG).assertDoesNotExist()
            assertEquals(AttackStatusKind.Available, container.pluginRunState.value.status.kind)
            compose.runOnIdle { showRunPanel.value = true }
            compose.onNodeWithTag(CONFIGURE_TAG).assertIsDisplayed()
            assertEquals(AttackStatusKind.Available, container.pluginRunState.value.status.kind)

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
                withTimeout(60_000) {
                    container.pluginRunState.first { it.controller.phase != PluginRunPhase.Running }
                }
            }
            assertEquals(PluginRunPhase.Outcome, completed.controller.phase)
            assertEquals(lifecycle.exactRef, completed.selectedAttack)
            assertEquals(AttackStatusKind.Available, completed.status.kind)
            assertEquals(1, launches.get())
            compose.runOnIdle { showRunPanel.value = true }
            compose.onNodeWithTag(RESULT_TAG).assertIsDisplayed().assertTextEquals("Finished")
            compose.onNodeWithTag(CONFIGURE_TAG).assertExists()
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
            workerLauncher.close()
            Log.i(LOG_TAG, "PROCESS_EXIT_CLEANUP_ROOT=${root.absolutePath}")
        }
    }

    @Test
    fun cancelledAndSupersededPreparationKeepTheConfiguredRunningOwner() {
        val application = compose.activity.applicationContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-owner-race-").toRealPath().toFile()
        val testAssets = application.assets
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun registerComponentCallbacks(callback: android.content.ComponentCallbacks) = application.registerComponentCallbacks(callback)
            override fun unregisterComponentCallbacks(callback: android.content.ComponentCallbacks) = application.unregisterComponentCallbacks(callback)
            override fun getAssets() = testAssets
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = root.resolve("cache").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").resolve(type.orEmpty()).apply { mkdirs() }
        }
        val launches = AtomicInteger()
        val workerLauncher = org.lsposed.lsprivilege.data.runhost.client.AndroidPluginRunLauncher(application)
        val launcher = PluginRunLauncher { snapshot ->
            launches.incrementAndGet()
            workerLauncher.start(snapshot)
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
            InstalledFeatureIdentity( distribution.releases.single { it.identity.id == artifact }.identity)
        }.toSet()
        assertEquals(setOf("diagnose", "diagnose-plan-provider"), installations.map { it.release.id }.toSet())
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
                        if (visible.value) { container.PluginRunPanel { }; container.PluginRunDialog() }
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
            compose.waitUntil(10_000) { container.pluginRunState.value.status.kind == AttackStatusKind.Available }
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
            assertEquals(AttackStatusKind.Available, container.pluginRunState.value.status.kind)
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
            assertFalse(container.pluginRunState.value.preparing)
            val finished = runBlocking { withTimeout(60_000) {
                container.pluginRunState.first { it.controller.phase != PluginRunPhase.Running }
            } }
            assertEquals(PluginRunPhase.Outcome, finished.controller.phase)
            assertEquals(AttackStatusKind.Available, finished.status.kind)
            compose.onNodeWithTag(RESULT_TAG).assertIsDisplayed().assertTextEquals("Finished")
            assertEquals(1, launches.get())
        } finally {
            requests.cancel()
            compose.runOnIdle { visible.value = false }
            workerLauncher.close()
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
