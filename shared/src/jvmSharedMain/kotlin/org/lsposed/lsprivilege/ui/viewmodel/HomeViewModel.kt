package org.lsposed.lsprivilege.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import org.lsposed.lsprivilege.domain.device.ReadDeviceStatusUseCase
import org.lsposed.lsprivilege.domain.settings.ObserveUiPreferencesUseCase
import org.lsposed.lsprivilege.domain.privilege.AttackExecutorKind
import org.lsposed.lsprivilege.domain.privilege.ExecutorSelectionResult
import org.lsposed.lsprivilege.domain.privilege.ObservePrivilegeUseCase
import org.lsposed.lsprivilege.domain.privilege.PrivilegeState
import org.lsposed.lsprivilege.domain.privilege.RefreshPrivilegeUseCase
import org.lsposed.lsprivilege.domain.privilege.SelectPrivilegeExecutorUseCase
import org.lsposed.lsprivilege.domain.update.AppUpdateInfo
import org.lsposed.lsprivilege.domain.update.CheckAppUpdateUseCase
import org.lsposed.lsprivilege.ui.screen.home.HomeUiState
import org.lsposed.lsprivilege.ui.screen.home.PrivilegeUiState
import org.lsposed.lsprivilege.ui.screen.home.SystemInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Builds renderer-neutral home state from injected device and application settings facts.
 *
 * @param readDeviceStatus Device-status use case owned by AppContainer.
 * @param observeUiPreferences Application-shell preference use case owned by AppContainer.
 * @param checkAppUpdate Application update use case owned by AppContainer.
 * @param observePrivilege Live executor and Shizuku facts owned by the application data adapter.
 * @param refreshPrivilege Explicit foreground refresh command for live privilege facts.
 * @param selectPrivilegeExecutor Executor selection and permission-request command.
 * @param appVersionName Build version label supplied by the composition root.
 * @param appVersionCode Build version code supplied by the composition root.
 * @param isPrBuild Whether this application build is a pull-request build.
 */
class HomeViewModel(
    private val readDeviceStatus: ReadDeviceStatusUseCase,
    observeUiPreferences: ObserveUiPreferencesUseCase,
    private val checkAppUpdate: CheckAppUpdateUseCase,
    observePrivilege: ObservePrivilegeUseCase,
    private val refreshPrivilege: RefreshPrivilegeUseCase,
    private val selectPrivilegeExecutor: SelectPrivilegeExecutorUseCase,
    private val appVersionName: String,
    private val appVersionCode: Long,
    private val isPrBuild: Boolean,
) : ViewModel() {
    private val preferences = observeUiPreferences()
    private val privilege = observePrivilege()
    private val mutableUiState = MutableStateFlow(buildState())
    val uiState: StateFlow<HomeUiState> = mutableUiState.asStateFlow()

    init {
        viewModelScope.launch {
            privilege.collectLatest { state ->
                mutableUiState.update { current -> current.copy(privilege = state.toUiState()) }
            }
        }
    }

    /** Refreshes device facts and optionally performs the configured update check. */
    fun refresh() {
        refreshPrivilege()
        viewModelScope.launch {
            val baseState = withContext(Dispatchers.IO) { buildState() }
            mutableUiState.value = baseState
            if (baseState.checkUpdateEnabled) {
                val latestVersionInfo = withContext(Dispatchers.IO) { checkAppUpdate() }
                mutableUiState.update { it.copy(latestVersionInfo = latestVersionInfo) }
            }
        }
    }

    /**
     * Handles one explicit executor choice without exposing storage or Shizuku APIs to presentation.
     *
     * @param kind Requested executor family.
     * @return Exact outcome used to keep the overview or show the Shizuku help page.
     */
    fun selectExecutor(
        kind: AttackExecutorKind,
        onResult: (ExecutorSelectionResult) -> Unit,
    ) {
        viewModelScope.launch {
            onResult(selectPrivilegeExecutor(kind))
        }
    }

    /** @return One current state snapshot without Android or legacy manager presentation globals. */
    private fun buildState(): HomeUiState {
        val deviceStatus = readDeviceStatus()
        return HomeUiState(
            isPrBuild = isPrBuild,
            checkUpdateEnabled = preferences.value.checkUpdate,
            latestVersionInfo = AppUpdateInfo(),
            currentAppVersionCode = appVersionCode,
            systemInfo = SystemInfo(
                kernelVersion = deviceStatus.kernelRelease,
                appVersion = "$appVersionName ($appVersionCode)",
                deviceModel = deviceStatus.deviceModel,
                fingerprint = deviceStatus.fingerprint,
                selinuxStatus = deviceStatus.selinuxStatus,
                seccompStatus = deviceStatus.seccompStatus,
                socManufacturer = deviceStatus.socManufacturer,
                socModel = deviceStatus.socModel,
                androidVersion = deviceStatus.androidVersion,
            ),
            privilege = privilege.value.toUiState(),
        )
    }

    /** @return Presentation projection without Android or component-specific types. */
    private fun PrivilegeState.toUiState(): PrivilegeUiState = PrivilegeUiState(
        selectedExecutor = selectedExecutor,
        displayedExecutor = displayedExecutor(),
        appUid = appUid,
        shizukuAvailable = shizukuAvailable,
        shizukuGranted = shizukuGranted,
    )
}
