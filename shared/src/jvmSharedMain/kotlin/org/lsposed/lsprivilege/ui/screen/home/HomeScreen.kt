package org.lsposed.lsprivilege.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.domain.privilege.AttackExecutorKind
import org.lsposed.lsprivilege.domain.privilege.ExecutorSelectionResult
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.component.dialog.PrivilegeAvailability
import org.lsposed.lsprivilege.ui.component.dialog.PrivilegeDialog
import org.lsposed.lsprivilege.ui.component.dialog.PrivilegeDialogPage
import org.lsposed.lsprivilege.ui.component.dialog.PrivilegeDialogState
import org.lsposed.lsprivilege.ui.component.dialog.PrivilegeExecutorRow
import org.lsposed.lsprivilege.ui.component.statuscard.StatusCard
import org.lsposed.lsprivilege.ui.component.statuscard.StatusCardTone
import org.lsposed.lsprivilege.ui.icon.Icons
import org.lsposed.lsprivilege.ui.navigation3.Navigator
import org.lsposed.lsprivilege.ui.navigation3.Route
import org.lsposed.lsprivilege.ui.viewmodel.HomeViewModel
import org.jetbrains.compose.resources.stringResource

@Composable
fun HomePager(
    navigator: Navigator,
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean = true,
    onOpenRun: () -> Unit = {},
) {
    val app = LocalUiCompositionOwner.current
    val viewModel = viewModel<HomeViewModel>(factory = app.viewModelFactory)
    val homeState by viewModel.uiState.collectAsStateWithLifecycle()
    val runState by app.pluginRunState.collectAsStateWithLifecycle()
    val uiState = homeState.copy(run = runState.toHomeRunUiState())
    val uriHandler = LocalUriHandler.current
    val latestIsCurrentPage by rememberUpdatedState(isCurrentPage)
    val initialResumeHandled = rememberSaveable { mutableStateOf(false) }
    var showPrivilege by rememberSaveable { mutableStateOf(false) }
    var privilegePage by rememberSaveable { mutableStateOf(PrivilegeDialogPage.OVERVIEW) }

    LaunchedEffect(isCurrentPage) {
        if (isCurrentPage) {
            viewModel.refresh()
        }
    }

    LifecycleResumeEffect(Unit) {
        if (initialResumeHandled.value && latestIsCurrentPage) {
            viewModel.refresh()
        }
        initialResumeHandled.value = true
        onPauseOrDispose { }
    }

    val actions = HomeActions(
        onOpenUrl = uriHandler::openUri,
        onOpenPrivilege = {
            privilegePage = PrivilegeDialogPage.OVERVIEW
            showPrivilege = true
        },
        onOpenRun = onOpenRun,
    )

    when (LocalUiMode.current) {
        UiMode.Miuix -> HomePagerMiuix(
            state = uiState,
            actions = actions,
            bottomInnerPadding = bottomInnerPadding,
        )

        UiMode.Material -> HomePagerMaterial(
            state = uiState,
            actions = actions,
            bottomInnerPadding = bottomInnerPadding,
        )
    }

    if (showPrivilege) {
        val privilege = uiState.privilege
        PrivilegeDialog(
            state = PrivilegeDialogState(
                page = privilegePage,
                rows = listOf(
                    PrivilegeExecutorRow(
                        label = "app",
                        uid = privilege.appUid,
                        availability = PrivilegeAvailability.APP,
                        available = true,
                    ),
                    PrivilegeExecutorRow(
                        label = "shizuku",
                        uid = 2000,
                        availability = when {
                            !privilege.shizukuAvailable -> PrivilegeAvailability.UNAVAILABLE
                            privilege.shizukuGranted -> PrivilegeAvailability.GRANTED
                            else -> PrivilegeAvailability.DENIED
                        },
                        available = privilege.shizukuGranted,
                    ),
                ),
                selectedLabel = privilege.selectedLabel,
            ),
            onDismiss = { showPrivilege = false },
            onSelect = { label ->
                val kind = if (label == "shizuku") {
                    AttackExecutorKind.SHIZUKU
                } else {
                    AttackExecutorKind.APP
                }
                viewModel.selectExecutor(kind) { result ->
                    when (result) {
                        ExecutorSelectionResult.SELECTED,
                        ExecutorSelectionResult.PERMISSION_REQUESTED,
                        -> privilegePage = PrivilegeDialogPage.OVERVIEW

                        ExecutorSelectionResult.UNAVAILABLE ->
                            privilegePage = PrivilegeDialogPage.SHIZUKU_MISSING

                        ExecutorSelectionResult.PERSISTENCE_FAILED -> Unit
                    }
                }
            },
            onBack = { privilegePage = PrivilegeDialogPage.OVERVIEW },
        )
    }
}

@Composable
internal fun HomeRunStatusCard(state: HomeRunUiState, onOpenRun: () -> Unit) {
    val title = state.title ?: stringResource(
        when (state.kind) {
            HomeRunStatusKind.Loading -> Res.string.home_status_loading
            HomeRunStatusKind.NoAttackSelected -> Res.string.home_status_no_attack
            HomeRunStatusKind.NeedsSelection -> Res.string.plugin_choice_title
            HomeRunStatusKind.UiProfileRequired -> Res.string.home_status_ui_profile_required
            HomeRunStatusKind.Unavailable -> Res.string.home_status_unavailable
            HomeRunStatusKind.Unknown -> Res.string.home_status_unknown
            HomeRunStatusKind.Supported -> Res.string.home_status_supported
            HomeRunStatusKind.Unsupported -> Res.string.home_status_unsupported
            HomeRunStatusKind.MissingConfiguration -> Res.string.home_status_missing_configuration
        },
    )
    val defaultDescription = when (state.kind) {
        HomeRunStatusKind.Loading -> Res.string.home_status_loading_summary
        HomeRunStatusKind.NoAttackSelected -> Res.string.home_status_no_attack_summary
        HomeRunStatusKind.NeedsSelection -> Res.string.plugin_choice_required
        HomeRunStatusKind.UiProfileRequired -> Res.string.home_status_ui_profile_required_summary
        HomeRunStatusKind.Unavailable -> Res.string.home_status_unavailable_summary
        HomeRunStatusKind.Unknown -> Res.string.home_status_unknown_summary
        else -> null
    }
    val (icon, tone) = when (state.kind) {
        HomeRunStatusKind.Loading -> Icons.Filled.HourglassEmpty to StatusCardTone.Neutral
        HomeRunStatusKind.NoAttackSelected -> Icons.Filled.Extension to StatusCardTone.Neutral
        HomeRunStatusKind.NeedsSelection,
        HomeRunStatusKind.UiProfileRequired,
        HomeRunStatusKind.MissingConfiguration,
        -> Icons.Rounded.Warning to StatusCardTone.Warning
        HomeRunStatusKind.Unavailable,
        HomeRunStatusKind.Unsupported,
        -> Icons.Rounded.ErrorOutline to StatusCardTone.Error
        HomeRunStatusKind.Unknown -> Icons.AutoMirrored.Filled.HelpOutline to StatusCardTone.Neutral
        HomeRunStatusKind.Supported -> Icons.Filled.CheckCircle to StatusCardTone.Positive
    }
    StatusCard(
        modifier = Modifier.testTag("home.run.status"),
        title = title,
        icon = icon,
        tone = tone,
        description = state.description ?: defaultDescription?.let { stringResource(it) },
        note = listOfNotNull(
            state.definition?.let { definition ->
                "${stringResource(Res.string.home_current_definition)}: ${definition.name}\n${stringResource(Res.string.run_from_plugin)}: ${definition.pluginName}"
            },
            state.selectionError,
        ).takeIf { it.isNotEmpty() }?.joinToString("\n"),
        onClick = onOpenRun,
    )
}
