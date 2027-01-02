package org.lsposed.lsprivilege.ui.screen.module.finish

import org.lsposed.lsprivilege.plugin.ui.icon.Icons as ProjectIcons

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import org.lsposed.lsprivilege.plugin.ui.component.TopBarAction
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.component.material.ExpressiveScaffold
import org.lsposed.lsprivilege.plugin.ui.component.material.SegmentedColumn
import org.lsposed.lsprivilege.plugin.ui.component.material.SegmentedListItem
import org.lsposed.lsprivilege.plugin.ui.component.material.SegmentedSwitchItem
import org.lsposed.lsprivilege.plugin.ui.component.material.TonalCard
import org.lsposed.lsprivilege.plugin.ui.component.material.expressiveTopAppBarColors
import org.lsposed.lsprivilege.ui.viewmodel.FinishSettingsViewModel
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.TopAppBar as MiuixTopAppBar
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.preference.SwitchPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme

/**
 * Composes finish settings from one shared state/action contract and the requested existing skin.
 *
 * @param bottomInnerPadding Bottom chrome inset supplied by the parent page.
 * @param onBack Navigation action owned by the caller.
 */
@Composable
fun FinishSettingsPage(bottomInnerPadding: Dp, onBack: () -> Unit) {
    val viewModel = finishSettingsViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { viewModel.refresh() }
    val actions = FinishSettingsActions(
        onBack = onBack,
        onSetRestoreSelinux = viewModel::setRestoreSelinux,
        onSetSoftRebootAfterFinish = viewModel::setSoftRebootAfterFinish,
    )
    when (LocalUiMode.current) {
        UiMode.Material -> FinishSettingsPageMaterial(state, actions, bottomInnerPadding)
        UiMode.Miuix -> FinishSettingsPageMiuix(state, actions, bottomInnerPadding)
    }
}

/** Renders the existing Miuix finish-settings appearance from semantic inputs only. */
@Composable
private fun FinishSettingsPageMiuix(
    state: FinishSettingsUiState,
    actions: FinishSettingsActions,
    bottomInnerPadding: Dp,
) {
    val scroll = MiuixScrollBehavior()
    MiuixScaffold(
        topBar = {
            MiuixTopAppBar(
                title = stringResource(Res.string.finish_settings_title),
                navigationIcon = {
                    TopBarAction(ProjectIcons.AutoMirrored.Filled.ArrowBack.material,
                        stringResource(Res.string.action_back), actions.onBack)
                },
                scrollBehavior = scroll,
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier.fillMaxSize().padding(inner)
                .nestedScroll(scroll.nestedScrollConnection)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .padding(bottom = bottomInnerPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                SwitchPreference(
                    title = stringResource(Res.string.finish_restore_selinux),
                    summary = stringResource(Res.string.finish_restore_selinux_summary),
                    checked = state.restoreSelinux,
                    onCheckedChange = actions.onSetRestoreSelinux,
                    startAction = {
                        Icon(ProjectIcons.Filled.Security.material, null, tint = MiuixTheme.colorScheme.onBackground)
                    },
                )
                SwitchPreference(
                    title = stringResource(Res.string.finish_soft_reboot),
                    summary = stringResource(Res.string.finish_soft_reboot_summary),
                    checked = state.softRebootAfterFinish,
                    onCheckedChange = actions.onSetSoftRebootAfterFinish,
                    startAction = {
                        Icon(ProjectIcons.Filled.RestartAlt.material, null, tint = MiuixTheme.colorScheme.onBackground)
                    },
                )
            }
        }
    }
}

/** Renders the existing Material finish-settings appearance from semantic inputs only. */
@Composable
private fun FinishSettingsPageMaterial(
    state: FinishSettingsUiState,
    actions: FinishSettingsActions,
    bottomInnerPadding: Dp,
) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    ExpressiveScaffold(
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(Res.string.finish_settings_title)) },
                colors = expressiveTopAppBarColors(),
                scrollBehavior = scroll,
                navigationIcon = {
                    androidx.compose.material3.IconButton(onClick = actions.onBack) {
                        Icon(
                            ProjectIcons.AutoMirrored.Filled.ArrowBack.material,
                            contentDescription = stringResource(Res.string.action_back),
                        )
                    }
                },
            )
        },
    ) { inner ->
        Column(
            modifier = Modifier.fillMaxSize().padding(inner)
                .nestedScroll(scroll.nestedScrollConnection)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .padding(bottom = bottomInnerPadding),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            TonalCard {
                SegmentedColumn(Modifier.fillMaxWidth()) {
                    item {
                        SegmentedSwitchItem(
                            icon = ProjectIcons.Filled.Security.material,
                            title = stringResource(Res.string.finish_restore_selinux),
                            summary = stringResource(Res.string.finish_restore_selinux_summary),
                            checked = state.restoreSelinux,
                            onCheckedChange = actions.onSetRestoreSelinux,
                        )
                    }
                    item {
                        SegmentedSwitchItem(
                            icon = ProjectIcons.Filled.RestartAlt.material,
                            title = stringResource(Res.string.finish_soft_reboot),
                            summary = stringResource(Res.string.finish_soft_reboot_summary),
                            checked = state.softRebootAfterFinish,
                            onCheckedChange = actions.onSetSoftRebootAfterFinish,
                        )
                    }
                }
            }
        }
    }
}

/** Renders the Material path-page summary card from shared finish-settings state. */
@Composable
fun FinishSettingsCardMaterial(state: FinishSettingsUiState, onOpen: () -> Unit) {
    val enabled = buildList {
        if (state.restoreSelinux) add(stringResource(Res.string.finish_restore_selinux))
        if (state.softRebootAfterFinish) add(stringResource(Res.string.finish_soft_reboot))
    }
    val summary = when (enabled.size) {
        0 -> stringResource(Res.string.finish_none)
        else -> enabled.joinToString(" · ")
    }
    TonalCard {
        SegmentedColumn(Modifier.fillMaxWidth()) {
            item {
                SegmentedListItem(
                    onClick = onOpen,
                    headlineContent = { Text(stringResource(Res.string.finish_settings_title)) },
                    supportingContent = { Text(summary) },
                    leadingContent = { Icon(ProjectIcons.Filled.RestartAlt.material, null) },
                )
            }
        }
    }
}

/** Renders the Miuix path-page summary card from the same semantic state. */
@Composable
fun FinishSettingsCardMiuix(state: FinishSettingsUiState, onOpen: () -> Unit) {
    val enabled = buildList {
        if (state.restoreSelinux) add(stringResource(Res.string.finish_restore_selinux))
        if (state.softRebootAfterFinish) add(stringResource(Res.string.finish_soft_reboot))
    }
    val summary = if (enabled.isEmpty()) {
        stringResource(Res.string.finish_none)
    } else {
        enabled.joinToString(" · ")
    }
    Card(Modifier.fillMaxWidth()) {
        ArrowPreference(
            title = stringResource(Res.string.finish_settings_title),
            summary = summary,
            onClick = onOpen,
            startAction = {
                Icon(
                    ProjectIcons.Filled.RestartAlt.material,
                    contentDescription = null,
                    tint = MiuixTheme.colorScheme.onBackground,
                )
            },
        )
    }
}

/** @return Activity-scoped injected finish-settings ViewModel. */
@Composable
private fun finishSettingsViewModel(): FinishSettingsViewModel {
    val app = LocalUiCompositionOwner.current
    return viewModel(factory = app.viewModelFactory)
}
