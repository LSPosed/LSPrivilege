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
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.ui.viewmodel.MainScreenViewModel
import org.lsposed.lsprivilege.ui.viewmodel.SettingsViewModel

@RunWith(AndroidJUnit4::class)
class DiagnoseRunPagesDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<SharedComposeTestActivity>()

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
        val identities = installed.flatMap { archive -> archive.releases.map { InstalledFeatureIdentity( it.identity) } }
        val diagnoseSha = context.assets.open("lsprivilege-plugins/archives/diagnose-1.0.0-android.zip").use {
            MessageDigest.getInstance("SHA-256").digest(it.readBytes()).joinToString("") { byte -> "%02x".format(byte) }
        }
        val diagnose = identities.distinct().single { it.release.id == "diagnose" }
        val key = diagnose.release.toString()
        // A rejected archive with readable release fields, through the original inventory and UI projection.
        val rejectedAddress = "a".repeat(64)
        val rejectedDirectory = Files.createDirectory(store.resolve("distributions").resolve(rejectedAddress))
        context.assets.open("lsprivilege-plugins/archives/diagnose-1.0.0-android.zip").use { input ->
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
        @Composable override fun pluginRunState() = container.pluginRunState()
        override suspend fun selectAttack(exactRef: ExactExtensionRef) = container.selectAttack(exactRef)
        @Composable override fun PluginRunPanel(onRunController: (org.lsposed.lsprivilege.PluginRunController) -> Unit) =
            container.PluginRunPanel(onRunController)
    @Composable override fun PluginRunDialog() = container.PluginRunDialog()
    }

    private companion object {
        const val LOG_TAG = "DiagnoseRunPagesTest"
        const val DEFINITION_TAG = "run.definition.selector"
        const val HOME_STATUS_TAG = "home.run.status"
    }
}
