package org.lsposed.lsprivilege

import android.app.Application
import android.content.Context
import androidx.lifecycle.ViewModelProvider
import org.lsposed.lsprivilege.data.device.AndroidDeviceStatusAdapter
import org.lsposed.lsprivilege.data.diagnostics.AndroidDiagnosticReportBuilder
import org.lsposed.lsprivilege.data.logging.AndroidLogProducts
import org.lsposed.lsprivilege.data.finish.DataStoreFinishRepository
import org.lsposed.lsprivilege.data.payload.DataStorePayloadRepository
import org.lsposed.lsprivilege.data.plugin.AndroidPluginHostBootstrap
import org.lsposed.lsprivilege.data.plugin.PluginHostBootstrapState
import org.lsposed.lsprivilege.data.plugin.PluginAttackSelectionUiState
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
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.host.PluginRunLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.SideEffect
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.lsposed.lsprivilege.shared.generated.resources.Res
import org.lsposed.lsprivilege.shared.generated.resources.run_attack_none_available
import org.lsposed.lsprivilege.shared.generated.resources.run_attack_select
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import org.lsposed.lsprivilege.plugin.host.PluginManagementSnapshot
import org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic
import org.lsposed.lsprivilege.plugin.host.FeatureManagementState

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
    pluginRunLauncher: PluginRunLauncher,
) {
    internal val pluginHostState = MutableStateFlow<PluginHostBootstrapState>(PluginHostBootstrapState.Loading)
    private val applicationContext = context.applicationContext
    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pluginHostBootstrap = AndroidPluginHostBootstrap(applicationContext, pluginRunLauncher)
    private val logProducts = AndroidLogProducts.forApplication(applicationContext)
    private val managementState = MutableStateFlow<PluginManagementUiState>(PluginManagementUiState.Loading)

    @Composable
    fun pluginManagementState(): PluginManagementUiState {
        val state by managementState.collectAsStateWithLifecycle()
        return state
    }

    fun refreshPlugins() {
        val previous = managementState.value
        if (previous == PluginManagementUiState.Loading ||
            (previous as? PluginManagementUiState.Ready)?.refreshing == true) return
        val refreshing = (previous as? PluginManagementUiState.Ready)?.copy(refreshing = true)
            ?: PluginManagementUiState.Loading
        if (!managementState.compareAndSet(previous, refreshing)) return
        applicationScope.launch {
            loadPluginManagement()
        }
    }

    suspend fun installPlugin(uri: String) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val caller = kotlinx.coroutines.currentCoroutineContext()
        pluginHostBootstrap.installPlugin(uri) { !caller[kotlinx.coroutines.Job]!!.isActive }
        managementState.value = pluginHostBootstrap.managementSnapshot().toManagementUiState()
    }

    suspend fun setPluginEnabled(key: String, enabled: Boolean) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        pluginHostBootstrap.setPluginEnabled(key, enabled)
        managementState.value = pluginHostBootstrap.managementSnapshot().toManagementUiState()
    }

    suspend fun uninstallPlugin(key: String) = kotlinx.coroutines.withContext(Dispatchers.IO) {
        pluginHostBootstrap.uninstallPlugin(key)
        managementState.value = pluginHostBootstrap.managementSnapshot().toManagementUiState()
    }

    private fun loadPluginManagement(): PluginManagementUiState {
        val state = try {
            pluginHostBootstrap.importBundled()
            pluginHostBootstrap.managementSnapshot().toManagementUiState()
        } catch (failure: Throwable) {
            PluginManagementUiState.Unavailable(failure.message ?: failure.javaClass.simpleName)
        }
        managementState.value = state
        return state
    }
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
        val state by pluginHostState.collectAsStateWithLifecycle()
        when (val current = state) {
            PluginHostBootstrapState.Loading -> {
                SideEffect { onRunController(PluginRunController(PluginRunReadiness.Loading, PluginRunPhase.Idle)) }
                Text("Loading plugins…")
            }
            is PluginHostBootstrapState.Unavailable -> {
                SideEffect {
                    onRunController(PluginRunController(PluginRunReadiness.Unavailable, PluginRunPhase.Idle, current.reason))
                }
                Text("Plugin host unavailable: ${current.reason}")
            }
            is PluginHostBootstrapState.NoAttackSelected -> {
                val selection = PluginAttackSelectionUiState(current.runtime.attacks.entries())
                SideEffect {
                    onRunController(PluginRunController(PluginRunReadiness.NoAttackSelected, PluginRunPhase.Idle))
                }
                Column {
                    Text(stringResource(Res.string.run_attack_select))
                    if (selection.isEmpty) {
                        Text(stringResource(Res.string.run_attack_none_available))
                    } else {
                        selection.entries.forEach { entry ->
                            TextButton(modifier = Modifier.testTag("plugin.attack.candidate"), onClick = {
                                selectAttack(current.runtime, selection.requireCandidate(entry.exactRef).exactRef)
                            }) {
                                Text(selection.label(entry))
                            }
                        }
                    }
                }
            }
            is PluginHostBootstrapState.Ready -> {
                var generation by remember(current.runtime) { mutableIntStateOf(0) }
                val handle = remember(current.runtime, generation) {
                    current.runtime.attacks.open(requireNotNull(current.runtime.activation).attack)
                }
                DisposableEffect(handle) {
                    onDispose { applicationScope.launch { handle.close() } }
                }
                var phase by remember(handle) {
                    mutableStateOf(PluginRunPhase.Idle)
                }
                val outcome = handle.outcomeState.value
                val infrastructureFailure = handle.infrastructureFailureState.value
                val inputFailure = handle.inputFailureState.value
                val selectedProfileRef = handle.selectedProfileState.value
                val selectedProfile = handle.selectedProfile
                androidx.compose.runtime.LaunchedEffect(handle, outcome, infrastructureFailure, inputFailure) {
                    when {
                        outcome != null -> phase = PluginRunPhase.Outcome
                        infrastructureFailure != null || inputFailure != null ->
                            phase = PluginRunPhase.InfrastructureFailure
                    }
                }
                val requestRun = remember(handle, selectedProfileRef) {
                    if (selectedProfileRef != null) ({
                        phase = PluginRunPhase.Running
                        handle.requestRun()
                    }) else null
                }
                SideEffect {
                    onRunController(
                        PluginRunController(
                            if (selectedProfileRef == null) PluginRunReadiness.UiProfileRequired
                            else PluginRunReadiness.Ready,
                            phase,
                            reason = if (selectedProfileRef == null) "Select an attack UI profile before running" else null,
                            requestRun = requestRun,
                        ),
                    )
                }
                Column {
                    Text("Plugin attack · APP UID")
                    if (handle.uiProfiles.size > 1) {
                        handle.uiProfiles.forEach { option ->
                            val label = uiProfileLabel(option.exactRef)
                            TextButton(
                                modifier = Modifier.testTag(uiProfileTestTag(option.exactRef)),
                                onClick = { handle.selectProfile(option.exactRef) },
                                enabled = phase != PluginRunPhase.Running,
                            ) {
                                Text(if (option.exactRef == selectedProfileRef) "✓ $label" else label)
                            }
                        }
                    }
                    if (selectedProfile == null) Text("Select an attack UI profile before running.")
                    if (selectedProfile != null) handle.Preparation()
                }
                if (phase == PluginRunPhase.Running ||
                    phase == PluginRunPhase.Outcome ||
                    phase == PluginRunPhase.InfrastructureFailure
                ) {
                    val canReturn = phase != PluginRunPhase.Running
                    AlertDialog(
                        onDismissRequest = {
                            if (canReturn) generation++
                        },
                        title = { Text("Plugin attack") },
                        text = {
                            Column {
                                if (handle.uiProfiles.size > 1) {
                                    handle.uiProfiles.forEach { option ->
                                        val label = uiProfileLabel(option.exactRef)
                                        TextButton(
                                            modifier = Modifier.testTag(uiProfileTestTag(option.exactRef)),
                                            onClick = { handle.selectProfile(option.exactRef) },
                                            enabled = phase != PluginRunPhase.Running,
                                        ) {
                                            Text(if (option.exactRef == selectedProfileRef) "✓ $label" else label)
                                        }
                                    }
                                }
                                if (selectedProfile != null) handle.Runtime()
                                if (infrastructureFailure != null) {
                                    Text("Infrastructure failure: ${infrastructureFailure.message}")
                                }
                                if (inputFailure != null) Text("Input failure: ${inputFailure.message}")
                            }
                        },
                        confirmButton = {
                            if (canReturn) TextButton(onClick = { generation++ }) {
                                Text("Return to preparation")
                            }
                        },
                    )
                }
            }
        }
    }
    init {
        applicationScope.launch {
            val management = loadPluginManagement()
            if (management is PluginManagementUiState.Unavailable) {
                pluginHostState.value = PluginHostBootstrapState.Unavailable(management.reason)
                return@launch
            }
            pluginHostState.value = try {
                pluginHostBootstrap.openPreparedHost()
            } catch (failure: Throwable) {
                PluginHostBootstrapState.Unavailable(failure.message ?: failure.javaClass.simpleName)
            }
        }
    }

    private fun selectAttack(runtime: org.lsposed.lsprivilege.data.plugin.PluginHostRuntime, exactRef: ExactExtensionRef) {
        val current = pluginHostState.value as? PluginHostBootstrapState.NoAttackSelected ?: return
        if (current.runtime !== runtime) return
        val candidate = PluginAttackSelectionUiState(runtime.attacks.entries()).requireCandidate(exactRef)
        pluginHostState.value = PluginHostBootstrapState.Loading
        applicationScope.launch {
            try {
                pluginHostBootstrap.selectAttack(runtime, candidate.exactRef)
            } catch (_: Throwable) {
                pluginHostState.value = PluginHostBootstrapState.NoAttackSelected(runtime)
                return@launch
            }
            pluginHostState.value = try {
                pluginHostBootstrap.reloadAfterActivationChange(runtime)
            } catch (failure: Throwable) {
                PluginHostBootstrapState.Unavailable(failure.message ?: failure.javaClass.simpleName)
            }
        }
    }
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

    suspend fun containerLoggingPreferences() = operationalPreferencesAdapter.awaitInitial()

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

private fun uiProfileLabel(ref: ExactExtensionRef): String =
    "${ref.module.plugin.release}/${ref.module.moduleId}/${ref.extensionId}"

private fun uiProfileTestTag(ref: ExactExtensionRef): String =
    "plugin.attack-ui-profile." + ("${uiProfileLabel(ref)}.${ref.module.plugin.archiveSha256}.${ref.module.contentSha256}").replace(Regex("[^A-Za-z0-9._-]"), "_")

private fun PluginManagementSnapshot.toManagementUiState(): PluginManagementUiState {
    val management = when (val diagnostic = standardFeatureManagement) {
        is FeatureManagementDiagnostic.Valid -> diagnostic.state
        FeatureManagementDiagnostic.Missing -> FeatureManagementState()
        is FeatureManagementDiagnostic.Corrupt -> return PluginManagementUiState.Unavailable(diagnostic.reason)
    }
    return PluginManagementUiState.Ready(
        plugins = standardDistributions.flatMap { installed ->
            installed.releases.map { release ->
                val identity = org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(installed.archiveSha256, release.identity)
                val declarations = installed.declarationCatalog.single { it.release == release.identity }.modules
                    .flatMap { (it.state as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available)?.declarations.orEmpty() }
                val coordinate = release.identity
                ManagedPluginUi(
                    key = "$coordinate:${installed.archiveSha256}",
                    name = coordinate.artifactId,
                    versionName = coordinate.version,
                    vendor = coordinate.groupId,
                    coordinate = "${coordinate.groupId}:${coordinate.artifactId}",
                    target = "Android",
                    enabled = identity in management.enabled && identity !in management.withdrawn,
                    withdrawn = identity in management.withdrawn,
                    bundled = installed.source?.kind == org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind.BUNDLED,
                    actionAvailable = declarations.any { it.contract?.id == "lsprivilege.attack" || it.contract?.id == "lsprivilege.attackUiProfile" },
                )
            }
        }.sortedBy { it.name.lowercase() },
    )
}
