package org.lsposed.lsprivilege

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.ui.screen.plugin.PluginPage
import org.lsposed.lsprivilege.ui.theme.LSPrivilegeAppTheme
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/** Real bundled Diagnose through the same page callbacks and Host commands in both themes. */
@RunWith(AndroidJUnit4::class)
class DiagnosePluginManagementUiTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun materialManagesTheExactDiagnoseInstallation() = manageExactDiagnose(UiMode.Material)

    @Test
    fun miuixManagesTheExactDiagnoseInstallation() = manageExactDiagnose(UiMode.Miuix)

    @Test
    fun upstreamPagesNavigateWithHostState() = navigatePages(wide = false)

    @Test
    fun upstreamWideRailNavigatesWithHostState() = navigatePages(wide = true)

    @Test
    fun materialSettingsAndThemeKeepHostPreferences() = settingsAndThemeKeepHostPreferences(UiMode.Material)

    @Test
    fun miuixSettingsAndThemeKeepHostPreferences() = settingsAndThemeKeepHostPreferences(UiMode.Miuix)

    @Test
    fun materialInstallationAssistantChecksRealDiagnoseAndCancels() = installationAssistant(UiMode.Material)

    @Test
    fun miuixInstallationAssistantChecksRealDiagnoseAndCancels() = installationAssistant(UiMode.Miuix)

    private fun installationAssistant(mode: UiMode) {
        val app = compose.activity.application as LSPrivilegeApp
        runBlocking { app.container.initialize() }
        app.cancelPluginInstallation()
        val renderer = mutableStateOf(mode)
        val archive = copyDiagnoseArchive(app)
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.lsprivilege.fileprovider", archive).toString()
        try {
            runBlocking { app.preparePluginInstallation(uri) }
            app.pluginInstallationState.value.selections.forEach {
                app.updatePluginInstallationSelection(it.copy(selected = true))
            }
            val candidates = app.pluginInstallationState.value.candidates
            org.junit.Assert.assertTrue(candidates.any { it.coordinate == "org.lsposed.lsprivilege.firstparty:diagnose" })
            compose.setContent {
                val navigator = org.lsposed.lsprivilege.ui.navigation3.rememberNavigator(org.lsposed.lsprivilege.ui.navigation3.Route.Main)
                CompositionLocalProvider(
                    LocalUiCompositionOwner provides app,
                    LocalUiMode provides renderer.value,
                    org.lsposed.lsprivilege.ui.navigation3.LocalNavigator provides navigator,
                    org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit provides
                        if (renderer.value == UiMode.Material) org.lsposed.lsprivilege.plugin.ui.kit.MaterialKit else org.lsposed.lsprivilege.plugin.ui.kit.MiuixKit,
                ) {
                    LSPrivilegeAppTheme(uiMode = renderer.value) {
                        top.yukonga.miuix.kmp.nav.core.NavDisplay(backStack = navigator.backStack, onBack = { navigator.pop() }) {
                            entry<org.lsposed.lsprivilege.ui.navigation3.Route.Main> {
                                org.lsposed.lsprivilege.ui.screen.plugin.PluginInstallationScreen()
                            }
                            entry<org.lsposed.lsprivilege.ui.navigation3.Route.PluginInstallationDetails> { route ->
                                org.lsposed.lsprivilege.ui.screen.plugin.PluginInstallationScreen(detail = route.kind)
                            }
                        }
                    }
                }
            }
            compose.onNode(hasText("Check installation impact") or hasText("检查安装影响")).assertIsDisplayed().assertIsEnabled()
            compose.onNode(hasText("Check installation impact") or hasText("检查安装影响")).performClick()
            compose.waitUntil(30_000) { app.pluginInstallationState.value.phase == PluginInstallationPhase.Checked }
            val checked = requireNotNull(app.pluginInstallationState.value.check)
            org.junit.Assert.assertTrue(checked.materialFailures.isEmpty())
            org.junit.Assert.assertTrue(app.pluginInstallationState.value.canConfirm)
            compose.waitForIdle()
            compose.onNode(hasText("LOCAL_USER", substring = true)).assertDoesNotExist()
            compose.onNodeWithTag("plugin.installation").performScrollToIndex(0)
            requireNotNull(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()).let { bitmap ->
                File(app.cacheDir, "logs/installation-assistant-${mode.value}.png").outputStream().use {
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                bitmap.recycle()
            }
            compose.runOnIdle { renderer.value = if (mode == UiMode.Material) UiMode.Miuix else UiMode.Material }
            compose.waitForIdle()
            org.junit.Assert.assertSame(checked, app.pluginInstallationState.value.check)
            compose.runOnIdle { renderer.value = mode }
            val selections = app.pluginInstallationState.value.selections
            compose.onNodeWithTag("plugin.installation.confirm").assertIsDisplayed()
            compose.onNodeWithTag("plugin.installation").performScrollToNode(hasTestTag("plugin.installation.open.declarations"))
            compose.onNodeWithTag("plugin.installation.open.declarations").performClick()
            compose.onNodeWithTag("plugin.installation.declarations").performScrollToNode(hasText("Back to installation summary") or hasText("返回安装汇总"))
            compose.onNode(hasText("Back to installation summary") or hasText("返回安装汇总")).performClick()
            org.junit.Assert.assertSame(checked, app.pluginInstallationState.value.check)
            assertEquals(selections, app.pluginInstallationState.value.selections)
            compose.onNode(hasText("Back to plugins") or hasText("返回插件")).assertIsDisplayed()
            compose.onNode(hasText("Back to plugins") or hasText("返回插件")).performClick()
            compose.waitUntil(10_000) { app.pluginInstallationState.value.phase == PluginInstallationPhase.Empty }
        } finally {
            app.cancelPluginInstallation()
            archive.delete()
        }
    }

    @Test
    fun materialShowsRealDiagnoseDetails() = pluginDetails(UiMode.Material)

    @Test
    fun miuixShowsRealDiagnoseDetails() = pluginDetails(UiMode.Miuix)

    private fun diagnoseArchive(app: LSPrivilegeApp): Pair<String, org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity> {
        val index = JSONObject(app.assets.open("lsprivilege-plugins/index.json").bufferedReader().use { it.readText() })
            .getJSONArray("archives")
        return (0 until index.length()).map(index::getString).flatMap { asset ->
            java.util.zip.ZipInputStream(app.assets.open(asset)).use { archive ->
                buildList {
                    while (true) {
                        val entry = archive.nextEntry ?: break
                        if (entry.isDirectory || !entry.name.endsWith(".jar")) continue
                        java.util.zip.ZipInputStream(archive.readBytes().inputStream()).use { jar ->
                            while (true) {
                                val member = jar.nextEntry ?: break
                                if (member.name != "META-INF/lsprivilege/plugin.conf") continue
                                val identity = JSONObject(jar.readBytes().toString(Charsets.UTF_8)).getJSONObject("identity")
                                if (identity.getString("authorPackage") == "org.lsposed" &&
                                    identity.getString("groupPackage") == "org.lsposed.lsprivilege.firstparty" &&
                                    identity.getString("id") == "diagnose") add(asset to
                                    org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity(
                                        identity.getString("authorPackage"), identity.getString("groupPackage"),
                                        identity.getString("id"), identity.getLong("versionCode"), identity.getString("contractHash")))
                            }
                        }
                    }
                }
            }
        }.single()
    }

    private fun copyDiagnoseArchive(app: LSPrivilegeApp): File {
        val archive = File.createTempFile("diagnose-page-ui-", ".zip", File(app.cacheDir, "logs").apply { mkdirs() })
        val archivePath = diagnoseArchive(app).first
        app.assets.open(archivePath).use { input ->
            archive.outputStream().use(input::copyTo)
        }
        return archive
    }

    private fun pluginDetails(mode: UiMode) {
        val app = compose.activity.application as LSPrivilegeApp
        runBlocking { app.container.initialize() }
        app.cancelPluginInstallation()
        val archive = copyDiagnoseArchive(app)
        try {
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.lsprivilege.fileprovider", archive).toString()
            runBlocking { app.preparePluginInstallation(uri) }
            val candidate = app.pluginInstallationState.value.candidates.single {
                it.coordinate == "org.lsposed.lsprivilege.firstparty:diagnose"
            }
            app.pluginInstallationState.value.selections.forEach {
                app.updatePluginInstallationSelection(it.copy(selected = it.candidateKey == candidate.key, enabled = false))
            }
            runBlocking {
                app.checkPluginInstallation()
                requireNotNull(app.confirmPluginInstallation(acceptRisks = true)).join()
            }
            org.junit.Assert.assertTrue(app.pluginInstallationState.value.results.single().completed)
            app.cancelPluginInstallation()
            compose.setContent {
                val navigator = org.lsposed.lsprivilege.ui.navigation3.rememberNavigator(org.lsposed.lsprivilege.ui.navigation3.Route.Main)
                CompositionLocalProvider(
                    LocalUiCompositionOwner provides app,
                    LocalUiMode provides mode,
                    org.lsposed.lsprivilege.ui.navigation3.LocalNavigator provides navigator,
                    org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit provides
                        if (mode == UiMode.Material) org.lsposed.lsprivilege.plugin.ui.kit.MaterialKit else org.lsposed.lsprivilege.plugin.ui.kit.MiuixKit,
                ) {
                    LSPrivilegeAppTheme(uiMode = mode) {
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginDetailsScreen(candidate.key)
                    }
                }
            }
            compose.waitForIdle()
            compose.onNodeWithTag("plugin.details.${candidate.key}").assertIsDisplayed()
            compose.onNodeWithTag("plugin.details.tab.0").assertIsDisplayed()
            compose.onNode((hasText("Repository documents and release details are not connected yet.") or
                hasText("仓库自述与发行详情尚未接入。")) and hasAnyAncestor(hasTestTag("plugin.details.tab.0")), useUnmergedTree = true).assertIsDisplayed()
            compose.onNodeWithTag("plugin.action.${candidate.key}").assertDoesNotExist()
            savePageScreenshot(app, "plugin-details-readme-${mode.value}")
            compose.onNode((hasText("Versions") or hasText("版本")) and !hasAnyAncestor(hasTestTag("plugin.details.tab.2"))).performClick()
            compose.onNodeWithTag("plugin.details.tab.1").assertIsDisplayed()
            savePageScreenshot(app, "plugin-details-versions-${mode.value}")
            compose.onNode(hasText("Information") or hasText("信息")).performClick()
            compose.onNode(hasText(candidate.coordinate)).performScrollTo().assertIsDisplayed()
            compose.onNode(hasText("LSPrivilege contributors")).performScrollTo().assertIsDisplayed()
            savePageScreenshot(app, "plugin-details-information-${mode.value}")
            compose.onNode(hasClickAction() and hasAnyAncestor(hasTestTag("plugin.details.technical")))
                .performScrollTo().performClick()
            compose.onNode(hasText(candidate.key)).performScrollTo().assertIsDisplayed()
            savePageScreenshot(app, "plugin-details-technical-${mode.value}")
            compose.onNode((hasText("Versions") or hasText("版本")) and !hasAnyAncestor(hasTestTag("plugin.details.tab.2"))).performClick()
            compose.onNodeWithTag("plugin.details.tab.1").assertIsDisplayed()
            compose.onNode(hasText("Information") or hasText("信息")).performClick()
            compose.onNode(hasText(candidate.key)).assertIsDisplayed()

        } finally {
            app.cancelPluginInstallation()
            archive.delete()
        }
    }

    private fun savePageScreenshot(app: LSPrivilegeApp, name: String) {
        compose.waitForIdle()
        requireNotNull(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()).let { bitmap ->
            File(app.cacheDir, "logs/$name.png").outputStream().use {
                bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
            }
            bitmap.recycle()
        }
    }

    private fun settingsAndThemeKeepHostPreferences(mode: UiMode) {
        val app = compose.activity.application as LSPrivilegeApp
        runBlocking { app.container.initialize() }
        val provider = androidx.lifecycle.ViewModelProvider(compose.activity, app.viewModelFactory)
        val settings = provider[org.lsposed.lsprivilege.ui.viewmodel.SettingsViewModel::class.java]
        val main = provider[org.lsposed.lsprivilege.ui.viewmodel.MainScreenViewModel::class.java]
        val original = settings.uiState.value
        val originalOrientation = compose.activity.requestedOrientation
        val renderer = mutableStateOf(UiMode.Material)
        try {
            compose.activity.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            compose.waitUntil(10_000) { compose.activity.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT }
            compose.runOnIdle {
                settings.setUiMode(UiMode.Material.value)
                settings.setColorMode(org.lsposed.lsprivilege.ui.theme.ColorMode.LIGHT)
                main.setSelectedMainPage(3)
            }
            compose.setContent {
                androidx.compose.runtime.key(renderer.value) {
                    org.lsposed.lsprivilege.ui.LSPrivilegeAppRoot(app, app.buildInfo, main)
                }
            }
            run {
                compose.runOnIdle {
                    settings.setUiMode(mode.value)
                    settings.setColorMode(org.lsposed.lsprivilege.ui.theme.ColorMode.LIGHT)
                    renderer.value = mode
                }
                compose.waitUntil(10_000) { main.uiState.value.uiMode == mode && settings.uiState.value.themeMode == 1 }
                compose.onNode(hasText("Theme") or hasText("主题设置")).performClick()
                if (mode == UiMode.Material) {
                    compose.onAllNodes(hasContentDescription("Dark") or hasContentDescription("深色"))[0].performClick()
                } else {
                    compose.onNode(hasText("Dark") or hasText("深色")).performClick()
                }
                compose.waitUntil(10_000) {
                    org.lsposed.lsprivilege.ui.theme.ColorMode.fromValue(settings.uiState.value.themeMode).isDark
                }
                if (mode == UiMode.Miuix) {
                    compose.waitUntil(10_000) {
                        compose.onAllNodes(
                            androidx.compose.ui.test.isSelected() and ((hasText("Dark") or hasText("深色")) or androidx.compose.ui.test.hasAnyDescendant(hasText("Dark") or hasText("深色")))
                        ).fetchSemanticsNodes().isNotEmpty()
                    }
                }
                compose.waitForIdle()
                val screenshot = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                requireNotNull(screenshot).let { bitmap ->
                    File(app.cacheDir, "logs/theme-${mode.value}.png").apply { requireNotNull(parentFile).mkdirs() }.outputStream().use {
                        bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    bitmap.recycle()
                }
            }
        } finally {
            compose.runOnIdle {
                settings.setUiMode(original.uiMode)
                settings.setColorMode(org.lsposed.lsprivilege.ui.theme.ColorMode.fromValue(original.themeMode))
            }
            compose.waitUntil(10_000) {
                settings.uiState.value.uiMode == original.uiMode && settings.uiState.value.themeMode == original.themeMode
            }
            compose.activity.requestedOrientation = originalOrientation
        }
    }

    private fun navigatePages(wide: Boolean) {
        val app = compose.activity.application as LSPrivilegeApp
        val previousOrientation = compose.activity.requestedOrientation
        val theme = mutableStateOf(if (wide) UiMode.Miuix else UiMode.Material)
        val selectedPage = java.util.concurrent.atomic.AtomicInteger(0)
        val snapshot = AtomicReference<PluginManagementUiState>()
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        try {
            compose.activity.requestedOrientation = if (wide) android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                else android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            compose.waitUntil(10_000) {
                compose.activity.resources.configuration.orientation == if (wide) android.content.res.Configuration.ORIENTATION_LANDSCAPE
                    else android.content.res.Configuration.ORIENTATION_PORTRAIT
            }
            compose.setContent {
                androidx.compose.runtime.key(theme.value) {
                    val navigator = org.lsposed.lsprivilege.ui.navigation3.rememberNavigator(
                        org.lsposed.lsprivilege.ui.navigation3.Route.Main)
                    CompositionLocalProvider(
                        LocalUiCompositionOwner provides app,
                        LocalUiMode provides theme.value,
                        org.lsposed.lsprivilege.ui.navigation3.LocalNavigator provides navigator,
                    ) {
                        LSPrivilegeAppTheme(uiMode = theme.value) {
                            snapshot.set(app.pluginManagementState())
                            top.yukonga.miuix.kmp.nav.core.NavDisplay(
                                backStack = navigator.backStack,
                                onBack = { navigator.pop() },
                            ) {
                                entry<org.lsposed.lsprivilege.ui.navigation3.Route.Main> {
                                    org.lsposed.lsprivilege.ui.MainScreen(
                                        appBuildInfo = AppBuildInfo(app.packageName, info.versionName.orEmpty(),
                                            info.longVersionCode, false, "${app.packageName}.lsprivilege.fileprovider"),
                                        onPageChanged = selectedPage::set,
                                    )
                                }
                            }
                        }
                    }
                }
            }
            for (mode in if (wide) listOf(UiMode.Miuix) else listOf(UiMode.Material, UiMode.Miuix)) {
                compose.runOnIdle { theme.value = mode }
                compose.waitUntil(10_000) { selectedPage.get() == 0 && snapshot.get() is PluginManagementUiState.Ready }
                compose.onNodeWithTag("main.page.0").assertIsDisplayed()
                if (mode == UiMode.Material) {
                    compose.onNodeWithTag("main.nav.plugins").performClick()
                } else if (wide) {
                    compose.onNode((hasText("Plugins") or hasContentDescription("Plugins") or hasText("插件") or hasContentDescription("插件")) and androidx.compose.ui.test.hasClickAction()).performClick()
                } else {
                    compose.onNodeWithTag("main.nav.bar").performTouchInput {
                        click(androidx.compose.ui.geometry.Offset(width * 0.625f, height / 2f))
                    }
                }
                compose.waitUntil(10_000) { selectedPage.get() == 2 }
                compose.onNodeWithTag("main.page.2").assertIsDisplayed()
                if (mode == UiMode.Miuix) {
                    compose.onNode(hasContentDescription("Sort plugins") or hasContentDescription("插件排序")).performClick()
                    compose.onNode(hasText("Action first") or hasText("操作优先")).assertIsDisplayed().performClick()
                }
                val diagnose = (snapshot.get() as PluginManagementUiState.Ready).plugins.first {
                    it.coordinate == "org.lsposed.lsprivilege.firstparty:diagnose"
                }
                compose.onNodeWithTag("plugin.list").performScrollToNode(hasTestTag("plugin.card.${diagnose.key}"))
                compose.onNodeWithTag("plugin.card.${diagnose.key}").assertIsDisplayed()
                compose.runOnIdle { app.refreshPlugins() }
                compose.waitUntil(10_000) {
                    (snapshot.get() as? PluginManagementUiState.Ready)?.let { !it.refreshing } == true
                }
                assertEquals(diagnose.key, (snapshot.get() as PluginManagementUiState.Ready).plugins.single { it.key == diagnose.key }.key)
            }
        } finally {
            compose.activity.requestedOrientation = previousOrientation
        }
    }

    private fun manageExactDiagnose(theme: UiMode) {
        val app = compose.activity.application as LSPrivilegeApp
        val mode = mutableStateOf(theme)
        val snapshot = AtomicReference<PluginManagementUiState>()
        compose.activity.setShowWhenLocked(true)
        compose.activity.setTurnScreenOn(true)
        compose.setContent {
            val navigator = org.lsposed.lsprivilege.ui.navigation3.rememberNavigator(
                org.lsposed.lsprivilege.ui.navigation3.Route.Main,
            )
            CompositionLocalProvider(
                LocalUiCompositionOwner provides app,
                LocalUiMode provides mode.value,
                org.lsposed.lsprivilege.ui.navigation3.LocalNavigator provides navigator,
                org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit provides if (mode.value == UiMode.Miuix)
                    org.lsposed.lsprivilege.plugin.ui.kit.MiuixKit else org.lsposed.lsprivilege.plugin.ui.kit.MaterialKit,
            ) {
                LSPrivilegeAppTheme(uiMode = mode.value) {
                    snapshot.set(app.pluginManagementState())
                    top.yukonga.miuix.kmp.nav.core.NavDisplay(
                        backStack = navigator.backStack,
                        onBack = { navigator.pop() },
                    ) {
                        entry<org.lsposed.lsprivilege.ui.navigation3.Route.Main> { PluginPage(0.dp) }
                        entry<org.lsposed.lsprivilege.ui.navigation3.Route.PluginDetails> { route ->
                            org.lsposed.lsprivilege.ui.screen.plugin.PluginDetailsScreen(route.pluginKey)
                        }
                    }
                }
            }
        }
        val (archivePath, release) = diagnoseArchive(app)
        fun diagnose(): ManagedPluginUi? = (snapshot.get() as? PluginManagementUiState.Ready)?.plugins
            ?.singleOrNull { it.identity.release == release }
        compose.waitUntil(30_000) { diagnose() != null }
        val original = requireNotNull(diagnose())
        val archive = File.createTempFile("diagnose-ui-", ".zip", File(app.cacheDir, "logs").apply { mkdirs() })
        app.assets.open(archivePath).use { input -> archive.outputStream().use(input::copyTo) }
        val uri = FileProvider.getUriForFile(app, "${app.packageName}.lsprivilege.fileprovider", archive).toString()
        try {
            runBlocking {
                app.preparePluginInstallation(uri)
                app.pluginInstallationState.value.selections.forEach { app.updatePluginInstallationSelection(it.copy(selected = true)) }
                app.checkPluginInstallation()
                requireNotNull(app.confirmPluginInstallation(acceptRisks = true)).let { it.join() }
                app.cancelPluginInstallation()
                app.setPluginEnabled(original.key, false)
            }
            compose.waitUntil(10_000) { diagnose()?.let { !it.enabled && !it.withdrawn } == true }
            compose.onNodeWithTag("plugin.list").performScrollToNode(hasTestTag("plugin.card.${original.key}"))
            compose.onNodeWithTag("plugin.card.${original.key}").performClick()
            compose.onNodeWithTag("plugin.details.${original.key}").assertIsDisplayed()
            compose.onNode(hasText("Information") or hasText("信息")).performClick()
            compose.onNode(hasText(original.coordinate) and hasAnyAncestor(hasTestTag("plugin.details.${original.key}")),
                useUnmergedTree = true).assertIsDisplayed()
            compose.onNode(hasContentDescription("Back") or hasContentDescription("返回")).performClick()
            compose.onNodeWithTag("plugin.list").assertIsDisplayed()
            compose.onNodeWithTag("plugin.list").performScrollToNode(hasTestTag("plugin.toggle.${original.key}"))
            compose.onNodeWithTag("plugin.toggle.${original.key}").performClick()
            compose.waitUntil(10_000) { diagnose()?.enabled == true }
            assertEquals(original.key, requireNotNull(diagnose()).key)
            compose.onNodeWithTag("plugin.list").performScrollToNode(hasTestTag("plugin.toggle.${original.key}"))
            compose.onNodeWithTag("plugin.toggle.${original.key}").performClick()
            compose.waitUntil(10_000) { diagnose()?.enabled == false }
            compose.onNodeWithTag("plugin.list").performScrollToNode(hasTestTag("plugin.uninstall.${original.key}"))
            compose.onNodeWithTag("plugin.uninstall.${original.key}").performClick()
            compose.onNode(hasText(app.getString(android.R.string.ok))).performClick()
            compose.waitUntil(10_000) { diagnose()?.withdrawn == true }
            compose.onNodeWithTag("plugin.card.${original.key}", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("plugin.toggle.${original.key}", useUnmergedTree = true).assertDoesNotExist()
            compose.onNodeWithTag("plugin.uninstall.${original.key}", useUnmergedTree = true).assertDoesNotExist()
        } finally {
            runBlocking {
                app.preparePluginInstallation(uri)
                app.pluginInstallationState.value.selections.forEach { app.updatePluginInstallationSelection(it.copy(selected = true)) }
                app.checkPluginInstallation()
                requireNotNull(app.confirmPluginInstallation(acceptRisks = true)).let { it.join() }
                app.cancelPluginInstallation()
                if (original.withdrawn) app.uninstallPlugin(original.key)
                else app.setPluginEnabled(original.key, original.enabled)
            }
            archive.delete()
        }
    }
}
