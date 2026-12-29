package org.lsposed.lsprivilege.ui.screen.settings

import org.lsposed.lsprivilege.ui.icon.Icons as ProjectIcons

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import org.lsposed.lsprivilege.ui.component.bottombar.LocalRailTitleAlpha
import org.lsposed.lsprivilege.ui.component.bottombar.LocalRailCenterObstructionStart
import org.lsposed.lsprivilege.ui.component.bottombar.miuixPageHorizontalInsets
import org.lsposed.lsprivilege.ui.component.bottombar.miuixPageTopBarInsets
import org.lsposed.lsprivilege.ui.util.shouldShowSplitPane
import org.lsposed.lsprivilege.ui.theme.LocalEnableBlur
import org.lsposed.lsprivilege.ui.util.rememberBlurBackdrop
import org.lsposed.lsprivilege.ui.util.overScrollTopAppBar
import top.yukonga.miuix.kmp.blur.layerBackdrop
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.component.dialog.rememberLoadingDialog
import org.lsposed.lsprivilege.ui.component.miuix.SendLogDialog
import org.lsposed.lsprivilege.ui.platform.DocumentPickerMode
import org.lsposed.lsprivilege.ui.platform.rememberDocumentPicker
import org.lsposed.lsprivilege.ui.platform.rememberPlatformMessage
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.blur.LayerBackdrop
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

/** 设置页（2026-10-18 清理）：只保留通用项、日志、攻击执行、发送日志、关于。 */
@Composable
fun SettingPagerMiuix(uiState: SettingsUiState, actions: SettingsScreenActions, bottomInnerPadding: Dp) {
    val scrollBehavior = MiuixScrollBehavior()
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val loadingDialog = rememberLoadingDialog()
    var showSendLog by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            GlassTopAppBar(
                expandable = !shouldShowSplitPane(),
                titleAlpha = LocalRailTitleAlpha.current,
                centerObstructionStart = LocalRailCenterObstructionStart.current(),
                contentModifier = Modifier.miuixPageTopBarInsets(),
                defaultWindowInsetsPadding = false,
                backdrop = backdrop,
                progressiveBlur = true,
                title = stringResource(Res.string.settings),
                scrollBehavior = scrollBehavior,
            )
        },
        popupHost = {},
        contentWindowInsets = miuixPageHorizontalInsets(),
    ) { innerPadding ->
        Box(modifier = if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier) {
            LazyColumn(
                modifier = Modifier
                    .focusRestorer()
                    .fillMaxHeight()
                    .overScrollTopAppBar(scrollBehavior)
                    .nestedScroll(scrollBehavior.nestedScrollConnection)
                    .scrollEndHaptic()
                    .padding(horizontal = 12.dp),
                contentPadding = innerPadding,
                overscrollEffect = null,
            ) {
                item {
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        SwitchPreference(
                            startAction = { MiuixLeading(ProjectIcons.Filled.SystemUpdateAlt.material) },
                            title = stringResource(Res.string.settings_check_update),
                            summary = stringResource(Res.string.settings_check_update_summary),
                            checked = uiState.checkUpdate,
                            onCheckedChange = actions.onSetCheckUpdate,
                        )
                    }
                }
                item {
                    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
                        GlassDropdownPreference(
                            backdrop = backdrop,
                            startAction = { MiuixLeading(ProjectIcons.Filled.DisplaySettings.material) },
                            title = stringResource(Res.string.settings_ui_mode),
                            summary = stringResource(Res.string.settings_ui_mode_summary),
                            items = UiMode.entries.map { it.name },
                            selectedIndex = if (uiState.uiMode == UiMode.Material.value) 1 else 0,
                            onSelectedIndexChange = actions.onSetUiModeIndex,
                        )
                        ArrowPreference(
                            startAction = { MiuixLeading(ProjectIcons.Rounded.Palette.material) },
                            title = stringResource(Res.string.settings_theme),
                            summary = stringResource(Res.string.settings_theme_summary),
                            onClick = actions.onOpenTheme,
                        )
                    }
                }
                item { LogPreferencesCardMiuix(uiState, actions, backdrop) }
                item { RunPreferencesCardMiuix(uiState, actions, backdrop) }
                item {
                    Card(modifier = Modifier.padding(top = 12.dp, bottom = 12.dp).fillMaxWidth()) {
                        ArrowPreference(
                            title = stringResource(Res.string.send_log),
                            startAction = { MiuixLeading(ProjectIcons.Rounded.BugReport.material) },
                            onClick = { showSendLog = true },
                        )
                        SendLogDialog(
                            show = showSendLog,
                            onDismissRequest = { showSendLog = false },
                            loadingDialog = loadingDialog,
                            createReport = actions.createDiagnosticReport,
                        )
                        ArrowPreference(
                            title = stringResource(Res.string.about),
                            startAction = { MiuixLeading(ProjectIcons.Rounded.Info.material) },
                            onClick = actions.onOpenAbout,
                        )
                    }
                }
                item { androidx.compose.foundation.layout.Spacer(Modifier.fillMaxWidth().padding(bottom = bottomInnerPadding)) }
            }
        }
    }
}

@Composable
fun LogPreferencesCardMiuix(uiState: SettingsUiState, actions: SettingsScreenActions, backdrop: LayerBackdrop? = null) {
    val invalidLocation = stringResource(Res.string.settings_log_export_location_invalid)
    val showPlatformMessage = rememberPlatformMessage()
    val fontPicker = rememberDocumentPicker(
        mode = DocumentPickerMode.File,
        mimeTypes = listOf("font/ttf", "font/otf", "application/octet-stream"),
    ) { uri ->
        uri?.let { selected -> actions.onSelectTerminalFont(selected) { } }
    }
    val exportPicker = rememberDocumentPicker(DocumentPickerMode.Directory) { uri ->
        uri?.let { selected ->
            actions.onSelectLogExportDirectory(selected) { accepted ->
                if (!accepted) {
                    showPlatformMessage(invalidLocation)
                }
            }
        }
    }
    val fontSummary = uiState.terminalFontName
        ?: stringResource(Res.string.settings_log_font_default)
    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
        GlassDropdownPreference(
            backdrop = backdrop,
            startAction = { MiuixLeading(ProjectIcons.AutoMirrored.Filled.Article.material) },
            title = stringResource(Res.string.settings_log_level),
            summary = stringResource(Res.string.settings_log_level_summary),
            items = uiState.logLevelOptions,
            selectedIndex = uiState.selectedLogLevelIndex,
            onSelectedIndexChange = actions.onSetLogLevelIndex,
        )
        ArrowPreference(
            startAction = { MiuixLeading(ProjectIcons.Filled.Description.material) },
            title = stringResource(Res.string.settings_log_font),
            summary = fontSummary,
            onClick = fontPicker,
        )
        SwitchPreference(
            startAction = { MiuixLeading(ProjectIcons.Rounded.Info.material) },
            title = stringResource(Res.string.settings_log_timestamp),
            summary = stringResource(Res.string.settings_log_timestamp_summary),
            checked = uiState.showLogTimestamp,
            onCheckedChange = actions.onSetShowLogTimestamp,
        )
        SwitchPreference(
            startAction = { MiuixLeading(ProjectIcons.Filled.SaveAlt.material) },
            title = stringResource(Res.string.settings_log_auto_export),
            summary = stringResource(Res.string.settings_log_auto_export_summary),
            checked = uiState.autoExportLogs,
            onCheckedChange = actions.onSetAutoExportLogs,
        )
        ArrowPreference(
            startAction = { MiuixLeading(ProjectIcons.Filled.Folder.material) },
            title = stringResource(Res.string.settings_log_export_location),
            summary = uiState.logExportLocation,
            onClick = exportPicker,
        )
    }
}

@Composable
fun RunPreferencesCardMiuix(uiState: SettingsUiState, actions: SettingsScreenActions, backdrop: LayerBackdrop? = null) {
    Card(modifier = Modifier.padding(top = 12.dp).fillMaxWidth()) {
        SwitchPreference(
            startAction = { MiuixLeading(ProjectIcons.Rounded.Security.material) },
            title = stringResource(Res.string.settings_attack_warn),
            summary = stringResource(Res.string.settings_attack_warn_summary),
            checked = uiState.warnOnRerun,
            onCheckedChange = actions.onSetWarnOnRerun,
        )
        SwitchPreference(
            startAction = { MiuixLeading(ProjectIcons.Rounded.SystemUpdate.material) },
            title = stringResource(Res.string.settings_boot_attack),
            summary = stringResource(Res.string.settings_boot_attack_summary),
            checked = uiState.autoAttackOnBoot,
            onCheckedChange = actions.onSetAutoAttackOnBoot,
        )
        GlassDropdownPreference(
            backdrop = backdrop,
            startAction = { MiuixLeading(ProjectIcons.Rounded.RestartAlt.material) },
            title = stringResource(Res.string.settings_boot_retry),
            summary = stringResource(Res.string.settings_boot_retry_summary),
            items = (0..10).map { it.toString() },
            selectedIndex = uiState.bootRetryCount,
            onSelectedIndexChange = actions.onSetBootRetryCount,
        )
    }
}

@Composable
private fun MiuixLeading(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    androidx.compose.material3.Icon(
        imageVector = icon,
        contentDescription = null,
        tint = colorScheme.onBackground,
    )
}
