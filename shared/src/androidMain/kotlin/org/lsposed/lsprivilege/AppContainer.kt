package org.lsposed.lsprivilege

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModelProvider
import org.lsposed.lsprivilege.data.device.AndroidDeviceStatusAdapter
import org.lsposed.lsprivilege.data.diagnostics.AndroidDiagnosticReportBuilder
import org.lsposed.lsprivilege.data.logging.AndroidLogProducts
import org.lsposed.lsprivilege.data.finish.DataStoreFinishRepository
import org.lsposed.lsprivilege.data.payload.DataStorePayloadRepository
import org.lsposed.lsprivilege.data.privilege.AndroidPrivilegeAdapter
import org.lsposed.lsprivilege.data.rootscript.PreviewRootScriptPublisher
import org.lsposed.lsprivilege.data.rootscript.RootScriptArtifactPublisher
import org.lsposed.lsprivilege.data.settings.DataStoreAppSelectionRepository
import org.lsposed.lsprivilege.data.settings.DataStoreOperationalPreferencesRepository
import org.lsposed.lsprivilege.data.settings.DataStoreUiPreferencesRepository
import org.lsposed.lsprivilege.data.update.DisabledAppUpdateAdapter
import org.lsposed.lsprivilege.domain.device.ReadDeviceStatusUseCase
import org.lsposed.lsprivilege.domain.diagnostics.CreateDiagnosticReportUseCase
import org.lsposed.lsprivilege.domain.finish.ReadFinishSettingsUseCase
import org.lsposed.lsprivilege.domain.finish.SaveFinishSettingsUseCase
import org.lsposed.lsprivilege.domain.payload.ReadPayloadEditorUseCase
import org.lsposed.lsprivilege.domain.payload.SavePayloadEditorUseCase
import org.lsposed.lsprivilege.domain.run.PreviewRootScriptUseCase
import org.lsposed.lsprivilege.logging.runtime.Log4jRuntime
import org.lsposed.lsprivilege.domain.privilege.ObservePrivilegeUseCase
import org.lsposed.lsprivilege.domain.privilege.RefreshPrivilegeUseCase
import org.lsposed.lsprivilege.domain.privilege.SelectPrivilegeExecutorUseCase
import org.lsposed.lsprivilege.domain.settings.ObserveUiPreferencesUseCase
import org.lsposed.lsprivilege.domain.settings.ImportTerminalFontUseCase
import org.lsposed.lsprivilege.domain.settings.ObserveOperationalPreferencesUseCase
import org.lsposed.lsprivilege.domain.settings.SaveUiPreferencesUseCase
import org.lsposed.lsprivilege.domain.settings.SaveOperationalPreferencesUseCase
import org.lsposed.lsprivilege.domain.settings.SelectLogExportDirectoryUseCase
import org.lsposed.lsprivilege.domain.settings.SetNavigationRailExpandedUseCase
import org.lsposed.lsprivilege.domain.update.CheckAppUpdateUseCase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * Application-scoped composition root for Clean Architecture adapters and use cases.
 *
 * @param context Application context used to construct Android data adapters once.
 * @property viewModelFactory Factory that injects the settings and device-domain use cases.
 * @note Physical adapter lifetime equals the application process; presentation never constructs it directly.
 * The configured Log4j2 runtime owns Host log processing; execution and source owners retain their own facts.
 */
class AppContainer(
    context: Context,
    private val buildInfo: AppBuildInfo,
) {
    private val applicationContext = context.applicationContext
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    internal val plugins = org.lsposed.lsprivilege.plugin.host.osgi.AndroidStandardPluginHost(applicationContext,
        org.lsposed.lsprivilege.plugin.host.PluginManager(applicationContext.noBackupFilesDir.toPath().resolve("plugin-runtime"),
            org.lsposed.lsprivilege.data.plugin.androidPluginHostCompatibility()))
    private val logProducts = AndroidLogProducts.forApplication(applicationContext)
    init {
        check(Application.getProcessName() == applicationContext.packageName) {
            "AppContainer is restricted to the main application process"
        }
        Log4jRuntime.start(logProducts.appenders())
    }
    private val appSelectionRepository = DataStoreAppSelectionRepository.create(
        applicationContext,
        applicationScope,
    )

    @Composable
    fun PluginRunPanel(onRunController: (PluginRunController) -> Unit) {
        val state by plugins.management.collectAsStateWithLifecycle()
        val detail = when (state) {
            is org.lsposed.lsprivilege.plugin.host.osgi.StandardHostManagement.Loading -> "Loading plugin management…"
            is org.lsposed.lsprivilege.plugin.host.osgi.StandardHostManagement.Failed -> (state as org.lsposed.lsprivilege.plugin.host.osgi.StandardHostManagement.Failed).detail
            is org.lsposed.lsprivilege.plugin.host.osgi.StandardHostManagement.Available -> "Standard Run/Attack panel is not integrated yet"
        }
        SideEffect { onRunController(PluginRunController(PluginRunReadiness.Unavailable, PluginRunPhase.Idle, detail)) }
    }

    /** Non-UI ordinary-object entry. The caller owns the attempt before input/framework side effects. */
    fun preparePluginCaller(domainId: String, expectedRevision: Long? = null) = plugins.prepareCaller(domainId, expectedRevision)

    /** Non-UI standard import; URI reads and installation storage work stay off the calling dispatcher. */
    suspend fun installPluginDistribution(uri: android.net.Uri, expectedLength: Long? = null, expectedSha256: String? = null) =
        withContext(Dispatchers.IO) { plugins.installDistribution(uri, expectedLength, expectedSha256) }

    fun refreshPlugins() { applicationScope.launch { plugins.refreshManagement() } }

    init { refreshPlugins() }

    private val uiPreferencesRepository = DataStoreUiPreferencesRepository.create(
        applicationContext,
        applicationScope,
    )
    private val operationalPreferencesAdapter = DataStoreOperationalPreferencesRepository.create(
        applicationContext,
        applicationScope,
    )
    private val observeUiPreferences = ObserveUiPreferencesUseCase(uiPreferencesRepository)
    private val observeOperationalPreferences = ObserveOperationalPreferencesUseCase(
        operationalPreferencesAdapter,
    )
    private val saveUiPreferences = SaveUiPreferencesUseCase(uiPreferencesRepository)
    private val saveOperationalPreferences = SaveOperationalPreferencesUseCase(
        operationalPreferencesAdapter,
    )
    private val importTerminalFont = ImportTerminalFontUseCase(operationalPreferencesAdapter)
    private val selectLogExportDirectory = SelectLogExportDirectoryUseCase(
        operationalPreferencesAdapter,
    )
    private val setNavigationRailExpanded = SetNavigationRailExpandedUseCase(uiPreferencesRepository)
    private val privilegeAdapter = AndroidPrivilegeAdapter(applicationContext, appSelectionRepository)
    private val observePrivilege = ObservePrivilegeUseCase(privilegeAdapter)
    private val refreshPrivilege = RefreshPrivilegeUseCase(privilegeAdapter)
    private val selectPrivilegeExecutor = SelectPrivilegeExecutorUseCase(privilegeAdapter)
    private val deviceStatusAdapter = AndroidDeviceStatusAdapter()
    private val readDeviceStatus = ReadDeviceStatusUseCase(deviceStatusAdapter)
    private val checkAppUpdate = CheckAppUpdateUseCase(DisabledAppUpdateAdapter())
    private val payloadRepository = DataStorePayloadRepository.create(applicationContext, applicationScope)
    private val finishRepository = DataStoreFinishRepository.create(applicationContext, applicationScope)
    private val diagnosticReportAdapter = AndroidDiagnosticReportBuilder(
        context = context,
        buildInfo = buildInfo,
        runState = { logProducts.projection.state.value },
        runLog = logProducts::latestPrivatePrefix,
    )
    private val readFinishSettings = ReadFinishSettingsUseCase(finishRepository)
    private val saveFinishSettings = SaveFinishSettingsUseCase(finishRepository)
    private val readPayloadEditor = ReadPayloadEditorUseCase(payloadRepository)
    private val savePayloadEditor = SavePayloadEditorUseCase(payloadRepository)

    /** Application diagnostic report command used by presentation save/share actions. */
    val createDiagnosticReport = CreateDiagnosticReportUseCase(diagnosticReportAdapter)

    private val initialization = applicationScope.async(start = CoroutineStart.LAZY) {
        uiPreferencesRepository.awaitInitial()
        operationalPreferencesAdapter.awaitInitial()
        appSelectionRepository.awaitInitial()
        privilegeAdapter.refresh()
    }

    /** Waits the sole application-scoped initialization task without duplicating it across Activities. */
    suspend fun initialize() = initialization.await()

    val viewModelFactory: ViewModelProvider.Factory = AndroidViewModelFactoryAdapter(AppViewModelFactory(
        observeUiPreferences = observeUiPreferences,
        observeOperationalPreferences = observeOperationalPreferences,
        saveUiPreferences = saveUiPreferences,
        saveOperationalPreferences = saveOperationalPreferences,
        importTerminalFont = importTerminalFont,
        selectLogExportDirectory = selectLogExportDirectory,
        setNavigationRailExpanded = setNavigationRailExpanded,
        readDeviceStatus = readDeviceStatus,
        checkAppUpdate = checkAppUpdate,
        observePrivilege = observePrivilege,
        refreshPrivilege = refreshPrivilege,
        selectPrivilegeExecutor = selectPrivilegeExecutor,
        readFinishSettings = readFinishSettings,
        saveFinishSettings = saveFinishSettings,
        readPayloadEditor = readPayloadEditor,
        savePayloadEditor = savePayloadEditor,
        previewRootScript = PreviewRootScriptUseCase(
            previewPort = PreviewRootScriptPublisher(
                previewRoot = java.io.File(applicationContext.filesDir, "root-script-preview"),
                publisher = RootScriptArtifactPublisher(org.lsposed.lsprivilege.core.rootscript.RootScriptRenderer()),
            ),
        ),
        appVersionName = buildInfo.versionName,
        appVersionCode = buildInfo.versionCode,
        isPrBuild = buildInfo.isPrBuild,
    ))
}
