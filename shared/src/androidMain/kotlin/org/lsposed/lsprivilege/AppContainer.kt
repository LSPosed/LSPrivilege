package org.lsposed.lsprivilege

import android.app.Application
import android.content.Context
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.Res
import org.lsposed.lsprivilege.shared.generated.resources.run_execution_failed
import org.lsposed.lsprivilege.shared.generated.resources.run_input_invalid
import org.lsposed.lsprivilege.shared.generated.resources.run_return_to_preparation
import androidx.lifecycle.ViewModelProvider
import org.lsposed.lsprivilege.data.device.AndroidDeviceStatusAdapter
import org.lsposed.lsprivilege.data.diagnostics.AndroidDiagnosticReportBuilder
import org.lsposed.lsprivilege.data.diagnostics.DeferredDiagnosticReportUploadAdapter
import org.lsposed.lsprivilege.data.logging.AndroidLogProducts
import org.lsposed.lsprivilege.data.finish.DataStoreFinishRepository
import org.lsposed.lsprivilege.data.payload.DataStorePayloadRepository
import org.lsposed.lsprivilege.data.plugin.AndroidPluginHostBootstrap
import org.lsposed.lsprivilege.data.plugin.PluginHostBootstrapState
import org.lsposed.lsprivilege.data.plugin.PluginHostRuntime
import org.lsposed.lsprivilege.data.privilege.AndroidPrivilegeAdapter
import org.lsposed.lsprivilege.data.rootscript.PreviewRootScriptPublisher
import org.lsposed.lsprivilege.data.rootscript.RootScriptArtifactPublisher
import org.lsposed.lsprivilege.data.settings.DataStoreAppSelectionRepository
import org.lsposed.lsprivilege.data.settings.DataStoreOperationalPreferencesRepository
import org.lsposed.lsprivilege.data.settings.DataStoreUiPreferencesRepository
import org.lsposed.lsprivilege.data.update.DisabledAppUpdateAdapter
import org.lsposed.lsprivilege.data.update.DisabledPluginUpdateAdapter
import org.lsposed.lsprivilege.domain.device.ReadDeviceStatusUseCase
import org.lsposed.lsprivilege.domain.diagnostics.CreateDiagnosticReportUseCase
import org.lsposed.lsprivilege.domain.diagnostics.DiagnosticReportUploadPort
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
import org.lsposed.lsprivilege.domain.update.PluginUpdatePort
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.host.PluginRunLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.lsposed.lsprivilege.shared.generated.resources.run_stop
import org.lsposed.lsprivilege.shared.generated.resources.run_stopped
import org.lsposed.lsprivilege.shared.generated.resources.run_finished
import org.lsposed.lsprivilege.shared.generated.resources.action_running
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.SideEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import org.lsposed.lsprivilege.plugin.host.AttackRuntimeHandle
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackPhase
import org.lsposed.lsprivilege.plugin.host.PluginManagementSnapshot
import org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic
import org.lsposed.lsprivilege.plugin.host.FeatureManagementState

private fun org.lsposed.lsprivilege.plugin.host.CheckedPluginInstallation.toInstallationCheckUi(): PluginInstallationCheck {
    fun change(value: org.lsposed.lsprivilege.plugin.host.InstallationDeclarationChange) = PluginInstallationChange(
        org.lsposed.lsprivilege.plugin.host.installationKey(value.plugin), value.kind, value.id, value.change, value.before, value.after)
    return PluginInstallationCheck(declarations.map(::change), dependencies.map(::change), impacts.map { value ->
        PluginInstallationImpact(org.lsposed.lsprivilege.plugin.host.installationKey(value.plugin), value.domain, value.entry,
            value.contract, PluginInstallationImpactStatus.valueOf(value.status), value.before, value.after)
    }, materialFailures.mapKeys { org.lsposed.lsprivilege.plugin.host.installationKey(it.key) }, checkedEntries)
}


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
    private val pluginUpdatePort: PluginUpdatePort = DisabledPluginUpdateAdapter()
    private val updatesState = MutableStateFlow(PluginUpdatesUiState())
    val pluginUpdatesState: StateFlow<PluginUpdatesUiState> = updatesState.asStateFlow()
    private val repositoryState = MutableStateFlow(PluginRepositoryUiState())
    val pluginRepositoryState: StateFlow<PluginRepositoryUiState> = repositoryState.asStateFlow()
    private val repositoryCommands = kotlinx.coroutines.sync.Mutex()
    private val pluginCommands = kotlinx.coroutines.sync.Mutex()
    private val installationCommands = kotlinx.coroutines.sync.Mutex()
    private val installationLock = Any()
    private val installationState = MutableStateFlow(PluginInstallationUiState())
    val pluginInstallationState: StateFlow<PluginInstallationUiState> = installationState.asStateFlow()
    private var installationGeneration = 0L
    private var installationMaterials: org.lsposed.lsprivilege.plugin.host.PreparedPluginInstallation? = null
    private var installationCheck: org.lsposed.lsprivilege.plugin.host.CheckedPluginInstallation? = null
    private var installationCancelRequested = false
    private var installationPrompt: Pair<org.lsposed.lsprivilege.plugin.host.PreparedPluginInstallation, Long>? = null
    private var installationPromptWriteInFlight = false
    private val presentedContext = MutableStateFlow<org.lsposed.lsprivilege.plugin.host.AttackRuntimeHandle<*>?>(null)
    private val runOwnerLock = Any()
    private var runRuntime: PluginHostRuntime? = null
    private var selectionGeneration = 0L
    private var runObservation: kotlinx.coroutines.Job? = null
    private var staticAttackEntries: List<PluginAttackUiEntry> = emptyList()
    private val runState = MutableStateFlow(PluginRunUiState())
    val pluginRunState: StateFlow<PluginRunUiState> = runState.asStateFlow()

    @Composable
    fun pluginRunState(): PluginRunUiState {
        val state by pluginRunState.collectAsStateWithLifecycle()
        val handle by presentedContext.collectAsStateWithLifecycle()
        val prepared = handle ?: return state
        val name = prepared.name()
        val description = prepared.description()
        fun PluginAttackUiEntry.localized() = if (exactRef == prepared.entry.exactRef) {
            copy(name = name, description = description)
        } else this
        return state.copy(
            attacks = state.attacks.map { it.localized() },
            selectedEntry = state.selectedEntry?.localized(),
        )
    }

    private fun acceptManagementSnapshot(snapshot: PluginManagementSnapshot): PluginManagementUiState {
        val state = snapshot.toManagementUiState()
        val plugins = (state as? PluginManagementUiState.Ready)?.plugins.orEmpty()
        val attacks = pluginHostBootstrap.attackEntries(snapshot).map { entry ->
            val identity = entry.exactRef.module.plugin
            val plugin = plugins.singleOrNull { it.identity == identity }
            PluginAttackUiEntry(entry.exactRef, entry.name.takeUnless { it == entry.id } ?: plugin?.name ?: identity.release.id, plugin?.name ?: identity.release.id,
                "${identity.release.authorPackage}:${identity.release.groupPackage}:${identity.release.id}", plugin?.versionName ?: identity.release.versionCode.toString(), plugin?.versionCode, entry.description)
        }
        publishManagementState(state)
        synchronized(runOwnerLock) {
            staticAttackEntries = attacks
            publishRunStateLocked()
        }
        return state
    }

    @Composable
    fun pluginManagementState(): PluginManagementUiState {
        val state by managementState.collectAsStateWithLifecycle()
        val handle by presentedContext.collectAsStateWithLifecycle()
        val prepared = handle ?: return state
        val manifest = prepared.manifest
        val presentation = androidx.compose.runtime.key(manifest) {
            manifest.presentation.collectAsStateWithLifecycle().value
        }
        val ready = state as? PluginManagementUiState.Ready ?: return state
        return ready.copy(plugins = ready.plugins.map { plugin ->
            if (plugin.identity != prepared.manifest.plugin) plugin else plugin.copy(
                name = presentation.displayName,
                description = presentation.description,
                icon = presentation.icon,
                runtime = PluginContextUi(prepared.domainId, prepared.module.moduleId, presentation.locale, android.os.Process.myUid()),
            )
        })
    }

    fun refreshPlugins(): kotlinx.coroutines.Job? {
        val previous = managementState.value
        if (previous == PluginManagementUiState.Loading ||
            (previous as? PluginManagementUiState.Ready)?.refreshing == true) return null
        val refreshing = (previous as? PluginManagementUiState.Ready)?.copy(refreshing = true)
            ?: PluginManagementUiState.Loading
        if (!managementState.compareAndSet(previous, refreshing)) return null
        return applicationScope.launch {
            loadPluginManagement()
        }
    }

    fun checkPluginUpdates(): kotlinx.coroutines.Job? {
        val plugins = (managementState.value as? PluginManagementUiState.Ready)?.plugins ?: return null
        val previous = updatesState.value
        if (previous.checking || !updatesState.compareAndSet(previous, previous.copy(checking = true, failure = null))) {
            return null
        }
        return applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                val results = plugins.filterNot { it.withdrawn }.associate { plugin ->
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    plugin.key to pluginUpdatePort.check(plugin.key)
                }
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                updatesState.value = PluginUpdatesUiState(results = results)
            } catch (cancelled: CancellationException) {
                updatesState.value = previous
                throw cancelled
            } catch (failure: Exception) {
                updatesState.value = previous.copy(failure = failure.message ?: failure.javaClass.simpleName)
            }
        }
    }

    fun refreshPluginRepositories(): kotlinx.coroutines.Job? {
        val previous = repositoryState.value
        if (previous.loading || !repositoryState.compareAndSet(previous, previous.copy(loading = true, failure = null))) return null
        return applicationScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    repositoryCommands.withLock {
                        // TODO(hostnetwork): refresh through the existing transport when concrete networking is enabled.
                        publishRepositorySnapshot(pluginHostBootstrap.repositorySnapshot())
                    }
                }
            } catch (cancelled: CancellationException) {
                repositoryState.update { it.copy(loading = false) }
                throw cancelled
            } catch (failure: Exception) {
                repositoryState.update { it.copy(loading = false,
                    failure = failure.message ?: failure.javaClass.simpleName) }
            }
        }
    }

    suspend fun savePluginRepository(input: PluginRepositoryConfigInput): Unit = applicationScope.async<Unit> {
        repositoryCommands.withLock {
            pluginHostBootstrap.saveRepositoryConfig(input)
            publishRepositorySnapshot(pluginHostBootstrap.repositorySnapshot())
        }
    }.await()

    suspend fun deletePluginRepository(repositoryId: String, expectedRevision: Long?): Unit = applicationScope.async<Unit> {
        repositoryCommands.withLock {
            pluginHostBootstrap.deleteRepositoryConfig(repositoryId, expectedRevision)
            publishRepositorySnapshot(pluginHostBootstrap.repositorySnapshot())
        }
    }.await()

    private fun publishRepositorySnapshot(snapshot: org.lsposed.lsprivilege.plugin.host.PluginRepositoryLocalSnapshot) {
        synchronized(repositoryState) {
            repositoryState.value = snapshot.toRepositoryUiState(managementState.value)
        }
    }

    private fun publishManagementState(management: PluginManagementUiState) = synchronized(repositoryState) {
        managementState.value = management
        val plugins = (management as? PluginManagementUiState.Ready)?.plugins
        repositoryState.update { current -> current.copy(releases = current.releases.map { release ->
            release.copy(installed = if (release.verifiedPlugin == null) null else plugins?.any {
                !it.withdrawn && it.identity == release.verifiedPlugin
            })
        }) }
    }

    suspend fun preparePluginInstallation(uri: String) = prepareInstallation { canceled ->
        pluginHostBootstrap.preparePluginInstallation(uri, canceled)
    }

    suspend fun prepareBundledPluginInstallation() = prepareInstallation { canceled ->
        pluginHostBootstrap.prepareBundledInstallation(canceled)
    }

    private suspend fun prepareInstallation(
        source: (() -> Boolean) -> org.lsposed.lsprivilege.plugin.host.PreparedPluginInstallation,
    ) {
        val generation = synchronized(installationLock) {
            check(installationState.value.phase != PluginInstallationPhase.Submitting) { "Installation is already being committed" }
            installationGeneration += 1
            installationCheck = null
            installationPrompt = null
            installationState.value = PluginInstallationUiState(phase = PluginInstallationPhase.Preparing)
            installationGeneration
        }
        val caller = kotlinx.coroutines.currentCoroutineContext()
        fun canceled() = !caller[kotlinx.coroutines.Job]!!.isActive || synchronized(installationLock) { installationGeneration != generation }
        try {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                installationCommands.withLock {
                    if (canceled()) throw CancellationException("Installation preparation superseded")
                    installationMaterials?.close()
                    installationMaterials = null
                    val prepared = source(::canceled)
                    try {
                        val candidates = pluginHostBootstrap.installationCandidates(prepared)
                        val selections = candidates.map { candidate ->
                            val replacement = candidate.existing.singleOrNull { it.key == candidate.key }
                                ?: candidate.existing.singleOrNull()
                            PluginInstallationSelection(candidate.key, !candidate.alreadyInstalled && !candidate.withdrawn,
                                replacement?.key, replacement?.enabled ?: candidate.bundled)
                        }
                        synchronized(installationLock) {
                            if (canceled()) throw CancellationException("Installation preparation superseded")
                            installationMaterials = prepared
                            installationState.value = PluginInstallationUiState(PluginInstallationPhase.Draft, candidates, selections)
                        }
                    } catch (failure: Throwable) {
                        runCatching(prepared::close).onFailure(failure::addSuppressed)
                        throw failure
                    }
                }
            }
        } catch (failure: Throwable) {
            synchronized(installationLock) {
                if (installationGeneration == generation) installationState.value = if (failure is CancellationException)
                    PluginInstallationUiState() else PluginInstallationUiState(phase = PluginInstallationPhase.Failed,
                        failure = failure.message ?: failure.javaClass.simpleName)
            }
            if (failure is CancellationException) throw failure
        }
    }

    fun updatePluginInstallationSelection(selection: PluginInstallationSelection) = synchronized(installationLock) {
        val state = installationState.value
        if (state.phase in setOf(PluginInstallationPhase.Preparing, PluginInstallationPhase.Submitting, PluginInstallationPhase.Empty)) return@synchronized
        val candidate = state.candidates.single { it.key == selection.candidateKey }
        val replacement = selection.replaceKey?.let { key -> candidate.existing.single { it.key == key } }
        val normalized = selection.copy(enabled = replacement?.enabled ?: selection.enabled)
        val next = state.selections.map { if (it.candidateKey == normalized.candidateKey) normalized else it }
        if (next == state.selections) return@synchronized
        installationGeneration += 1
        installationCheck = null
        installationState.value = state.copy(phase = PluginInstallationPhase.Draft, selections = next, check = null, results = emptyList(), failure = null)
    }

    suspend fun checkPluginInstallation() {
        val request = synchronized(installationLock) {
            val state = installationState.value
            if (state.phase in setOf(PluginInstallationPhase.Empty, PluginInstallationPhase.Preparing, PluginInstallationPhase.Submitting)) return
            if (state.selections.none { it.selected }) {
                installationState.value = state.copy(phase = PluginInstallationPhase.Draft, check = null, failure = "Choose at least one plugin")
                return
            }
            installationCheck = null
            installationGeneration += 1
            installationState.value = state.copy(phase = PluginInstallationPhase.Checking, check = null, failure = null)
            Triple(installationGeneration, requireNotNull(installationMaterials), state.selections)
        }
        val caller = kotlinx.coroutines.currentCoroutineContext()
        fun canceled() = !caller[kotlinx.coroutines.Job]!!.isActive || synchronized(installationLock) { installationGeneration != request.first }
        try {
            val checked = kotlinx.coroutines.withContext(Dispatchers.IO) {
                installationCommands.withLock {
                    if (canceled()) throw CancellationException("Installation check superseded")
                    pluginHostBootstrap.checkInstallation(request.second, request.third, ::canceled)
                }
            }
            synchronized(installationLock) {
                if (canceled()) return@synchronized
                installationCheck = checked
                installationState.value = installationState.value.copy(phase = PluginInstallationPhase.Checked,
                    check = checked.toInstallationCheckUi(), failure = null)
            }
        } catch (failure: Exception) {
            synchronized(installationLock) {
                if (installationGeneration == request.first) installationState.value = installationState.value.copy(
                    phase = PluginInstallationPhase.Draft, check = null,
                    failure = if (failure is CancellationException) null else failure.message ?: failure.javaClass.simpleName)
            }
            if (failure is CancellationException) throw failure
        }
    }

    fun confirmPluginInstallation(acceptRisks: Boolean): kotlinx.coroutines.Job? {
        val checked = synchronized(installationLock) {
            val state = installationState.value
            if (!state.canConfirm || state.check!!.needsRiskConfirmation && !acceptRisks) return null
            val checked = installationCheck ?: return null
            installationCancelRequested = false
            installationState.value = state.copy(phase = PluginInstallationPhase.Submitting, failure = null)
            checked
        }
        return applicationScope.launch {
            installationCommands.withLock {
                try {
                    val results = pluginCommands.withLock { pluginHostBootstrap.commitInstallation(checked) {
                        synchronized(installationLock) { installationCancelRequested }
                    } }
                    val ui = results.map { result -> PluginInstallationItemResult(
                        org.lsposed.lsprivilege.plugin.host.installationKey(result.target), result.completed, result.published,
                        result.enabled, result.inDefaultDomain, result.diagnostic) }
                    val complete = ui.filter { it.completed }.mapTo(hashSetOf()) { it.candidateKey }
                    synchronized(installationLock) {
                        installationCheck = null
                        installationState.value = installationState.value.copy(phase = PluginInstallationPhase.Finished,
                            results = ui, check = null, selections = installationState.value.selections.map {
                                if (it.candidateKey in complete) it.copy(selected = false) else it
                            }, failure = ui.firstOrNull { !it.completed }?.diagnostic)
                    }
                } catch (failure: Exception) {
                    synchronized(installationLock) {
                        installationCheck = null
                        installationState.value = installationState.value.copy(phase = PluginInstallationPhase.Draft,
                            check = null, failure = failure.message ?: failure.javaClass.simpleName)
                    }
                } finally {
                    acceptManagementSnapshot(pluginHostBootstrap.managementSnapshot())
                }
            }
        }
    }

    fun cancelPluginInstallation() {
        val generation = synchronized(installationLock) {
            if (installationState.value.phase == PluginInstallationPhase.Submitting) {
                installationCancelRequested = true
                return
            }
            installationGeneration += 1
            installationCheck = null
            installationPrompt = null
            installationState.value = PluginInstallationUiState()
            installationGeneration
        }
        applicationScope.launch {
            installationCommands.withLock {
                if (synchronized(installationLock) { installationGeneration == generation }) {
                    installationMaterials?.close()
                    installationMaterials = null
                }
            }
        }
    }

    fun markPluginInstallationPresented() {
        val prompt = synchronized(installationLock) {
            val pending = installationPrompt ?: return
            if (installationPromptWriteInFlight || installationMaterials !== pending.first ||
                installationState.value.phase in setOf(PluginInstallationPhase.Empty, PluginInstallationPhase.Preparing, PluginInstallationPhase.Failed)) return
            installationPromptWriteInFlight = true
            pending
        }
        applicationScope.launch {
            try {
                uiPreferencesRepository.submit { current -> current.copy(bundledInstallationPromptVersionCode = prompt.second) }.await()
                synchronized(installationLock) { if (installationPrompt === prompt) installationPrompt = null }
            } catch (failure: Exception) {
                synchronized(installationLock) {
                    if (installationMaterials === prompt.first) installationState.value = installationState.value.copy(
                        failure = failure.message ?: failure.javaClass.simpleName)
                }
            } finally { synchronized(installationLock) { installationPromptWriteInFlight = false } }
        }
    }

    suspend fun setPluginEnabled(key: String, enabled: Boolean): Unit = applicationScope.async<Unit>(start = CoroutineStart.UNDISPATCHED) {
        pluginCommands.withLock {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                pluginHostBootstrap.setPluginEnabled(key, enabled)
                acceptManagementSnapshot(pluginHostBootstrap.managementSnapshot())
            }
        }
    }.await()

    suspend fun uninstallPlugin(key: String): Unit = applicationScope.async<Unit>(start = CoroutineStart.UNDISPATCHED) {
        pluginCommands.withLock {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                try {
                    pluginHostBootstrap.uninstallPlugin(key)
                } finally {
                    acceptManagementSnapshot(pluginHostBootstrap.managementSnapshot())
                }
            }
        }
    }.await()

    suspend fun openPluginUi(exactRef: ExactExtensionRef): PluginUiOpenResult = kotlinx.coroutines.withContext(Dispatchers.IO) {
        try {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            pluginHostBootstrap.openPluginUi(exactRef).also { kotlinx.coroutines.currentCoroutineContext().ensureActive() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            PluginUiOpenResult.Failed(failure.message ?: failure.javaClass.simpleName)
        }
    }

    suspend fun selectPluginEntryImplementations(request: PluginEntrySelectionRequest, selections: List<PluginEntrySelection>): Unit =
        applicationScope.async<Unit>(start = CoroutineStart.UNDISPATCHED) {
            pluginCommands.withLock {
                pluginHostBootstrap.selectEntryImplementations(request, selections)
            }
        }.await()

    suspend fun pluginEntrySelectionDirectory(): PluginEntrySelectionDirectory = kotlinx.coroutines.withContext(Dispatchers.IO) {
        try {
            kotlinx.coroutines.currentCoroutineContext().ensureActive()
            pluginCommands.withLock { pluginHostBootstrap.pluginEntrySelectionDirectory() }
                .also { kotlinx.coroutines.currentCoroutineContext().ensureActive() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            PluginEntrySelectionDirectory(diagnostics = listOf(failure.message ?: failure.javaClass.simpleName))
        }
    }

    suspend fun preparePluginEntrySelection(target: PluginEntrySelectionTarget): PluginEntrySelectionInspection =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            try {
                kotlinx.coroutines.currentCoroutineContext().ensureActive()
                pluginHostBootstrap.preparePluginEntrySelection(target).also { kotlinx.coroutines.currentCoroutineContext().ensureActive() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                PluginEntrySelectionInspection(target, PluginEntryInspectionStatus.Unavailable,
                    diagnostics = listOf(failure.message ?: failure.javaClass.simpleName))
            }
        }

    private suspend fun loadPluginManagement(): PluginManagementUiState {
        val state = try {
            acceptManagementSnapshot(pluginHostBootstrap.managementSnapshot())
        } catch (failure: Throwable) {
            PluginManagementUiState.Unavailable(failure.message ?: failure.javaClass.simpleName)
        }
        publishManagementState(state)
        try { discoverBundledInstallation() }
        catch (canceled: CancellationException) { throw canceled }
        catch (failure: Exception) {
            synchronized(installationLock) {
                if (installationState.value.phase == PluginInstallationPhase.Empty) installationState.value = PluginInstallationUiState(
                    phase = PluginInstallationPhase.Failed, failure = failure.message ?: failure.javaClass.simpleName)
            }
        }
        return state
    }

    private suspend fun discoverBundledInstallation() {
        val preferences = uiPreferencesRepository.awaitInitial()
        if (preferences.bundledInstallationPromptVersionCode == buildInfo.versionCode) return
        if (installationState.value.phase != PluginInstallationPhase.Empty) return
        val prepared = pluginHostBootstrap.prepareBundledInstallation { false }
        try {
            val candidates = pluginHostBootstrap.installationCandidates(prepared)
            if (candidates.none { !it.alreadyInstalled && !it.withdrawn }) return
            synchronized(installationLock) {
                if (installationState.value.phase != PluginInstallationPhase.Empty) return
                installationGeneration += 1
                installationMaterials = prepared
                installationPrompt = prepared to buildInfo.versionCode
                installationState.value = PluginInstallationUiState(PluginInstallationPhase.Draft, candidates,
                    candidates.map { candidate ->
                        val replacement = candidate.existing.singleOrNull { it.key == candidate.key }
                            ?: candidate.existing.singleOrNull()
                        PluginInstallationSelection(candidate.key, !candidate.alreadyInstalled && !candidate.withdrawn,
                            replacement?.key, replacement?.enabled ?: candidate.bundled)
                    })
            }
        } finally {
            if (synchronized(installationLock) { installationMaterials !== prepared }) prepared.close()
        }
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
        val state by pluginRunState.collectAsStateWithLifecycle()
        val handle by presentedContext.collectAsStateWithLifecycle()
        SideEffect { onRunController(state.controller) }
        val prepared = handle ?: return
        val kit = org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit.current
        Column {
            prepared.ConfigurationContent()
            prepared.inputFailureState.value?.let { kit.Banner(it.message ?: stringResource(Res.string.run_input_invalid)) }
            if (state.controller.phase == PluginRunPhase.Outcome || state.controller.phase == PluginRunPhase.InfrastructureFailure) {
                kit.SecondaryButton(stringResource(Res.string.run_return_to_preparation), enabled = !state.preparing) {
                    applicationScope.launch { selectAttack(prepared.entry.exactRef) }
                }
            }
        }
    }

    @Composable
    fun PluginRunDialog() {
        val prepared = presentedContext.collectAsStateWithLifecycle().value ?: return
        val phase = prepared.phase.collectAsStateWithLifecycle().value
        val dismissed = androidx.compose.runtime.saveable.rememberSaveable(prepared) { mutableStateOf(false) }
        if (phase == AttackPhase.Idle || dismissed.value) return
        val running = phase == AttackPhase.Running
        val kit = org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit.current
        val dismiss = { if (prepared.phase.value != AttackPhase.Running) dismissed.value = true }
        val actions: @Composable () -> Unit = {
            if (running) org.lsposed.lsprivilege.plugin.ui.component.dialog.DialogActionRow(
                actions = listOf(org.lsposed.lsprivilege.plugin.ui.component.dialog.DialogAction(
                    text = stringResource(org.lsposed.lsprivilege.shared.generated.resources.Res.string.run_stop),
                    onClick = prepared::requestStop,
                )),
            )
        }
        val content: @Composable () -> Unit = {
            androidx.compose.ui.layout.Layout(
                modifier = Modifier.testTag("run.execution.dialog"),
                content = {
                    Column {
                        kit.Body(stringResource(when {
                            running -> Res.string.action_running
                            prepared.cancelledState.value -> Res.string.run_stopped
                            phase == AttackPhase.InfrastructureFailure -> Res.string.run_execution_failed
                            else -> Res.string.run_finished
                        }), Modifier)
                        prepared.infrastructureFailureState.value?.let { kit.Banner(it.message ?: stringResource(Res.string.run_execution_failed)) }
                        prepared.inputFailureState.value?.let { kit.Banner(it.message ?: stringResource(Res.string.run_input_invalid)) }
                    }
                    androidx.compose.foundation.layout.Box { prepared.Content() }
                },
            ) { measurables, constraints ->
                val status = measurables[0].measure(constraints.copy(minHeight = 0))
                val body = measurables[1].measure(constraints.copy(minHeight = 0,
                    maxHeight = (constraints.maxHeight - status.height).coerceAtLeast(0)))
                layout(maxOf(status.width, body.width), status.height + body.height) {
                    status.place(0, 0)
                    body.place(0, status.height)
                }
            }
        }
        if (org.lsposed.lsprivilege.plugin.ui.LocalUiMode.current == org.lsposed.lsprivilege.plugin.ui.UiMode.Miuix) {
            org.lsposed.lsprivilege.plugin.ui.component.dialog.ContentDialogMiuix(
                title = prepared.name(), onDismissRequest = dismiss, dismissible = !running,
                actions = actions, content = content,
            )
        } else {
            org.lsposed.lsprivilege.plugin.ui.component.dialog.ContentDialogMaterial(
                title = prepared.name(), onDismissRequest = dismiss, dismissible = !running,
                confirmButton = actions, content = content,
            )
        }
    }


    suspend fun selectAttack(exactRef: ExactExtensionRef): PluginAttackSelectionResult {
        val request = synchronized(runOwnerLock) {
            if (presentedContext.value?.phaseState?.value == AttackPhase.Running) {
                runState.value = runState.value.copy(selectionError = "Finish the current run before switching")
                return PluginAttackSelectionResult.Busy
            }
            if (runRuntime == null && pluginHostState.value == PluginHostBootstrapState.Loading) {
                val reason = "Plugin runtime is still loading"
                runState.value = runState.value.copy(selectionError = reason)
                return PluginAttackSelectionResult.Failed(reason)
            }
            if (runState.value.attacks.none { it.exactRef == exactRef }) {
                val reason = "The exact Attack is no longer available"
                runState.value = runState.value.copy(selectionError = reason)
                return PluginAttackSelectionResult.Failed(reason)
            }
            val generation = ++selectionGeneration
            runState.value = runState.value.copy(preparing = true, selectionError = null, entrySelection = null)
            publishRunStateLocked()
            AttackSelectionRequest(runRuntime, presentedContext.value, generation)
        }
        var committed = false
        return try {
            kotlinx.coroutines.withContext(Dispatchers.IO) {
                var candidate: PluginHostRuntime? = null
                var previous: PluginHostRuntime? = null
                try {
                    kotlinx.coroutines.currentCoroutineContext().ensureActive()
                    val prepared = pluginHostBootstrap.prepareAttack(request.runtime, exactRef).also { candidate = it }
                    val handle = prepared.attacks.open(exactRef)
                    val caller = kotlinx.coroutines.currentCoroutineContext()
                    caller.ensureActive()
                    val result = synchronized(runOwnerLock) {
                        when {
                            selectionGeneration != request.generation || runRuntime !== request.runtime || presentedContext.value !== request.handle ->
                                PluginAttackSelectionResult.Superseded
                            request.handle?.phaseState?.value == AttackPhase.Running -> PluginAttackSelectionResult.Busy
                            else -> {
                                caller.ensureActive()
                                val selected = pluginHostBootstrap.selectAttack(prepared, exactRef)
                                previous = runRuntime
                                runRuntime = selected
                                attachHandleLocked(selected, handle)
                                pluginHostState.value = PluginHostBootstrapState.Ready(selected)
                                runState.value = runState.value.copy(preparing = false, selectionError = null, entrySelection = null)
                                publishRunStateLocked()
                                committed = true
                                PluginAttackSelectionResult.Selected
                            }
                        }
                    }
                    if (!committed) finishAttackSelection(request, when (result) {
                        PluginAttackSelectionResult.Busy -> "Finish the current run before switching"
                        else -> "The Attack selection request has expired"
                    })
                    result
                } catch (cancelled: CancellationException) {
                    finishAttackSelection(request, "Attack selection was cancelled")
                    throw cancelled
                } catch (failure: Throwable) {
                    val reason = failure.message ?: failure.javaClass.simpleName
                    val preparation = (failure as? org.lsposed.lsprivilege.plugin.host.StandardEntryPreparationException)
                        ?.preparation as? org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.NeedsSelection
                    val selection = preparation?.let { pluginHostBootstrap.entrySelectionRequest(requireNotNull(candidate).runtime, it) }
                    finishAttackSelection(request, if (selection == null) reason else null, selection)
                    if (selection != null) PluginAttackSelectionResult.NeedsSelection(selection)
                    else PluginAttackSelectionResult.Failed(reason)
                } finally {
                    val unused = if (committed) previous else candidate
                    unused?.let { runtime ->
                        runCatching { runtime.closeAndJoin() }.onFailure { failure ->
                            synchronized(runOwnerLock) {
                                if (selectionGeneration == request.generation) {
                                    runState.value = runState.value.copy(selectionError = failure.message ?: failure.javaClass.simpleName)
                                }
                            }
                        }
                    }
                }
            }
        } catch (cancelled: CancellationException) {
            if (!committed) finishAttackSelection(request, "Attack selection was cancelled")
            throw cancelled
        }
    }

    private fun finishAttackSelection(request: AttackSelectionRequest, reason: String?, selection: PluginEntrySelectionRequest? = null) = synchronized(runOwnerLock) {
        if (selectionGeneration == request.generation) {
            runState.value = runState.value.copy(preparing = false, selectionError = reason, entrySelection = selection)
            publishRunStateLocked()
        }
    }

    private fun attachHandleLocked(runtime: PluginHostRuntime, handle: AttackRuntimeHandle<*>) {
        handle.bindScripts {
            val payload = payloadRepository.snapshot()
            val finish = finishRepository.snapshot()
            org.lsposed.lsprivilege.data.rootscript.prepareAttackScripts(applicationContext, payload.await(), finish.await())
        }
        handle.bindRunOwner { start ->
            synchronized(runOwnerLock) {
                if (runRuntime === runtime && presentedContext.value === handle && handle.phaseState.value == AttackPhase.Idle) {
                    try {
                        start()
                        ++selectionGeneration
                        runState.value = runState.value.copy(preparing = false, selectionError = null, entrySelection = null)
                    } catch (failure: Throwable) {
                        runState.value = runState.value.copy(selectionError = failure.message ?: failure.javaClass.simpleName)
                    }
                    publishRunStateLocked()
                }
            }
        }
        runObservation?.cancel()
        presentedContext.value = handle
        runObservation = applicationScope.launch {
            combine(handle.status, handle.phaseState, handle.manifest.presentation) { _, _, _ -> Unit }
                .collect {
                    synchronized(runOwnerLock) {
                        if (presentedContext.value === handle) publishRunStateLocked()
                    }
                }
        }
    }

    private fun publishRunStateLocked() {
        val handle = presentedContext.value
        val backend = handle?.entry
        val phase = when (handle?.phaseState?.value) {
            AttackPhase.Running -> PluginRunPhase.Running
            AttackPhase.Outcome -> PluginRunPhase.Outcome
            AttackPhase.InfrastructureFailure -> PluginRunPhase.InfrastructureFailure
            else -> PluginRunPhase.Idle
        }
        val readiness = when {
            handle != null -> PluginRunReadiness.Ready
            runState.value.entrySelection != null -> PluginRunReadiness.NeedsSelection
            runState.value.preparing || pluginHostState.value == PluginHostBootstrapState.Loading -> PluginRunReadiness.Loading
            pluginHostState.value is PluginHostBootstrapState.Unavailable -> PluginRunReadiness.Unavailable
            else -> PluginRunReadiness.NoAttackSelected
        }
        val reason = when (readiness) {
            PluginRunReadiness.NeedsSelection -> "Select a plugin implementation before preparing this Attack"
            PluginRunReadiness.Unavailable -> (pluginHostState.value as PluginHostBootstrapState.Unavailable).reason
            else -> null
        }
        val presentation = handle?.manifest?.presentation?.value
        runState.value = runState.value.copy(
            controller = PluginRunController(readiness, phase, reason,
                if (readiness == PluginRunReadiness.Ready && handle != null) ({ handle.requestRun() }) else null),
            attacks = staticAttackEntries.map { entry ->
                val pluginName = if (entry.exactRef.module.plugin == handle?.manifest?.plugin && presentation != null)
                    presentation.displayName else entry.pluginName
                if (entry.exactRef == handle?.entry?.exactRef) {
                    entry.copy(name = requireNotNull(backend).name.takeUnless { it == backend.id } ?: pluginName,
                        description = backend.description, pluginName = pluginName)
                } else entry.copy(pluginName = pluginName)
            },
            selectedAttack = handle?.entry?.exactRef,
            selectedEntry = handle?.let { selected ->
                val identity = selected.entry.exactRef.module.plugin
                PluginAttackUiEntry(selected.entry.exactRef, requireNotNull(backend).name.takeUnless { it == backend.id } ?: selected.manifest.displayName, selected.manifest.displayName,
                    "${identity.release.authorPackage}:${identity.release.groupPackage}:${identity.release.id}", selected.manifest.versionName, selected.manifest.versionCode, backend.description)
            },
            status = handle?.status?.value ?: org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackStatus(),
        )
    }

    private data class AttackSelectionRequest(val runtime: PluginHostRuntime?, val handle: AttackRuntimeHandle<*>?, val generation: Long)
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
    val diagnosticReportUpload: DiagnosticReportUploadPort = DeferredDiagnosticReportUploadAdapter()

    private val initialization = applicationScope.async(start = CoroutineStart.LAZY) {
        uiPreferencesRepository.awaitInitial()
        operationalPreferencesAdapter.awaitInitial()
        appSelectionRepository.awaitInitial()
        privilegeAdapter.refresh()
    }

    init {
        applicationScope.launch {
            val management = loadPluginManagement()
            if (management is PluginManagementUiState.Unavailable) {
                synchronized(runOwnerLock) {
                    pluginHostState.value = PluginHostBootstrapState.Unavailable(management.reason)
                    publishRunStateLocked()
                }
                return@launch
            }
            var opened: PluginHostRuntime? = null
            try {
                val state = pluginHostBootstrap.openPreparedHost()
                val runtime = when (state) {
                    is PluginHostBootstrapState.Ready -> state.runtime
                    is PluginHostBootstrapState.NoAttackSelected -> state.runtime
                    else -> null
                }
                opened = runtime
                val handle = runtime?.activation?.attack?.let { runtime.attacks.open(it) }
                synchronized(runOwnerLock) {
                    pluginHostState.value = state
                    runRuntime = runtime
                    if (handle != null) attachHandleLocked(requireNotNull(runtime), handle)
                    publishRunStateLocked()
                }
                opened = null
            } catch (failure: Throwable) {
                val preparation = (failure as? org.lsposed.lsprivilege.plugin.host.StandardEntryPreparationException)
                    ?.preparation as? org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.NeedsSelection
                val selection = preparation?.let { pending -> opened?.let { pluginHostBootstrap.entrySelectionRequest(it.runtime, pending) } }
                opened?.let { runCatching(it::close).onFailure(failure::addSuppressed) }
                synchronized(runOwnerLock) {
                    pluginHostState.value = if (selection == null)
                        PluginHostBootstrapState.Unavailable(failure.message ?: failure.javaClass.simpleName)
                    else PluginHostBootstrapState.NoCallerSelected
                    runState.value = runState.value.copy(entrySelection = selection)
                    publishRunStateLocked()
                }
            }
        }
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

private fun org.lsposed.lsprivilege.plugin.host.PluginRepositoryLocalSnapshot.toRepositoryUiState(
    management: PluginManagementUiState,
) = PluginRepositoryUiState(
    loaded = true,
    sources = repositories.map { record ->
        val valid = record.config as? org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfigDiagnostic.Valid
        PluginRepositorySourceUi(
            repositoryId = record.repositoryId,
            baseUrl = valid?.config?.baseUrl,
            enabled = valid?.config?.enabled ?: false,
            revision = valid?.revision ?: (record.config as? org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfigDiagnostic.Invalid)?.revision,
            pinnedKeys = valid?.config?.pinnedKeys.orEmpty().map { PluginRepositoryKeyUi(it.keyId, it.x509PublicKeyBase64) },
            configurationFailure = (record.config as? org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfigDiagnostic.Invalid)?.diagnostic,
            catalogGeneration = record.catalog?.generation,
            stale = record.stale,
            lastFailure = record.lastFailure?.message,
        )
    },
    releases = repositories.flatMap { repository -> repository.catalog?.let { catalog -> catalog.entries.map { entry ->
        PluginRepositoryReleaseUi(
            repositoryId = repository.repositoryId,
            catalogGeneration = catalog.generation,
            release = entry.identity.release,
            descriptionSha256 = entry.identity.descriptionSha256,
            archiveSha256 = entry.archiveSha256,
            archiveLength = entry.archiveLength,
            name = entry.presentation.displayName ?: entry.identity.release.id,
            versionName = entry.presentation.versionName ?: entry.identity.release.versionCode.toString(),
            versionCode = entry.presentation.versionCode,
            author = entry.presentation.author,
            description = entry.presentation.description,
            installed = verifiedCandidates[entry.identity]?.let { exact -> (management as? PluginManagementUiState.Ready)?.plugins?.any {
                !it.withdrawn && it.identity.release == exact.release
            } },
            verifiedPlugin = verifiedCandidates[entry.identity]?.let { org.lsposed.lsprivilege.plugin.api.PluginIdentity(it.release) },
        )
    } }.orEmpty() },
    downloads = downloads.map { download ->
        PluginRepositoryDownloadUi(download.downloadId, download.repositoryId, download.identity.release,
            download.status.name, download.bytesRead, download.totalBytes, download.diagnostic, download.versionName, download.versionCode)
    },
)

internal fun PluginManagementSnapshot.toManagementUiState(): PluginManagementUiState {
    val management = when (val diagnostic = standardFeatureManagement) {
        is FeatureManagementDiagnostic.Valid -> diagnostic.state
        FeatureManagementDiagnostic.Missing -> FeatureManagementState()
        is FeatureManagementDiagnostic.Corrupt -> return PluginManagementUiState.Unavailable(diagnostic.reason)
    }
    return PluginManagementUiState.Ready(
        invalidInstallations = invalidDistributions.mapValues { (_, rejected) ->
            UnavailablePluginUi(rejected.reason, rejected.releases.map {
                UnavailablePluginUi.Release(it.name, it.versionName, it.versionCode, it.author, it.description)
            })
        } + management.diagnostics.map { (plugin, detail) ->
            "plugin:${plugin.release}" to UnavailablePluginUi(detail, emptyList())
        }.toMap() + management.unavailableEntries.mapIndexed { index, entry ->
            "legacy:${entry.section}:$index" to UnavailablePluginUi(entry.detail, emptyList())
        }.toMap(),
        plugins = standardDistributions.flatMap { installed ->
            installed.releases.filter { release -> standardPlugins[org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(release.identity)]?.directory == installed.directory }.map { release ->
                val identity = org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity( release.identity)
                val declarations = installed.declarationCatalog.single { it.release == release.identity }.modules
                    .flatMap { (it.state as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available)?.declarations.orEmpty() }
                val coordinate = release.identity
                val mainDescription = installed.bundleFor(release.identity, "main").description
                val presentation = mainDescription.presentation
                val pluginIdentity = org.lsposed.lsprivilege.plugin.host.projectIdentity(release.identity)
                val publicCapabilities = declarations.filter { it.kind in setOf("operation", "contribution", "extension-point") }
                    .map { "${it.kind}:${it.id}" }.distinct().sorted()
                val target = when (mainDescription.target.platform) {
                    "android" -> "Android API ${mainDescription.target.minimumApi}+"
                    "jvm" -> "JVM ${mainDescription.target.minimumJava}+"
                    else -> mainDescription.target.platform
                }
                ManagedPluginUi(
                    key = org.lsposed.lsprivilege.plugin.host.installationKey(identity),
                    identity = pluginIdentity,
                    name = presentation.displayName ?: coordinate.id,
                    versionName = presentation.versionName ?: coordinate.versionCode.toString(),
                    coordinate = "${coordinate.authorPackage}:${coordinate.groupPackage}:${coordinate.id}",
                    target = target,
                    versionCode = presentation.versionCode,
                    author = presentation.author,
                    description = presentation.description,
                    updateUrl = presentation.updateUrl,
                    icon = org.lsposed.lsprivilege.plugin.host.staticPluginManifestIcon(installed, release.identity),
                    publicCapabilities = publicCapabilities,
                    modules = release.moduleIds,
                    enabled = identity in management.enabled && identity !in management.withdrawn,
                    withdrawn = identity in management.withdrawn,
                    bundled = installed.source?.kind == org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind.BUNDLED,
                    actionAvailable = declarations.any { it.kind == "contribution" && it.contract?.id == "lsprivilege.attack" && it.publication != null },
                    pluginUiEntries = installed.declarationCatalog.single { it.release == release.identity }.modules.flatMap { module ->
                        (module.state as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available)
                            ?.declarations.orEmpty().filter { declaration ->
                                declaration.kind == "contribution" && declaration.contract?.id == "lsprivilege.pluginUi" && declaration.publication != null
                            }.map { declaration -> PluginUiEntry(ExactExtensionRef(
                                org.lsposed.lsprivilege.plugin.host.projectModuleIdentity(pluginIdentity, module.moduleId),
                                "lsprivilege.pluginUi", declaration.id), declaration.id) }
                    },
                )
            }
        }.distinctBy { it.identity }.sortedBy { it.name.lowercase() },
    )
}
