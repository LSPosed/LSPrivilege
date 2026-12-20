package org.lsposed.lsprivilege.ui.screen.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalUriHandler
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
import org.lsposed.lsprivilege.ui.navigation3.Navigator
import org.lsposed.lsprivilege.ui.navigation3.Route
import org.lsposed.lsprivilege.ui.viewmodel.HomeViewModel

@Composable
fun HomePager(
    navigator: Navigator,
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean = true,
) {
    val app = LocalUiCompositionOwner.current
    val viewModel = viewModel<HomeViewModel>(factory = app.viewModelFactory)
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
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
