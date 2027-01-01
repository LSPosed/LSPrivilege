package org.lsposed.lsprivilege.ui.screen.module

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import org.lsposed.lsprivilege.ui.util.overScrollTopAppBar
import top.yukonga.miuix.kmp.utils.scrollEndHaptic
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.component.material.ExpressiveScaffold
import org.lsposed.lsprivilege.ui.component.material.expressiveTopAppBarColors
import org.lsposed.lsprivilege.ui.screen.module.finish.FinishSettingsCardMaterial
import org.lsposed.lsprivilege.ui.screen.module.finish.FinishSettingsCardMiuix
import org.lsposed.lsprivilege.ui.screen.module.finish.FinishSettingsUiState
import org.lsposed.lsprivilege.ui.screen.module.payload.PayloadCardMaterial
import org.lsposed.lsprivilege.ui.screen.module.payload.PayloadCardMiuix
import org.lsposed.lsprivilege.ui.screen.module.payload.PayloadUiState
import org.lsposed.lsprivilege.shared.generated.resources.*
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Scaffold as MiuixScaffold
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import top.yukonga.miuix.kmp.basic.TopAppBar as MiuixTopAppBar

/** Application-wide attack inputs retained from the former backend settings page. */
@Composable
fun BackendPager(
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean = true,
    onOpenPayload: () -> Unit,
    onOpenFinishSettings: () -> Unit,
) {
    val payloadState = rememberPayloadState(isCurrentPage)
    val finishState = rememberFinishState(isCurrentPage)
    val openPayload = rememberOpenPayload(onOpenPayload)
    when (LocalUiMode.current) {
        UiMode.Material -> BackendPageMaterial(
            payloadState,
            finishState,
            bottomInnerPadding,
            openPayload,
            onOpenFinishSettings,
        )
        UiMode.Miuix -> BackendPageMiuix(
            payloadState,
            finishState,
            bottomInnerPadding,
            openPayload,
            onOpenFinishSettings,
        )
    }
}

@Composable
private fun rememberOpenPayload(onOpenPayload: () -> Unit): () -> Unit {
    val app = org.lsposed.lsprivilege.LocalUiCompositionOwner.current
    val model = androidx.lifecycle.viewmodel.compose.viewModel<org.lsposed.lsprivilege.ui.viewmodel.PayloadViewModel>(
        factory = app.viewModelFactory,
    )
    return remember(model, onOpenPayload) {
        { model.openPayload(); onOpenPayload() }
    }
}

@Composable
private fun rememberPayloadState(isCurrentPage: Boolean): PayloadUiState {
    val app = org.lsposed.lsprivilege.LocalUiCompositionOwner.current
    val model = androidx.lifecycle.viewmodel.compose.viewModel<org.lsposed.lsprivilege.ui.viewmodel.PayloadViewModel>(
        factory = app.viewModelFactory,
    )
    val state by model.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(isCurrentPage) { if (isCurrentPage) model.refresh() }
    return state
}

@Composable
private fun rememberFinishState(isCurrentPage: Boolean): FinishSettingsUiState {
    val app = org.lsposed.lsprivilege.LocalUiCompositionOwner.current
    val model = androidx.lifecycle.viewmodel.compose.viewModel<org.lsposed.lsprivilege.ui.viewmodel.FinishSettingsViewModel>(
        factory = app.viewModelFactory,
    )
    val state by model.uiState.collectAsStateWithLifecycle()
    LaunchedEffect(isCurrentPage) { if (isCurrentPage) model.refresh() }
    return state
}

@Composable
private fun BackendPageMaterial(
    payloadState: PayloadUiState,
    finishState: FinishSettingsUiState,
    bottomInnerPadding: Dp,
    onOpenPayload: () -> Unit,
    onOpenFinishSettings: () -> Unit,
) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    ExpressiveScaffold(
        bottomBar = { PluginRunActionBar(bottomInnerPadding) },
        topBar = {
            LargeFlexibleTopAppBar(
                title = { Text(stringResource(Res.string.paths)) },
                colors = expressiveTopAppBarColors(),
                windowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                scrollBehavior = scroll,
            )
        },
    ) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).nestedScroll(scroll.nestedScrollConnection).verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PluginExecutionContent {
                PayloadCardMaterial(payloadState, onOpenPayload)
                FinishSettingsCardMaterial(finishState, onOpenFinishSettings)
            }
        }
    }
}

@Composable
private fun BackendPageMiuix(
    payloadState: PayloadUiState,
    finishState: FinishSettingsUiState,
    bottomInnerPadding: Dp,
    onOpenPayload: () -> Unit,
    onOpenFinishSettings: () -> Unit,
) {
    val scroll = MiuixScrollBehavior()
    MiuixScaffold(
        bottomBar = { PluginRunActionBar(bottomInnerPadding) },
        topBar = { MiuixTopAppBar(title = stringResource(Res.string.paths), scrollBehavior = scroll) },
        contentWindowInsets = WindowInsets.systemBars.add(WindowInsets.displayCutout).only(WindowInsetsSides.Horizontal),
    ) { insets ->
        Column(
            Modifier.fillMaxSize().padding(insets).scrollEndHaptic().overScrollTopAppBar(scroll)
                .nestedScroll(scroll.nestedScrollConnection).verticalScroll(rememberScrollState(), overscrollEffect = null)
                .padding(horizontal = 16.dp).padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            PluginExecutionContent {
                PayloadCardMiuix(payloadState, onOpenPayload)
                FinishSettingsCardMiuix(finishState, onOpenFinishSettings)
            }
        }
    }
}

/** The page renders the application-owned selection and handle; leaving it does not end a run. */
@Composable
private fun PluginExecutionContent(settings: @Composable () -> Unit) {
    val owner = org.lsposed.lsprivilege.LocalUiCompositionOwner.current
    val state by owner.pluginRunState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val kit = org.lsposed.lsprivilege.ui.kit.LocalUiKit.current
    val navigator = org.lsposed.lsprivilege.ui.navigation3.LocalNavigator.current
    val backendLabel = stringResource(Res.string.home_current_definition)
    val pluginLabel = stringResource(Res.string.run_from_plugin)
    org.lsposed.lsprivilege.ui.component.SelectionField(
        modifier = Modifier.testTag("run.definition.selector"),
        title = stringResource(Res.string.run_definition_title),
        items = state.attacks.map { "${it.name}\n$pluginLabel: ${it.pluginName} · ${it.versionName} (${it.versionCode ?: "—"})" },
        selectedIndex = state.attacks.indexOfFirst { it.exactRef == state.selectedAttack },
        selectedLabel = state.selectedEntry?.let { listOf("$backendLabel: ${it.name}", it.description.takeIf(String::isNotBlank), "$pluginLabel: ${it.pluginName} · ${it.versionName} (${it.versionCode ?: "—"})").filterNotNull().joinToString("\n") },
        placeholder = stringResource(if (state.attacks.isEmpty()) Res.string.run_attack_none_available else Res.string.run_definition_none),
        onSelect = { index -> state.attacks.getOrNull(index)?.let { selected ->
            scope.launch {
                val result = owner.selectAttack(selected.exactRef)
                if (result is org.lsposed.lsprivilege.PluginAttackSelectionResult.NeedsSelection &&
                    navigator.current() == org.lsposed.lsprivilege.ui.navigation3.Route.Main) {
                    navigator.push(org.lsposed.lsprivilege.ui.navigation3.Route.PluginEntrySelection(
                        org.lsposed.lsprivilege.ui.navigation3.PluginEntryIdentity.from(result.request.entry.exactRef),
                    ))
                }
            }
        } },
    )
    state.selectionError?.let { kit.Body(it, Modifier) }
    state.entrySelection?.let { request ->
        org.lsposed.lsprivilege.ui.component.ActionButton(
            stringResource(Res.string.plugin_choice_title),
            { navigator.push(org.lsposed.lsprivilege.ui.navigation3.Route.PluginEntrySelection(
                org.lsposed.lsprivilege.ui.navigation3.PluginEntryIdentity.from(request.entry.exactRef),
            )) },
            Modifier.testTag("run.entry.selection"),
            enabled = !state.preparing,
        )
    }
    settings()
    if (state.preparing) {
        androidx.compose.foundation.layout.Box(
            Modifier.fillMaxWidth().padding(vertical = 24.dp).testTag("run.plugin.preparing"),
            contentAlignment = androidx.compose.ui.Alignment.Center,
        ) {
            org.lsposed.lsprivilege.ui.component.DownloadProgress(progress = null)
        }
        return
    }
    if (state.uiProfiles.size > 1 || state.controller.readiness == org.lsposed.lsprivilege.PluginRunReadiness.UiProfileRequired) {
        org.lsposed.lsprivilege.ui.component.SelectionField(
            modifier = Modifier.testTag("run.ui-profile.selector"),
            title = stringResource(Res.string.run_ui_profile_title),
            items = state.uiProfiles.mapIndexed { index, item ->
                val fallback = stringResource(Res.string.run_ui_profile_title) +
                    if (state.uiProfiles.size > 1) " ${index + 1}" else ""
                listOfNotNull(item.name.takeIf(String::isNotBlank) ?: fallback,
                    item.description.takeIf(String::isNotBlank)).joinToString("\n")
            },
            selectedIndex = state.uiProfiles.indexOfFirst { it.exactRef == state.selectedUiProfile },
            placeholder = stringResource(Res.string.run_ui_profile_none),
            onSelect = { index -> state.uiProfiles.getOrNull(index)?.let { owner.selectAttackUiProfile(it.exactRef) } },
        )
    }
    owner.PluginRunPanel { }
}

@Composable
private fun PluginRunActionBar(bottomInset: Dp) {
    val state by org.lsposed.lsprivilege.LocalUiCompositionOwner.current.pluginRunState.collectAsStateWithLifecycle()
    org.lsposed.lsprivilege.ui.component.RunActionBar(
        modifier = Modifier.testTag("run.action.bar"),
        bottomInset = bottomInset,
        text = stringResource(if (state.controller.phase == org.lsposed.lsprivilege.PluginRunPhase.Running)
            Res.string.action_running else Res.string.action_run),
        enabled = state.controller.canRequestRun,
        onClick = { state.controller.requestRunIfReady() },
    )
}
