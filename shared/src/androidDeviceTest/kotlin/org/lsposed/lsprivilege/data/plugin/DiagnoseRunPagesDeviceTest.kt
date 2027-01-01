package org.lsposed.lsprivilege.data.plugin

import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.lifecycle.ViewModelProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.getString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.AppBuildInfo
import org.lsposed.lsprivilege.AppContainer
import org.lsposed.lsprivilege.PluginAttackUiEntry
import org.lsposed.lsprivilege.PluginRunPhase
import org.lsposed.lsprivilege.PluginRunReadiness
import org.lsposed.lsprivilege.UiCompositionOwner
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackStatusKind
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity
import org.lsposed.lsprivilege.plugin.host.PluginManager
import org.lsposed.lsprivilege.plugin.host.PluginRunLauncher
import org.lsposed.lsprivilege.plugin.host.StandardDomainRecord
import org.lsposed.lsprivilege.shared.generated.resources.Res
import org.lsposed.lsprivilege.shared.generated.resources.run_from_plugin
import org.lsposed.lsprivilege.shared.generated.resources.plugins_load_issue_details
import org.lsposed.lsprivilege.shared.generated.resources.plugins_none_available
import org.lsposed.lsprivilege.shared.generated.resources.plugins_empty
import org.lsposed.lsprivilege.shared.generated.resources.home
import org.lsposed.lsprivilege.shared.generated.resources.plugin_context_domain
import org.lsposed.lsprivilege.shared.generated.resources.plugin_context_module
import org.lsposed.lsprivilege.shared.generated.resources.plugin_context_process
import org.lsposed.lsprivilege.shared.generated.resources.plugin_context_locale
import org.lsposed.lsprivilege.shared.generated.resources.plugins
import org.lsposed.lsprivilege.testing.SharedComposeTestActivity
import org.lsposed.lsprivilege.ui.LSPrivilegeAppRoot
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.viewmodel.MainScreenViewModel
import org.lsposed.lsprivilege.ui.viewmodel.SettingsViewModel

@RunWith(AndroidJUnit4::class)
class DiagnoseRunPagesDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<SharedComposeTestActivity>()

    @Test
    fun backendTextUsesStaticCandidatesAndOnlyTheSelectedLocalizedInstance() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val application = compose.activity.applicationContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-backend-text-").toRealPath().toFile()
        val callbacks = java.util.concurrent.CopyOnWriteArrayList<android.content.ComponentCallbacks>()
        val configuration = Configuration(application.resources.configuration).apply { setLocale(java.util.Locale.ENGLISH) }
        val localizedResources = application.createConfigurationContext(configuration).resources
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun getResources() = localizedResources
            override fun registerComponentCallbacks(callback: android.content.ComponentCallbacks) { callbacks += callback }
            override fun unregisterComponentCallbacks(callback: android.content.ComponentCallbacks) { callbacks -= callback }
            override fun getAssets() = instrumentation.context.assets
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = root.resolve("cache").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").resolve(type.orEmpty()).apply { mkdirs() }
        }
        val constructed = "lsprivilege.diagnose.backend.constructed"
        val opened = "lsprivilege.diagnose.backend.opened"
        val failure = "lsprivilege.diagnose.backend.nameFailure"
        val observed = "lsprivilege.diagnose.backend.observedFailure"
        val keys = listOf(constructed, opened, failure, observed)
        val previous = keys.associateWith(System::getProperty)
        val launcher = PluginRunLauncher { error("Backend text must not launch execution") }
        var container: AppContainer? = null
        val showApp = mutableStateOf(true)
        fun locale(tag: String) {
            val next = Configuration(configuration).apply { setLocale(java.util.Locale.forLanguageTag(tag)) }
            callbacks.forEach { it.onConfigurationChanged(next) }
        }
        try {
            System.setProperty(constructed, "0")
            System.setProperty(opened, "0")
            System.clearProperty(failure)
            System.clearProperty(observed)
            AndroidPluginHostBootstrap(context, launcher).importBundled()
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            val installed = manager.managementSnapshot().standardDistributions
            val identities = listOf("diagnose", "diagnose-plan-provider").map { artifact ->
                val sha = context.assets.open("lsprivilege-plugins/archives/$artifact-1.0.0-android.zip").use {
                    MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") { byte -> "%02x".format(byte) }
                }
                InstalledFeatureIdentity(sha, installed.single { it.archiveSha256 == sha }.releases.single {
                    it.identity.artifactId == artifact
                }.identity)
            }.toSet()
            identities.forEach { manager.setFeatureGloballyEnabled(it, true) }
            manager.putStandardDomain(StandardDomainRecord("default-app-uid", ExecutionDomain.APP_UID, identities), 0)
            val buildInfo = AppBuildInfo(application.packageName, "device-test", 1, false, "${application.packageName}.fileprovider")
            val app = AppContainer(context, buildInfo, launcher).also { container = it }
            runBlocking { withTimeout(30_000) { app.initialize() } }
            compose.waitUntil(30_000) { app.pluginRunState.value.attacks.size == 2 }
            val static = app.pluginRunState.value.attacks
            val target = static.single { it.exactRef.extensionId == "diagnose.ui-lifecycle" }
            assertEquals("UI lifecycle", target.name)
            assertEquals("Check backend selection and page lifecycle.", target.description)
            assertEquals("Diagnostics", static.single { it != target }.name)
            assertEquals("0", System.getProperty(constructed))
            assertEquals("0", System.getProperty(opened))
            val provider = ViewModelProvider(compose.activity, app.viewModelFactory)
            val main = provider[MainScreenViewModel::class.java]
            val settings = provider[SettingsViewModel::class.java]
            val backendLabel = runBlocking { getString(org.lsposed.lsprivilege.ui.component.bottombar.MainNavigationDestination.Backend.label) }
            val homeLabel = runBlocking { getString(Res.string.home) }
            val owner = ContainerUiOwner(app)
            compose.setContent { if (showApp.value) LSPrivilegeAppRoot(owner, buildInfo, main) }
            compose.runOnUiThread { main.setSelectedMainPage(1) }
            val profilePreparation = InstrumentationRegistry.getArguments().getString("profileBackendPreparation") == "true"
            if (profilePreparation) android.os.Debug.startMethodTracingSampling(
                application.cacheDir.resolve("backend-preparation.trace").absolutePath, 16 * 1024 * 1024, 1000)
            val selectionStart = android.os.SystemClock.elapsedRealtimeNanos()
            try {
                runBlocking { assertEquals(org.lsposed.lsprivilege.PluginAttackSelectionResult.Selected, app.selectAttack(target.exactRef)) }
            } finally {
                if (profilePreparation) {
                    val selectionMs = (android.os.SystemClock.elapsedRealtimeNanos() - selectionStart) / 1_000_000
                    android.os.Debug.stopMethodTracing()
                    Log.i("DiagnosePreparation", "selectionMs=$selectionMs")
                }
            }
            locale("zh-Hans")
            compose.waitUntil(30_000) { app.pluginRunState.value.selectedEntry?.name == "界面生命周期" }
            assertEquals("检查后端选择与页面生命周期。", app.pluginRunState.value.selectedEntry?.description)
            assertEquals("Diagnostics", app.pluginRunState.value.attacks.single { it.exactRef != target.exactRef }.name)
            assertEquals("1", System.getProperty(constructed))
            assertEquals("1", System.getProperty(opened))
            listOf(UiMode.Material, UiMode.Miuix).forEach { mode ->
                compose.runOnUiThread { settings.setUiMode(mode.value) }
                compose.waitUntil(30_000) { main.uiState.value.uiMode == mode }
                compose.waitForIdle()
                compose.onNodeWithContentDescription(backendLabel).performClick()
                awaitPage(main, 1)
                assertDefinition(requireNotNull(app.pluginRunState.value.selectedEntry))
                assertEquals(1, compose.onAllNodes(hasText("界面生命周期") and
                    hasAnyAncestor(hasTestTag(DEFINITION_TAG)), useUnmergedTree = true).fetchSemanticsNodes().size)
                compose.onNode(hasText("Choose backend") and hasAnyAncestor(hasTestTag(DEFINITION_TAG)),
                    useUnmergedTree = true).assertDoesNotExist()
                compose.onNode(hasText("检查后端选择与页面生命周期。", substring = true) and
                    hasAnyAncestor(hasTestTag(DEFINITION_TAG)), useUnmergedTree = true).assertIsDisplayed()
                compose.onNodeWithTag("run.ui-profile.selector").assertDoesNotExist()
                compose.onNode(hasText("PluginReleaseIdentity", substring = true), useUnmergedTree = true).assertDoesNotExist()
                compose.onNode(hasText(target.coordinate, substring = true), useUnmergedTree = true).assertDoesNotExist()
                compose.waitForIdle()
                val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    application.cacheDir.resolve("profile-text-${mode.value}.png").outputStream().use {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally { bitmap.recycle() }
                compose.onNodeWithContentDescription(homeLabel).performClick()
                awaitPage(main, 0)
                compose.onNode(hasText("界面生命周期", substring = true) and
                    hasAnyAncestor(hasTestTag(HOME_STATUS_TAG)), useUnmergedTree = true).assertIsDisplayed()
                val homeBitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    application.cacheDir.resolve("home-status-${mode.value}.png").outputStream().use {
                        homeBitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally { homeBitmap.recycle() }

                // Information must use the selected real Context, without constructing another backend.
                val pluginKey = "${target.exactRef.module.plugin.release}:${target.exactRef.module.plugin.archiveSha256}"
                compose.onNodeWithContentDescription(runBlocking { getString(Res.string.plugins) }).performClick()
                awaitPage(main, 2)
                compose.onNodeWithTag("plugin.list").performScrollToNode(hasTestTag("plugin.card.$pluginKey"))
                // A partly visible card may extend behind the bottom bar; touch its visible title.
                compose.onNode(hasText("诊断") and hasAnyAncestor(hasTestTag("plugin.card.$pluginKey")),
                    useUnmergedTree = true).performClick()
                compose.waitUntil(10_000) {
                    compose.onAllNodes(hasTestTag("plugin.details.$pluginKey")).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNode(hasText("Information") or hasText("信息")).performClick()
                compose.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("plugin.details.runtime")))
                    .performScrollTo().performClick()
                listOf(
                    Res.string.plugin_context_domain to "default-app-uid",
                    Res.string.plugin_context_module to target.exactRef.module.moduleId,
                    Res.string.plugin_context_process to android.os.Process.myUid().toString(),
                    Res.string.plugin_context_locale to "zh-Hans",
                ).forEach { (label, value) ->
                    compose.onNodeWithText(runBlocking { getString(label) } + ": " + value)
                        .performScrollTo().assertIsDisplayed()
                }
                assertEquals("1", System.getProperty(constructed))
                assertEquals("1", System.getProperty(opened))
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                compose.waitForIdle()
            }
            // Withdraw the live source, then force each failure path. The retained handle must
            // still fall back to its captured static declaration, not today's inventory.
            manager.requestFeatureUninstall(identities.single { it.release.artifactId == "diagnose" })
            runBlocking { app.refreshPlugins()?.join() }
            listOf("exception" to "en", "linkage" to "zh-Hans").forEach { (kind, language) ->
                System.setProperty(failure, kind)
                locale(language)
                compose.waitUntil(30_000) { System.getProperty(observed) == kind &&
                    app.pluginRunState.value.selectedEntry?.name == "UI lifecycle" &&
                    app.pluginRunState.value.selectedEntry?.description == if (language == "en")
                        "Check backend selection and page lifecycle." else "检查后端选择与页面生命周期。" }
            }
            assertEquals("1", System.getProperty(constructed))
            assertEquals("1", System.getProperty(opened))
            assertEquals(PluginRunPhase.Idle, app.pluginRunState.value.controller.phase)
        } finally {
            compose.runOnIdle { showApp.value = false }
            when (val state = container?.pluginHostState?.value) {
                is PluginHostBootstrapState.Ready -> state.runtime.close()
                is PluginHostBootstrapState.NoAttackSelected -> state.runtime.close()
                else -> Unit
            }
            keys.forEach { key -> previous[key]?.let { System.setProperty(key, it) } ?: System.clearProperty(key) }
        }
    }

    @Test
    fun vendorPluginPageKeepsDiagnosticsBehindOneNoticeInBothThemes() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val application = compose.activity.applicationContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-vendor-page-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun registerComponentCallbacks(callback: android.content.ComponentCallbacks) = application.registerComponentCallbacks(callback)
            override fun unregisterComponentCallbacks(callback: android.content.ComponentCallbacks) = application.unregisterComponentCallbacks(callback)
            override fun getAssets() = instrumentation.context.assets
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = root.resolve("cache").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").resolve(type.orEmpty()).apply { mkdirs() }
        }
        val launcher = PluginRunLauncher { error("List inspection must not execute a plugin") }
        val bootstrap = AndroidPluginHostBootstrap(context, launcher)
        bootstrap.importBundled()
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store)
        val installed = manager.managementSnapshot().standardDistributions
        val identities = installed.flatMap { archive -> archive.releases.map { InstalledFeatureIdentity(archive.archiveSha256, it.identity) } }
        val diagnoseSha = context.assets.open("lsprivilege-plugins/archives/diagnose-1.0.0-android.zip").use {
            MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") { byte -> "%02x".format(byte) }
        }
        val diagnose = identities.single { it.release.artifactId == "diagnose" && it.archiveSha256 == diagnoseSha }
        val key = "${diagnose.release}:${diagnose.archiveSha256}"
        // A rejected archive with readable release fields, through the original inventory and UI projection.
        val rejectedAddress = "a".repeat(64)
        val rejectedDirectory = Files.createDirectory(store.resolve("distributions").resolve(rejectedAddress))
        context.assets.open("lsprivilege-plugins/archives/diagnose-plan-provider-1.0.0-android.zip").use { input ->
            Files.copy(input, rejectedDirectory.resolve("archive.zip"))
        }
        val buildInfo = AppBuildInfo(application.packageName, "device-test", 1, false, "${application.packageName}.fileprovider")
        val container = AppContainer(context, buildInfo, launcher)
        val provider = ViewModelProvider(compose.activity, container.viewModelFactory)
        val main = provider[MainScreenViewModel::class.java]
        val settings = provider[SettingsViewModel::class.java]
        val showApp = mutableStateOf(true)
        val previousOrientation = compose.activity.requestedOrientation
        fun capture(name: String) {
            compose.waitForIdle()
            val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
            try {
                application.cacheDir.resolve("vendor-$name-${main.uiState.value.uiMode.value}.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
            } finally { bitmap.recycle() }
        }
        fun theme(mode: UiMode) {
            compose.runOnUiThread { settings.setUiMode(mode.value); main.setSelectedMainPage(2) }
            compose.waitUntil(30_000) { main.uiState.value.uiMode == mode }
            compose.waitForIdle()
        }
        fun back() {
            compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
        }
        try {
            compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            compose.waitUntil(10_000) { compose.activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT }
            runBlocking { withTimeout(30_000) { container.initialize() } }
            compose.runOnUiThread { settings.setUiMode(UiMode.Material.value); main.setSelectedMainPage(2) }
            compose.waitUntil(30_000) { main.uiState.value.uiMode == UiMode.Material }
            val owner = ContainerUiOwner(container)
            compose.setContent { if (showApp.value) LSPrivilegeAppRoot(owner, buildInfo, main) }
            val errorDetails = runBlocking { getString(org.lsposed.lsprivilege.shared.generated.resources.Res.string.plugins_load_issue_details) }
            listOf(UiMode.Material, UiMode.Miuix).forEach { mode ->
                theme(mode)
                compose.onNodeWithTag("plugin.issues.open").assertIsDisplayed()
                assertEquals(1, compose.onAllNodes(hasTestTag("plugin.issues.open")).fetchSemanticsNodes().size)
                compose.onNodeWithTag("plugin.card.$key").assertIsDisplayed()
                compose.onNodeWithText("org.lsposed.lsprivilege.firstparty:diagnose", substring = true).assertDoesNotExist()
                compose.onNodeWithText(rejectedAddress, substring = true).assertDoesNotExist()
                compose.onNodeWithTag("plugin.selection.directory").assertDoesNotExist()
                capture("mixed")
                compose.onNodeWithTag("plugin.issues.open").performClick()
                compose.onNodeWithTag("plugin.issues.page").assertIsDisplayed()
                compose.onNodeWithTag("plugin.issue.card.$rejectedAddress").assertIsDisplayed()
                compose.onAllNodesWithText("LSPrivilege contributors").onFirst().assertIsDisplayed()
                compose.onNodeWithTag("plugin.issue.uninstall.$rejectedAddress").assertIsDisplayed()
                compose.onNodeWithText(rejectedAddress, substring = true).assertDoesNotExist()
                compose.onNodeWithText(errorDetails, substring = true).performClick()
                compose.onNodeWithText(rejectedAddress, substring = true).assertIsDisplayed()
                capture("issue-details")
                back()
                compose.onNodeWithTag("plugin.more").performClick()
                compose.onNodeWithTag("plugin.selection.directory").performClick()
                compose.onNodeWithTag("plugin.selection.directory.page").assertIsDisplayed()
                back()
            }
            identities.forEach { manager.requestFeatureUninstall(it) }
            runBlocking { container.refreshPlugins()?.join() }
            val unavailable = runBlocking { getString(org.lsposed.lsprivilege.shared.generated.resources.Res.string.plugins_none_available) }
            listOf(UiMode.Material, UiMode.Miuix).forEach { mode ->
                theme(mode)
                compose.onNodeWithTag("plugin.issues.open").assertIsDisplayed()
                compose.onNodeWithText(unavailable).assertIsDisplayed()
                capture("unavailable")
            }
            compose.onNodeWithTag("plugin.issues.open").performClick()
            compose.onNodeWithTag("plugin.issue.uninstall.$rejectedAddress").performClick()
            compose.onNodeWithText(application.getString(android.R.string.ok)).performClick()
            compose.waitUntil(30_000) { !Files.exists(rejectedDirectory) }
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasTestTag("plugin.issue.card.$rejectedAddress")).fetchSemanticsNodes().isEmpty()
            }
            back()
            val empty = runBlocking { getString(org.lsposed.lsprivilege.shared.generated.resources.Res.string.plugins_empty) }
            listOf(UiMode.Material, UiMode.Miuix).forEach { mode ->
                theme(mode)
                compose.onNodeWithTag("plugin.issues.open").assertDoesNotExist()
                compose.onNodeWithText(empty).assertIsDisplayed()
                capture("empty")
            }
        } finally {
            compose.runOnIdle { showApp.value = false }
            when (val state = container.pluginHostState.value) {
                is PluginHostBootstrapState.Ready -> state.runtime.close()
                is PluginHostBootstrapState.NoAttackSelected -> state.runtime.close()
                else -> Unit
            }
            compose.activity.requestedOrientation = previousOrientation
            Log.i(LOG_TAG, "PROCESS_EXIT_CLEANUP_ROOT=${root.absolutePath}")
        }
    }

    @Test
    fun pluginPagesPrepareOnlySelectedEntryAndKeepTheirCapturedVersion() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val application = compose.activity.applicationContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-plugin-pages-").toRealPath().toFile()
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun getAssets() = instrumentation.context.assets
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = root.resolve("cache").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").resolve(type.orEmpty()).apply { mkdirs() }
        }
        val launches = AtomicInteger()
        val launcher = PluginRunLauncher {
            launches.incrementAndGet()
            error("Opening a plugin page must not execute Container")
        }
        val bootstrap = AndroidPluginHostBootstrap(context, launcher)
        bootstrap.importBundled()
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
        val archive = root.resolve("diagnose-2.0.0.zip")
        requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-2.0.0-android.zip"))
            .use { input -> archive.outputStream().use(input::copyTo) }
        val installedTwo = manager.installDistribution(org.lsposed.lsprivilege.plugin.host.distribution.PathPluginArchiveSource(
            archive.toPath(), org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceFact(
                org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind.BUNDLED)))
        val originalSha = context.assets.open("lsprivilege-plugins/archives/diagnose-1.0.0-android.zip").use {
            MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") { byte -> "%02x".format(byte) }
        }
        val installedOne = manager.managementSnapshot().standardDistributions.single { it.archiveSha256 == originalSha }
        val original = InstalledFeatureIdentity(originalSha, installedOne.releases.single { it.identity.artifactId == "diagnose" }.identity)
        val installations = setOf(original, InstalledFeatureIdentity(installedTwo.archiveSha256,
            installedTwo.releases.single { it.identity.artifactId == "diagnose" }.identity))
        installations.forEach { manager.setFeatureGloballyEnabled(it, true) }
        manager.putStandardDomain(StandardDomainRecord("default-app-uid", ExecutionDomain.APP_UID, installations), 0)
        val key = "${original.release}:${original.archiveSha256}"
        val buildInfo = AppBuildInfo(application.packageName, "device-test", 1, false, "${application.packageName}.fileprovider")
        val container = AppContainer(context, buildInfo, launcher)
        val owner = ContainerUiOwner(container)
        val provider = ViewModelProvider(compose.activity, container.viewModelFactory)
        val main = provider[MainScreenViewModel::class.java]
        val settings = provider[SettingsViewModel::class.java]
        val showApp = mutableStateOf(true)
        try {
            runBlocking { withTimeout(30_000) { container.initialize() } }
            compose.runOnUiThread {
                settings.setUiMode(UiMode.Material.value)
                main.setSelectedMainPage(2)
            }
            compose.waitUntil(30_000) { main.uiState.value.uiMode == UiMode.Material }
            compose.setContent { if (showApp.value) LSPrivilegeAppRoot(owner, buildInfo, main) }
            compose.waitUntil(30_000) {
                container.pluginRunState.value.controller.readiness == PluginRunReadiness.NoAttackSelected
            }
            fun open(id: String) {
                compose.onNodeWithTag("plugin.list").performScrollToNode(hasTestTag("plugin.open.$key"))
                compose.onNodeWithTag("plugin.open.$key").performClick()
                compose.onNodeWithText(id, useUnmergedTree = true).performClick()
            }
            open("diagnose.settings")
            compose.waitUntil(30_000) { owner.openedPages.size == 1 }
            compose.onNodeWithTag("diagnose.settings.page").assertIsDisplayed()
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasTestTag("diagnose.settings.enabled") and isEnabled())
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("diagnose.settings.enabled").performClick()
            val savedLabel = if (owner.openedPages.single().locale.value.startsWith("zh")) "已保存" else "Saved"
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasTestTag("diagnose.settings.result") and hasText(savedLabel))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(null, container.pluginRunState.value.selectedAttack)
            instrumentation.runOnMainSync { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            open("diagnose.tools")
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasTestTag("plugin.choice.contract.0")).fetchSemanticsNodes().isNotEmpty()
            }
            assertEquals(1, owner.openedPages.size)
            compose.onNodeWithTag("plugin.choice.contract.0").performClick()
            val candidateIndex = requireNotNull(owner.lastChoice).choices.single().candidates.indexOfFirst {
                it.exactRef.module.plugin.release.version == "2.0.0"
            }
            check(candidateIndex >= 0)
            compose.onNode(hasText("2.0.0", substring = true) and hasAnyAncestor(hasTestTag("plugin.choice.candidate.$candidateIndex")),
                useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("plugin.choice.candidate.$candidateIndex").performClick()
            compose.onNodeWithTag("plugin.choice.done").performClick()
            compose.onNodeWithTag("plugin.choice.save").performClick()
            compose.waitUntil(30_000) { owner.openedPages.size == 2 }
            compose.onNodeWithTag("diagnose.tools.page").assertIsDisplayed()
            val captured = owner.openedPages.last()
            val domain = manager.standardDomain("default-app-uid") as org.lsposed.lsprivilege.plugin.host.StandardDomainDiagnostic.Valid
            assertEquals(null, domain.stored.record.caller)
            assertEquals(null, container.pluginRunState.value.selectedAttack)
            assertEquals("2.0.0", domain.stored.record.selections.single().implementation.installation.release.version)
            // A theme recomposition and a live disable must not select or construct a replacement page.
            compose.runOnIdle { settings.setUiMode(UiMode.Miuix.value) }
            compose.waitUntil(30_000) { main.uiState.value.uiMode == UiMode.Miuix }
            runBlocking { container.setPluginEnabled(key, false) }
            compose.onNodeWithTag("diagnose.tools.read").performClick()
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasTestTag("diagnose.tools.read-count") and hasText("1"))
                    .fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("diagnose.tools.result").assertTextContains("package=one|operation=1:two:1|content=diagnose-context-services")
            assertEquals(2, owner.openedPages.size)
            assertSame(captured, owner.openedPages.last())
            assertEquals(0, launches.get())
        } finally {
            compose.runOnIdle { showApp.value = false }
            Log.i(LOG_TAG, "PROCESS_EXIT_CLEANUP_ROOT=${root.absolutePath}")
        }
    }

    @Test
    fun savedPluginChoicesCancelWithoutWritingAndApplyOnlyToFuturePages() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val application = compose.activity.applicationContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-saved-choices-").toRealPath().toFile()
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            // API 31's Context implementation delegates these back to applicationContext.
            override fun registerComponentCallbacks(callback: android.content.ComponentCallbacks) =
                application.registerComponentCallbacks(callback)
            override fun unregisterComponentCallbacks(callback: android.content.ComponentCallbacks) =
                application.unregisterComponentCallbacks(callback)
            override fun getAssets() = instrumentation.context.assets
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = root.resolve("cache").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").resolve(type.orEmpty()).apply { mkdirs() }
        }
        val launches = AtomicInteger()
        val launcher = PluginRunLauncher {
            launches.incrementAndGet()
            error("Opening a plugin page must not execute Container")
        }
        val bootstrap = AndroidPluginHostBootstrap(context, launcher)
        bootstrap.importBundled()
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
        val archive = root.resolve("diagnose-2.0.0.zip")
        requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-2.0.0-android.zip"))
            .use { input -> archive.outputStream().use(input::copyTo) }
        val installedTwo = manager.installDistribution(org.lsposed.lsprivilege.plugin.host.distribution.PathPluginArchiveSource(
            archive.toPath(), org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceFact(
                org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind.BUNDLED)))
        val originalSha = context.assets.open("lsprivilege-plugins/archives/diagnose-1.0.0-android.zip").use {
            MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") { byte -> "%02x".format(byte) }
        }
        val installedOne = manager.managementSnapshot().standardDistributions.single { it.archiveSha256 == originalSha }
        val original = InstalledFeatureIdentity(originalSha, installedOne.releases.single { it.identity.artifactId == "diagnose" }.identity)
        val installations = setOf(original, InstalledFeatureIdentity(installedTwo.archiveSha256,
            installedTwo.releases.single { it.identity.artifactId == "diagnose" }.identity))
        installations.forEach { manager.setFeatureGloballyEnabled(it, true) }
        manager.putStandardDomain(StandardDomainRecord("default-app-uid", ExecutionDomain.APP_UID, installations), 0)
        val buildInfo = AppBuildInfo(application.packageName, "device-test", 1, false, "${application.packageName}.fileprovider")
        val container = AppContainer(context, buildInfo, launcher)
        val owner = ContainerUiOwner(container)
        val provider = ViewModelProvider(compose.activity, container.viewModelFactory)
        val main = provider[MainScreenViewModel::class.java]
        val settings = provider[SettingsViewModel::class.java]
        val renderedPage = mutableStateOf<org.lsposed.lsprivilege.PreparedPluginUi?>(null)
        val showApp = mutableStateOf(true)
        try {
            runBlocking { withTimeout(30_000) { container.initialize() } }
            val directory = runBlocking { container.pluginEntrySelectionDirectory() }
            val tools = directory.knownEntries.single {
                it.entry.exactRef.module.plugin.archiveSha256 == original.archiveSha256 &&
                    it.entry.declarationId == "diagnose.tools"
            }
            val initial = runBlocking { container.openPluginUi(tools.entry.exactRef) }
                as org.lsposed.lsprivilege.PluginUiOpenResult.NeedsSelection
            val choice = initial.request.choices.single()
            val versionTwo = choice.candidates.single { it.exactRef.module.plugin.release.version == "2.0.0" }
            runBlocking { container.selectPluginEntryImplementations(initial.request,
                listOf(org.lsposed.lsprivilege.PluginEntrySelection(choice, versionTwo))) }
            val held = (runBlocking { container.openPluginUi(tools.entry.exactRef) }
                as org.lsposed.lsprivilege.PluginUiOpenResult.Ready).page
            fun stored() = (manager.standardDomain("default-app-uid") as
                org.lsposed.lsprivilege.plugin.host.StandardDomainDiagnostic.Valid).stored
            val before = stored()
            val savedIndex = runBlocking { container.pluginEntrySelectionDirectory() }.savedSelections.indexOfFirst {
                it.contractId == "diagnose.version" && it.caller.exactRef == choice.caller.exactRef
            }
            check(savedIndex >= 0)
            compose.runOnUiThread {
                settings.setUiMode(UiMode.Material.value)
                main.setSelectedMainPage(2)
            }
            compose.waitUntil(30_000) { main.uiState.value.uiMode == UiMode.Material }
            compose.setContent {
                if (showApp.value) {
                    val page = renderedPage.value
                    if (page == null) LSPrivilegeAppRoot(owner, buildInfo, main) else page.ui.Content()
                }
            }
            compose.onNodeWithTag("plugin.more").performClick()
            compose.onNodeWithTag("plugin.selection.directory").performClick()
            fun captureSelectionPage(name: String) {
                compose.waitForIdle()
                val bitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    application.cacheDir.resolve("$name-${main.uiState.value.uiMode.value}.png").outputStream().use {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally {
                    bitmap.recycle()
                }
            }
            fun openSavedChoice() {
                compose.waitUntil(30_000) {
                    compose.onAllNodes(hasTestTag("plugin.selection.saved.$savedIndex")).fetchSemanticsNodes().isNotEmpty()
                }
                captureSelectionPage("selection-directory")
                compose.onNodeWithTag("plugin.selection.saved.$savedIndex").performScrollTo().performClick()
                compose.waitUntil(30_000) {
                    compose.onAllNodes(hasTestTag("plugin.choice.contract.0")).fetchSemanticsNodes().isNotEmpty()
                }
                captureSelectionPage("selection-overview")
                compose.onNodeWithTag("plugin.choice.contract.0").performClick()
                captureSelectionPage("selection-candidates")
            }
            openSavedChoice()
            val oneIndex = requireNotNull(owner.lastChoice).choices.single().candidates.indexOfFirst {
                it.exactRef.module.plugin.release.version == "1.0.0"
            }
            check(oneIndex >= 0)
            compose.onNodeWithTag("plugin.choice.candidate.$oneIndex").performClick()
            instrumentation.runOnMainSync { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            instrumentation.runOnMainSync { compose.activity.onBackPressedDispatcher.onBackPressed() }
            compose.waitForIdle()
            val cancelled = stored()
            assertEquals(before.revision, cancelled.revision)
            assertEquals(before.record.caller, cancelled.record.caller)
            assertEquals(before.record.selections, cancelled.record.selections)
            assertEquals(before.record.visibleFeatures, cancelled.record.visibleFeatures)
            assertEquals(before.record.configurations, cancelled.record.configurations)
            compose.runOnIdle { settings.setUiMode(UiMode.Miuix.value) }
            compose.waitUntil(30_000) { main.uiState.value.uiMode == UiMode.Miuix }
            openSavedChoice()
            compose.onNodeWithTag("plugin.choice.candidate.$oneIndex").performClick()
            compose.onNodeWithTag("plugin.choice.done").performClick()
            // Hold the existing command mutex to reproduce Back after acceptance but before commit.
            val commandLock = AppContainer::class.java.getDeclaredField("pluginCommands").let {
                it.isAccessible = true
                it.get(container) as kotlinx.coroutines.sync.Mutex
            }
            runBlocking { commandLock.lock() }
            try {
                compose.onNodeWithTag("plugin.choice.save").performClick()
                compose.waitUntil(10_000) { owner.selectionSaves.get() == 1 }
                instrumentation.runOnMainSync { compose.activity.onBackPressedDispatcher.onBackPressed() }
                compose.waitForIdle()
                compose.onNodeWithTag("plugin.selection.directory.page").assertIsDisplayed()
                assertEquals(before.revision, stored().revision)
            } finally {
                commandLock.unlock()
            }
            compose.waitUntil(30_000) {
                stored().revision > before.revision &&
                    compose.onAllNodes(hasTestTag("plugin.choice.save")).fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodes(hasTestTag("plugin.selection.directory.page")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasTestTag("plugin.selection.saved.$savedIndex")).fetchSemanticsNodes().isNotEmpty() &&
                    compose.onAllNodes(hasText("2.0.0", substring = true) and
                        hasAnyAncestor(hasTestTag("plugin.selection.saved.$savedIndex")), useUnmergedTree = true)
                        .fetchSemanticsNodes().isEmpty()
            }
            compose.onNodeWithTag("plugin.selection.saved.$savedIndex").assertIsDisplayed()
            assertEquals(null, stored().record.caller)
            assertEquals("1.0.0", stored().record.selections.single().implementation.installation.release.version)
            assertEquals(null, container.pluginRunState.value.selectedAttack)
            assertEquals(0, owner.openedPages.size)
            val next = (runBlocking { container.openPluginUi(tools.entry.exactRef) }
                as org.lsposed.lsprivilege.PluginUiOpenResult.Ready).page
            fun read(page: org.lsposed.lsprivilege.PreparedPluginUi, expected: String) {
                compose.runOnIdle { renderedPage.value = page }
                compose.onNodeWithTag("diagnose.tools.read").performClick()
                compose.waitUntil(30_000) {
                    compose.onAllNodes(hasTestTag("diagnose.tools.result") and hasText(expected))
                        .fetchSemanticsNodes().isNotEmpty()
                }
            }
            read(next, "package=one|operation=1:one:1|content=diagnose-context-services")
            read(held, "package=one|operation=1:two:1|content=diagnose-context-services")
            assertEquals(0, launches.get())
        } finally {
            compose.runOnIdle { showApp.value = false }
            Log.i(LOG_TAG, "PROCESS_EXIT_CLEANUP_ROOT=${root.absolutePath}")
        }
    }

    @Test
    fun bothThemesSelectTheRealActionAndShareSessionStatusAcrossHomeAndExecution() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val application = compose.activity.applicationContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-run-pages-").toRealPath().toFile()
        val assets = instrumentation.context.assets
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun registerComponentCallbacks(callback: android.content.ComponentCallbacks) = application.registerComponentCallbacks(callback)
            override fun unregisterComponentCallbacks(callback: android.content.ComponentCallbacks) = application.unregisterComponentCallbacks(callback)
            override fun getAssets() = assets
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = root.resolve("cache").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").resolve(type.orEmpty()).apply { mkdirs() }
        }
        val launches = AtomicInteger()
        val launcher = PluginRunLauncher {
            launches.incrementAndGet()
            error("Action and page navigation must not invoke Container or native execution")
        }
        AndroidPluginHostBootstrap(context, launcher).importBundled()
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
        val distributions = manager.managementSnapshot().standardDistributions
        val installations = listOf("diagnose", "diagnose-plan-provider").map { artifact ->
            val digest = MessageDigest.getInstance("SHA-256")
            assets.open("lsprivilege-plugins/archives/$artifact-1.0.0-android.zip").use { input ->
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
        installations.forEach { manager.setFeatureGloballyEnabled(it, true) }
        manager.putStandardDomain(StandardDomainRecord("default-app-uid", ExecutionDomain.APP_UID, installations), 0)
        val diagnose = installations.single { it.release.artifactId == "diagnose" }
        val actionTag = "plugin.action.${diagnose.release}:${diagnose.archiveSha256}"
        val buildInfo = AppBuildInfo(application.packageName, "device-test", 1, false, "${application.packageName}.fileprovider")
        val container = AppContainer(context, buildInfo, launcher)
        val owner = ContainerUiOwner(container)
        val provider = ViewModelProvider(compose.activity, container.viewModelFactory)
        val main = provider[MainScreenViewModel::class.java]
        val settings = provider[SettingsViewModel::class.java]
        val showApp = mutableStateOf(true)
        val previousOrientation = compose.activity.requestedOrientation
        Log.i(LOG_TAG, "TEST_ROOT=${root.absolutePath}")
        try {
            compose.activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            compose.waitUntil(10_000) {
                compose.activity.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            }
            runBlocking { withTimeout(30_000) { container.initialize() } }
            compose.runOnUiThread {
                settings.setUiMode(UiMode.Material.value)
                main.setSelectedMainPage(2)
            }
            compose.waitUntil(30_000) { main.uiState.value.uiMode == UiMode.Material }
            compose.setContent {
                if (showApp.value) LSPrivilegeAppRoot(owner, buildInfo, main)
            }
            compose.waitUntil(60_000) {
                container.pluginRunState.value.controller.readiness != PluginRunReadiness.Loading
            }
            assertEquals(PluginRunReadiness.NoAttackSelected, container.pluginRunState.value.controller.readiness)
            val entries = container.pluginRunState.value.attacks
            assertEquals(2, entries.size)
            val lifecycle = entries.single { it.exactRef.extensionId == "diagnose.ui-lifecycle" }
            val original = entries.single { it.exactRef != lifecycle.exactRef }
            assertEquals(lifecycle.exactRef.module.plugin, original.exactRef.module.plugin)
            val homeLabel = runBlocking { getString(Res.string.home) }
            val pluginsLabel = runBlocking { getString(Res.string.plugins) }
            val missingTitle = "Configure the lifecycle check"
            val supportedTitle = "Lifecycle check ready"

            listOf(UiMode.Material, UiMode.Miuix).forEach { mode ->
                compose.runOnIdle { settings.setUiMode(mode.value) }
                compose.waitUntil(30_000) { main.uiState.value.uiMode == mode }
                compose.waitForIdle()
                compose.onNodeWithContentDescription(pluginsLabel).performClick()
                awaitPage(main, 2)
                compose.onNodeWithTag("plugin.list").performScrollToNode(hasTestTag(actionTag))
                val openTag = actionTag.replace("plugin.action.", "plugin.open.")
                compose.onNodeWithTag(openTag).assertIsDisplayed()
                val cardBitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
                try {
                    application.cacheDir.resolve("plugin-icon-actions-${mode.value}.png").outputStream().use {
                        cardBitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally { cardBitmap.recycle() }
                compose.onNodeWithTag(openTag).performClick()
                compose.onNodeWithText("diagnose.settings", useUnmergedTree = true).assertIsDisplayed()
                // Send Back to the focused popup window, rather than bypassing it via the Activity dispatcher.
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                compose.waitForIdle()
                compose.onNodeWithText("diagnose.settings", useUnmergedTree = true).assertDoesNotExist()
                compose.onNodeWithTag(actionTag).assertIsDisplayed().performClick()
                compose.onNodeWithTag("action.choice.${entries.indexOf(original)}").assertIsDisplayed()
                compose.onNodeWithTag("action.choice.${entries.indexOf(lifecycle)}").assertIsDisplayed().performClick()

                awaitSelection(container, lifecycle.exactRef)
                awaitPage(main, 1)
                assertDefinition(lifecycle)
                assertEquals(AttackStatusKind.Unavailable, container.pluginRunState.value.status.kind)
                compose.onNodeWithTag(CONFIGURE_TAG).performScrollTo().assertIsDisplayed()

                compose.onNodeWithContentDescription(homeLabel).performClick()
                awaitPage(main, 0)
                assertHomeStatus(missingTitle)
                listOf("home.backend.badge" to listOf("Contribution", lifecycle.name),
                    "home.plugin.badge" to listOf("Plugin", lifecycle.pluginName)).forEach { (tag, texts) ->
                    texts.forEach { text -> compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(tag)),
                        useUnmergedTree = true).assertIsDisplayed() }
                }
                val badgeBitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    application.cacheDir.resolve("home-identity-badges-${mode.value}.png").outputStream().use {
                        badgeBitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally { badgeBitmap.recycle() }
                assertEquals(lifecycle.exactRef, container.pluginRunState.value.selectedAttack)
                compose.onNodeWithTag(HOME_STATUS_TAG).performClick()
                awaitPage(main, 1)
                compose.onNodeWithTag(CONFIGURE_TAG).performScrollTo().performClick()
                compose.waitUntil(10_000) { container.pluginRunState.value.status.kind == AttackStatusKind.Available }

                compose.onNodeWithContentDescription(homeLabel).performClick()
                awaitPage(main, 0)
                assertHomeStatus(supportedTitle)
                val statusBitmap = requireNotNull(InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot())
                try {
                    application.cacheDir.resolve("home-supported-${mode.value}.png").outputStream().use {
                        statusBitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally { statusBitmap.recycle() }
                compose.onNodeWithTag(HOME_STATUS_TAG).performClick()
                awaitPage(main, 1)
                compose.onNodeWithTag(CONFIGURE_TAG).performScrollTo().assertIsDisplayed()
                assertEquals(AttackStatusKind.Available, container.pluginRunState.value.status.kind)
                assertEquals(lifecycle.exactRef, container.pluginRunState.value.selectedAttack)
                assertDefinition(lifecycle)

                compose.onNodeWithTag(DEFINITION_TAG).performScrollTo().performClick()
                compose.waitForIdle()
                val selectorBitmap = requireNotNull(instrumentation.uiAutomation.takeScreenshot())
                try {
                    application.cacheDir.resolve("backend-selection-menu-${mode.value}.png").outputStream().use {
                        selectorBitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                } finally { selectorBitmap.recycle() }
                val fromPlugin = runBlocking { getString(Res.string.run_from_plugin) }
                val optionText = "$fromPlugin: ${original.pluginName} · ${original.versionName} (${original.versionCode})"
                val option = if (mode == UiMode.Material) hasText("${original.name}\n$optionText")
                    else hasText(original.name) and hasText(optionText)
                compose.onNode(option).assertIsDisplayed().performClick()
                awaitSelection(container, original.exactRef)
                awaitPage(main, 1)
                assertDefinition(original)
                assertEquals(AttackStatusKind.Unavailable, container.pluginRunState.value.status.kind)
                assertEquals(PluginRunPhase.Idle, container.pluginRunState.value.controller.phase)
                assertEquals(0, launches.get())
            }
        } finally {
            compose.runOnIdle { showApp.value = false }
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
            compose.activity.requestedOrientation = previousOrientation
            // AppContainer's application scopes keep their directories until the test process exits.
            Log.i(LOG_TAG, "PROCESS_EXIT_CLEANUP_ROOT=${root.absolutePath}")
        }
    }

    private fun awaitPage(main: MainScreenViewModel, page: Int) {
        compose.waitUntil(15_000) { main.selectedMainPage.value == page }
        compose.waitForIdle()
        compose.onNodeWithTag("main.page.$page").assertIsDisplayed()
    }

    private fun awaitSelection(container: AppContainer, exact: ExactExtensionRef) {
        compose.waitUntil(60_000) {
            val state = container.pluginRunState.value
            state.selectedAttack == exact && !state.preparing
        }
        assertEquals(null, container.pluginRunState.value.selectionError)
    }

    private fun assertDefinition(entry: PluginAttackUiEntry) {
        compose.onNodeWithTag(DEFINITION_TAG).performScrollTo().assertIsDisplayed()
        compose.onNode(
            hasText(entry.name, substring = true) and hasAnyAncestor(hasTestTag(DEFINITION_TAG)),
            useUnmergedTree = true,
        ).assertIsDisplayed()
    }

    private fun assertHomeStatus(title: String) {
        compose.onNodeWithTag(HOME_STATUS_TAG).assertIsDisplayed()
        compose.onNode(hasText(title) and hasAnyAncestor(hasTestTag(HOME_STATUS_TAG)), useUnmergedTree = true)
            .assertIsDisplayed()
    }

    private class ContainerUiOwner(private val container: AppContainer) : UiCompositionOwner {
        val openedPages = java.util.concurrent.CopyOnWriteArrayList<org.lsposed.lsprivilege.PreparedPluginUi>()
        @Volatile var lastChoice: org.lsposed.lsprivilege.PluginEntrySelectionRequest? = null
        val selectionSaves = AtomicInteger()
        override val viewModelFactory get() = container.viewModelFactory
        override val createDiagnosticReport get() = container.createDiagnosticReport
        override val diagnosticReportUpload get() = container.diagnosticReportUpload
        @Composable override fun pluginManagementState() = container.pluginManagementState()
        override fun refreshPlugins() = container.refreshPlugins()
        override val pluginUpdatesState get() = container.pluginUpdatesState
        override fun checkPluginUpdates() = container.checkPluginUpdates()
        override val pluginRepositoryState get() = container.pluginRepositoryState
        override fun refreshPluginRepositories() = container.refreshPluginRepositories()
        override suspend fun savePluginRepository(input: org.lsposed.lsprivilege.PluginRepositoryConfigInput) =
            container.savePluginRepository(input)
        override suspend fun deletePluginRepository(repositoryId: String, expectedRevision: Long?) =
            container.deletePluginRepository(repositoryId, expectedRevision)
        override val pluginInstallationState get() = container.pluginInstallationState
        suspend override fun preparePluginInstallation(uri: String) = container.preparePluginInstallation(uri)
        suspend override fun prepareBundledPluginInstallation() = container.prepareBundledPluginInstallation()
        override fun updatePluginInstallationSelection(selection: org.lsposed.lsprivilege.PluginInstallationSelection) = container.updatePluginInstallationSelection(selection)
        suspend override fun checkPluginInstallation() = container.checkPluginInstallation()
        override fun confirmPluginInstallation(acceptRisks: Boolean) = container.confirmPluginInstallation(acceptRisks)
        override fun markPluginInstallationPresented() = container.markPluginInstallationPresented()
        override fun cancelPluginInstallation() = container.cancelPluginInstallation()
        override suspend fun setPluginEnabled(key: String, enabled: Boolean) = container.setPluginEnabled(key, enabled)
        override suspend fun uninstallPlugin(key: String) = container.uninstallPlugin(key)
        override suspend fun openPluginUi(exactRef: ExactExtensionRef) = container.openPluginUi(exactRef).also {
            if (it is org.lsposed.lsprivilege.PluginUiOpenResult.Ready) openedPages += it.page
            if (it is org.lsposed.lsprivilege.PluginUiOpenResult.NeedsSelection) lastChoice = it.request
        }
        override suspend fun pluginEntrySelectionDirectory() = container.pluginEntrySelectionDirectory()
        override suspend fun preparePluginEntrySelection(target: org.lsposed.lsprivilege.PluginEntrySelectionTarget) =
            container.preparePluginEntrySelection(target).also { lastChoice = it.request }
        override suspend fun selectPluginEntryImplementations(
            request: org.lsposed.lsprivilege.PluginEntrySelectionRequest,
            selections: List<org.lsposed.lsprivilege.PluginEntrySelection>,
        ) {
            selectionSaves.incrementAndGet()
            container.selectPluginEntryImplementations(request, selections)
        }
        override val pluginRunState get() = container.pluginRunState
        override suspend fun selectAttack(exactRef: ExactExtensionRef) = container.selectAttack(exactRef)
        @Composable override fun PluginRunPanel(onRunController: (org.lsposed.lsprivilege.PluginRunController) -> Unit) =
            container.PluginRunPanel(onRunController)
    }

    private companion object {
        const val LOG_TAG = "DiagnoseRunPagesTest"
        const val CONFIGURE_TAG = "diagnose.ui-lifecycle.configure"
        const val DEFINITION_TAG = "run.definition.selector"
        const val HOME_STATUS_TAG = "home.run.status"
    }
}
