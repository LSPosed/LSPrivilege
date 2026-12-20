package org.lsposed.lsprivilege

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import kotlin.reflect.KClass
import org.lsposed.lsprivilege.domain.device.ReadDeviceStatusUseCase
import org.lsposed.lsprivilege.domain.finish.ReadFinishSettingsUseCase
import org.lsposed.lsprivilege.domain.finish.SaveFinishSettingsUseCase
import org.lsposed.lsprivilege.domain.payload.ReadPayloadEditorUseCase
import org.lsposed.lsprivilege.domain.payload.SavePayloadEditorUseCase
import org.lsposed.lsprivilege.domain.run.PreviewRootScriptUseCase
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
import org.lsposed.lsprivilege.ui.viewmodel.HomeViewModel
import org.lsposed.lsprivilege.ui.viewmodel.FinishSettingsViewModel
import org.lsposed.lsprivilege.ui.viewmodel.PayloadViewModel
import org.lsposed.lsprivilege.ui.viewmodel.MainScreenViewModel
import org.lsposed.lsprivilege.ui.viewmodel.SettingsViewModel

/**
 * Explicit composition factory for application-shell view models.
 *
 * @param observeUiPreferences Domain use case injected into MainScreenViewModel.
 * @param setNavigationRailExpanded Domain command injected into MainScreenViewModel.
 * @param readDeviceStatus Domain use case injected into HomeViewModel.
 * @note Unknown model classes fail by name instead of silently constructing a presentation dependency.
 */
class AppViewModelFactory(
    private val observeUiPreferences: ObserveUiPreferencesUseCase,
    private val observeOperationalPreferences: ObserveOperationalPreferencesUseCase,
    private val saveUiPreferences: SaveUiPreferencesUseCase,
    private val saveOperationalPreferences: SaveOperationalPreferencesUseCase,
    private val importTerminalFont: ImportTerminalFontUseCase,
    private val selectLogExportDirectory: SelectLogExportDirectoryUseCase,
    private val setNavigationRailExpanded: SetNavigationRailExpandedUseCase,
    private val readDeviceStatus: ReadDeviceStatusUseCase,
    private val checkAppUpdate: CheckAppUpdateUseCase,
    private val observePrivilege: ObservePrivilegeUseCase,
    private val refreshPrivilege: RefreshPrivilegeUseCase,
    private val selectPrivilegeExecutor: SelectPrivilegeExecutorUseCase,
    private val readFinishSettings: ReadFinishSettingsUseCase,
    private val saveFinishSettings: SaveFinishSettingsUseCase,
    private val readPayloadEditor: ReadPayloadEditorUseCase,
    private val savePayloadEditor: SavePayloadEditorUseCase,
    private val previewRootScript: PreviewRootScriptUseCase,
    private val appVersionName: String,
    private val appVersionCode: Long,
    private val isPrBuild: Boolean,
) : ViewModelProvider.Factory {
    /**
     * Creates the requested application-shell view model from lifecycle creation extras.
     *
     * @param modelClass Requested ViewModel class.
     * @param extras Saved-state ownership supplied by the Activity.
     * @return MainScreenViewModel with its domain dependency injected.
     * @throws IllegalArgumentException When this factory receives an unregistered model class.
     */
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: KClass<T>, extras: CreationExtras): T {
        if (modelClass == MainScreenViewModel::class) {
            return MainScreenViewModel(
                savedStateHandle = extras.createSavedStateHandle(),
                observeUiPreferences = observeUiPreferences,
                setNavigationRailExpanded = setNavigationRailExpanded,
            ) as T
        }
        if (modelClass == HomeViewModel::class) {
            return HomeViewModel(
                readDeviceStatus = readDeviceStatus,
                observeUiPreferences = observeUiPreferences,
                checkAppUpdate = checkAppUpdate,
                observePrivilege = observePrivilege,
                refreshPrivilege = refreshPrivilege,
                selectPrivilegeExecutor = selectPrivilegeExecutor,
                appVersionName = appVersionName,
                appVersionCode = appVersionCode,
                isPrBuild = isPrBuild,
            ) as T
        }
        if (modelClass == SettingsViewModel::class) {
            return SettingsViewModel(
                observeUiPreferences = observeUiPreferences,
                saveUiPreferences = saveUiPreferences,
                observeOperationalPreferences = observeOperationalPreferences,
                saveOperationalPreferences = saveOperationalPreferences,
                importTerminalFont = importTerminalFont,
                selectLogExportDirectoryUseCase = selectLogExportDirectory,
            ) as T
        }
        if (modelClass == FinishSettingsViewModel::class) {
            return FinishSettingsViewModel(
                readFinishSettings = readFinishSettings,
                saveFinishSettings = saveFinishSettings,
            ) as T
        }
        if (modelClass == PayloadViewModel::class) {
            return PayloadViewModel(
                readPayloadEditor = readPayloadEditor,
                savePayloadEditor = savePayloadEditor,
                previewRootScript = previewRootScript,
            ) as T
        }
        throw IllegalArgumentException("unregistered ViewModel: ${modelClass.qualifiedName}")
    }
}
