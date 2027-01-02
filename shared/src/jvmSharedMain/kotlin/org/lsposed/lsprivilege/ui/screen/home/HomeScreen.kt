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
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.ui.component.dialog.PrivilegeAvailability
import org.lsposed.lsprivilege.ui.component.dialog.PrivilegeDialog
import org.lsposed.lsprivilege.ui.component.dialog.PrivilegeDialogPage
import org.lsposed.lsprivilege.ui.component.dialog.PrivilegeDialogState
import org.lsposed.lsprivilege.ui.component.dialog.PrivilegeExecutorRow
import org.lsposed.lsprivilege.plugin.ui.component.Badge
import androidx.compose.foundation.BorderStroke
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import org.lsposed.lsprivilege.plugin.ui.theme.isInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.plugin.ui.component.statuscard.StatusCard
import org.lsposed.lsprivilege.plugin.ui.component.statuscard.StatusCardTone
import org.lsposed.lsprivilege.plugin.ui.icon.Icons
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
    val runState = app.pluginRunState()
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
            HomeRunStatusKind.Unavailable -> Res.string.home_status_unavailable
            HomeRunStatusKind.Available -> Res.string.home_status_available
            HomeRunStatusKind.BackendUnavailable -> Res.string.home_status_backend_unavailable
        },
    )
    val defaultDescription = when (state.kind) {
        HomeRunStatusKind.Loading -> Res.string.home_status_loading_summary
        HomeRunStatusKind.NoAttackSelected -> Res.string.home_status_no_attack_summary
        HomeRunStatusKind.NeedsSelection -> Res.string.plugin_choice_required
        HomeRunStatusKind.Unavailable -> Res.string.home_status_unavailable_summary
        else -> null
    }
    val (icon, tone) = when (state.kind) {
        HomeRunStatusKind.Loading -> Icons.Filled.HourglassEmpty to StatusCardTone.Neutral
        HomeRunStatusKind.NoAttackSelected -> Icons.Filled.Extension to StatusCardTone.Neutral
        HomeRunStatusKind.NeedsSelection,
        -> Icons.Rounded.Warning to StatusCardTone.Warning
        HomeRunStatusKind.Unavailable,
        HomeRunStatusKind.BackendUnavailable,
        -> Icons.Rounded.Block to StatusCardTone.Error
        HomeRunStatusKind.Available -> Icons.Filled.CheckCircle to StatusCardTone.Positive
    }
    StatusCard(
        modifier = Modifier.testTag("home.run.status"),
        title = title,
        icon = icon,
        tone = tone,
        description = state.description ?: defaultDescription?.let { stringResource(it) },
        note = state.selectionError,
        footer = state.definition?.let { definition -> {
            val dark = isInDarkTheme()
            val nameBackground = if (dark) Color(0xFF202020).copy(alpha = 0.35f) else Color.White.copy(alpha = 0.45f)
            val nameColor = if (dark) Color(0xFFEEEEF2) else Color(0xFF25252B)
            val outline = BorderStroke(1.dp, nameColor.copy(alpha = if (dark) 0.20f else 0.15f))
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Badge(label = stringResource(Res.string.badge_backend), text = definition.name,
                    labelBackground = nameBackground, border = outline, glass = true,
                    labelColor = if (dark) Color(0xFF99D5A4) else Color(0xFF39784B),
                    valueBackground = nameBackground, valueColor = nameColor,
                    icon = { modifier, color -> Canvas(modifier) {
                        val inset = 1.dp.toPx()
                        drawRoundRect(color, Offset(inset, inset), Size(size.width - inset * 2, size.height - inset * 2), CornerRadius(2.dp.toPx()))
                    } },
                    modifier = Modifier.testTag("home.backend.badge"))
                Badge(label = stringResource(Res.string.badge_plugin), text = definition.pluginName,
                    labelBackground = nameBackground, border = outline, glass = true,
                    labelColor = if (dark) Color(0xFFCDB4F6) else Color(0xFF7351B5),
                    valueBackground = nameBackground, valueColor = nameColor,
                    icon = { modifier, color -> Image(Icons.Filled.Extension.material,
                        contentDescription = null, modifier = modifier, colorFilter = ColorFilter.tint(color)) },
                    modifier = Modifier.testTag("home.plugin.badge"))
            }
        } },
        onClick = onOpenRun,
    )
}
