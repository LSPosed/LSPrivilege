package org.lsposed.lsprivilege.data.plugin

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.nio.file.Files
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.*
import org.lsposed.lsprivilege.domain.finish.*
import org.lsposed.lsprivilege.domain.payload.*
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.component.RunActionBar
import org.lsposed.lsprivilege.plugin.ui.kit.*
import org.lsposed.lsprivilege.ui.theme.LSPrivilegeAppTheme

/** Exercises the real Run panel/Container chain. Installation-page coverage remains in DiagnosePluginManagementUiTest. */
@RunWith(AndroidJUnit4::class)
class DiagnoseAppContainerRunOwnerDeviceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test fun realDiagnoseRunsFrozenScriptsInWorkerAndKeepsBothThemeResults() = runDiagnose(cancel = false)

    @Test fun cancellingRealShortScriptWaitsForNativeDrainAndWorkerExit() = runDiagnose(cancel = true)

    private fun runDiagnose(cancel: Boolean) {
        val application = compose.activity.applicationContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-business-").toRealPath().toFile()
        val context = object : ContextWrapper(application) {
            override fun getApplicationContext(): Context = this
            override fun registerComponentCallbacks(callback: android.content.ComponentCallbacks) = application.registerComponentCallbacks(callback)
            override fun unregisterComponentCallbacks(callback: android.content.ComponentCallbacks) = application.unregisterComponentCallbacks(callback)
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getFilesDir() = root.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = root.resolve("cache").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").resolve(type.orEmpty()).apply { mkdirs() }
        }
        val payloadFile = root.resolve("payload.sh").apply {
            writeText("#!/system/bin/sh\nprintf 'diagnose-payload 中文诊断 pid=%s uid=%s\\n' \"$$\" \"$(id -u)\"\n" +
                if (cancel) "sleep 3\n" else "")
        }
        val finishFile = root.resolve("finish.sh").apply { writeText("#!/system/bin/sh\nprintf 'diagnose-finish 中文完成\\n'\n") }
        val payload = PayloadDefinition(items = listOf(PayloadSlot("probe", PayloadKind.Command,
            scriptMode = 1, scriptUri = payloadFile.toURI().toString())))
        val finish = FinishDefinition(listOf(FinishItemDefinition("finish", FinishKind.Script,
            FinishSeverity.Normal, true, finishFile.toURI().toString())))
        val datastore = context.filesDir.resolve("datastore").apply { mkdirs() }
        datastore.resolve("payload.json").writeText(Json.encodeToString(PayloadDefinition.serializer(), payload))
        datastore.resolve("finish.json").writeText(Json.encodeToString(FinishDefinition.serializer(), finish))

        val workerLauncher = org.lsposed.lsprivilege.data.runhost.client.AndroidPluginRunLauncher(application)
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
        AndroidPluginHostBootstrap(context, workerLauncher).importBundled()
        val installation = manager.managementSnapshot().standardPlugins.keys.single { it.release.id == "diagnose" }
        manager.setFeatureGloballyEnabled(installation, true)
        manager.putStandardDomain(StandardDomainRecord("default-app-uid", ExecutionDomain.APP_UID, setOf(installation)), 0)
        val container = AppContainer(context,
            AppBuildInfo(application.packageName, "device-test", 1, false, "${application.packageName}.fileprovider"), workerLauncher)
        val mode = mutableStateOf(UiMode.Material)
        val controller = mutableStateOf<PluginRunController?>(null)
        val shown = mutableStateOf(true)
        val locales = android.os.LocaleList.getDefault()
        try {
            android.os.LocaleList.setDefault(android.os.LocaleList(java.util.Locale.ENGLISH))
            compose.setContent {
                if (shown.value) CompositionLocalProvider(LocalUiMode provides mode.value,
                    LocalUiKit provides if (mode.value == UiMode.Material) MaterialKit else MiuixKit) {
                    LSPrivilegeAppTheme(uiMode = mode.value) {
                        Column {
                            container.PluginRunPanel { controller.value = it }
                            RunActionBar("Run Diagnose", controller.value?.canRequestRun == true, 0.dp,
                                { controller.value?.requestRunIfReady() }, Modifier.testTag("diagnose.run"))
                        }
                        container.PluginRunDialog()
                    }
                }
            }
            compose.waitUntil(60_000) { container.pluginRunState.value.attacks.size == 1 &&
                container.pluginRunState.value.controller.readiness != PluginRunReadiness.Loading }
            if (container.pluginRunState.value.controller.readiness != PluginRunReadiness.Ready) {
                val exact = container.pluginRunState.value.attacks.single().exactRef
                assertEquals(PluginAttackSelectionResult.Selected, runBlocking { container.selectAttack(exact) })
            }
            compose.waitUntil(30_000) { controller.value?.canRequestRun == true }
            compose.onNodeWithTag("diagnose.label").performTextReplacement("Real Diagnose")
            @Suppress("UNCHECKED_CAST")
            val presented = container.javaClass.getDeclaredField("presentedContext").apply { isAccessible = true }
                .get(container) as MutableStateFlow<AttackRuntimeHandle<*>?>
            val original = requireNotNull(presented.value)
            val definition = original.definition
            compose.onNodeWithText("Run Diagnose").performClick()
            compose.waitUntil(60_000) { original.infrastructureFailure != null ||
                compose.onAllNodesWithText("shell: diagnose-payload", substring = true).fetchSemanticsNodes().isNotEmpty() }
            original.infrastructureFailure?.let {
                android.util.Log.e("DiagnoseDeviceTest", "Diagnose failed before payload", it)
                throw AssertionError("Diagnose failed before payload", it)
            }
            if (cancel) compose.onNodeWithText("Stop").performClick()
            compose.waitUntil(60_000) { container.pluginRunState.value.controller.phase != PluginRunPhase.Running }
            assertSame(original, presented.value)
            assertSame(definition, presented.value!!.definition)
            if (cancel) {
                assertEquals(PluginRunPhase.InfrastructureFailure, container.pluginRunState.value.controller.phase)
                assertNull(original.outcome)
            } else {
                assertEquals(original.infrastructureFailure?.message, PluginRunPhase.Outcome, container.pluginRunState.value.controller.phase)
                val result = requireNotNull(original.outcome)
                fun field(name: String) = result.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(result)
                assertEquals("Real Diagnose", field("label"))
                assertEquals(android.os.Process.myPid(), field("appPid"))
                assertNotEquals(android.os.Process.myPid(), field("workerPid"))
                assertEquals(android.os.Process.myUid(), field("workerUid"))
                val reportState = definition.javaClass.getDeclaredField("report").apply { isAccessible = true }
                    .get(definition) as androidx.compose.runtime.State<*>
                assertEquals(result, reportState.value)
                assertEquals(android.os.Process.myPid(), definition.javaClass.getDeclaredField("callbackPid").apply { isAccessible = true }.get(definition))
                for (theme in listOf(UiMode.Material, UiMode.Miuix)) {
                    compose.runOnIdle { mode.value = theme }
                    compose.onNodeWithTag("diagnose.progress").assertIsDisplayed()
                    for (stage in listOf("native", "handoff", "payload", "finish", "cleanup")) {
                        compose.onNodeWithTag("diagnose.stage.$stage").assertTextContains("$stage: PASS", substring = true)
                    }
                    compose.onNodeWithText("shell: diagnose-payload 中文诊断", substring = true).assertExists()
                    compose.onNodeWithText("shell: diagnose-finish 中文完成", substring = true).assertExists()
                    val screenshot = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
                    application.filesDir.resolve("diagnose-${theme.name}.png").outputStream().use {
                        screenshot.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                    }
                    screenshot.recycle()
                }
                val worker = field("workerPid") as Int
                val gone = runCatching { android.system.Os.kill(worker, 0) }.exceptionOrNull()
                assertTrue(gone is android.system.ErrnoException && gone.errno == android.system.OsConstants.ESRCH)
            }
        } finally {
            android.os.LocaleList.setDefault(locales)
            compose.runOnIdle { shown.value = false }
            runBlocking { when (val state = container.pluginHostState.value) {
                is PluginHostBootstrapState.Ready -> state.runtime.closeAndJoin()
                is PluginHostBootstrapState.NoAttackSelected -> state.runtime.closeAndJoin()
                else -> Unit
            } }
            workerLauncher.close()
        }
    }
}
