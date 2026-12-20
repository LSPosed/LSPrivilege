package org.lsposed.lsprivilege.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.navigation3.Navigator
import org.lsposed.lsprivilege.ui.navigation3.Route
import org.lsposed.lsprivilege.ui.viewmodel.SettingsViewModel
import org.lsposed.lsprivilege.LocalUiCompositionOwner

@Composable
fun SettingPager(
    navigator: Navigator,
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean = true,
) {
    val app = LocalUiCompositionOwner.current
    val viewModel = viewModel<SettingsViewModel>(factory = app.viewModelFactory)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    val actions = SettingsScreenActions(
        onSetCheckUpdate = viewModel::setCheckUpdate,
        onOpenTheme = { navigator.push(Route.ColorPalette) },
        onSetUiModeIndex = { index ->
            viewModel.setUiMode(if (index == 0) UiMode.Miuix.value else UiMode.Material.value)
        },
        onOpenAbout = { navigator.push(Route.About) },
        onSetLogLevelIndex = viewModel::setLogLevelIndex,
        onSelectTerminalFont = viewModel::selectTerminalFont,
        onSetShowLogTimestamp = viewModel::setShowLogTimestamp,
        onSetAutoExportLogs = viewModel::setAutoExportLogs,
        onSelectLogExportDirectory = viewModel::selectLogExportDirectory,
        onSetWarnOnRerun = viewModel::setWarnOnRerun,
        onSetAutoAttackOnBoot = viewModel::setAutoAttackOnBoot,
        onSetBootRetryCount = viewModel::setBootRetryCount,
        createDiagnosticReport = { app.createDiagnosticReport() },
    )

    when (LocalUiMode.current) {
        UiMode.Miuix -> SettingPagerMiuix(uiState, actions, bottomInnerPadding)
        UiMode.Material -> SettingPagerMaterial(uiState, actions, bottomInnerPadding)
    }
}
