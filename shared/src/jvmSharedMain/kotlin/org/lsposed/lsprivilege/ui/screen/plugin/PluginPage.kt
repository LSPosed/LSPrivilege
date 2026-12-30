package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.component.SearchStatus
import org.lsposed.lsprivilege.ui.component.dialog.ConfirmResult
import org.lsposed.lsprivilege.ui.component.dialog.rememberConfirmDialog
import org.lsposed.lsprivilege.ui.component.dialog.rememberLoadingDialog
import org.lsposed.lsprivilege.ui.platform.DocumentPickerMode
import org.lsposed.lsprivilege.ui.platform.rememberDocumentPicker
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Dp
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.ManagedPluginUi
import org.lsposed.lsprivilege.PluginManagementUiState
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode

/** Both themes consume the same Host snapshot and submit the same management commands. */
@Composable
fun PluginPage(
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean = true,
) {
    val owner = LocalUiCompositionOwner.current
    val state = owner.pluginManagementState()
    var query by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var actionFirst by rememberSaveable { mutableStateOf(false) }
    var enabledFirst by rememberSaveable { mutableStateOf(true) }
    val refreshing = state == PluginManagementUiState.Loading ||
        (state as? PluginManagementUiState.Ready)?.refreshing == true
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    val confirmation = rememberConfirmDialog()
    val failureDialog = rememberConfirmDialog()
    val loading = rememberLoadingDialog()
    val failureTitle = stringResource(Res.string.plugin_command_failed)
    val uninstallTitle = stringResource(Res.string.uninstall)
    val uninstallMessage = stringResource(Res.string.plugin_uninstall_message)
    val withdrawnMessage = stringResource(Res.string.plugin_withdrawn)

    fun submit(block: suspend () -> Unit) {
        if (busy || refreshing) return
        busy = true
        scope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failureDialog.showConfirm(failureTitle, failure.message ?: failure.javaClass.simpleName)
            } finally {
                busy = false
            }
        }
    }

    val install = rememberDocumentPicker(DocumentPickerMode.File, listOf("*/*")) { uri ->
        if (uri != null) submit { loading.withLoading { owner.installPlugin(uri) } }
    }
    val toggle: ((String, Boolean) -> Unit)? = if (busy || refreshing) null else { key, enabled ->
        submit { loading.withLoading { owner.setPluginEnabled(key, enabled) } }
    }
    val uninstall: ((String) -> Unit)? = if (busy || refreshing) null else { key ->
        submit {
            if (confirmation.awaitConfirm(uninstallTitle, uninstallMessage) == ConfirmResult.Confirmed) {
                loading.withLoading { owner.uninstallPlugin(key) }
            }
        }
    }


    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) {
            query = ""
            searchExpanded = false
        }
    }

    val content = when (state) {
        PluginManagementUiState.Loading -> PluginPageContent.Loading
        is PluginManagementUiState.Unavailable -> PluginPageContent.Unavailable(state.reason)
        is PluginManagementUiState.Ready -> {
            val plugins = state.plugins
                .filter { plugin ->
                    query.isBlank() || listOf(plugin.name, plugin.coordinate, plugin.vendor, plugin.versionName)
                        .any { it.contains(query, ignoreCase = true) }
                }
                .sortedWith(
                    compareByDescending<ManagedPluginUi> { actionFirst && it.actionAvailable }
                        .thenByDescending { enabledFirst && it.enabled }
                        .thenBy { it.name.lowercase() },
                )
                .map { it.toModuleItem(withdrawnMessage) }
            PluginPageContent.Ready(plugins, state.invalidInstallations, state.refreshing)
        }
    }

    when (LocalUiMode.current) {
        UiMode.Material -> PluginPageMaterial(
            content = content,
            query = query,
            onQueryChange = { query = it },
            actionFirst = actionFirst,
            enabledFirst = enabledFirst,
            onToggleActionFirst = { actionFirst = !actionFirst },
            onToggleEnabledFirst = { enabledFirst = !enabledFirst },
            bottomInnerPadding = bottomInnerPadding,
            onOpenRepository = null,
            onRefresh = { if (!busy) owner.refreshPlugins() },
            onInstall = if (busy || refreshing) null else install,
            onToggle = toggle,
            onUninstall = uninstall,
            onAction = null,
            onUpdate = null,
            onShortcut = null,
        )

        UiMode.Miuix -> PluginPageMiuix(
            content = content,
            searchStatus = SearchStatus(
                label = stringResource(Res.string.plugin_search),
                searchText = query,
                current = if (searchExpanded) SearchStatus.Status.EXPANDED else SearchStatus.Status.COLLAPSED,
                resultStatus = SearchStatus.ResultStatus.SHOW,
            ),
            onSearchStatusChange = {
                query = it.searchText
                searchExpanded = it.shouldExpand()
            },
            actionFirst = actionFirst,
            enabledFirst = enabledFirst,
            onToggleActionFirst = { actionFirst = !actionFirst },
            onToggleEnabledFirst = { enabledFirst = !enabledFirst },
            bottomInnerPadding = bottomInnerPadding,
            isCurrentPage = isCurrentPage,
            onOpenRepository = null,
            onRefresh = { if (!busy) owner.refreshPlugins() },
            onInstall = if (busy || refreshing) null else install,
            onToggle = toggle,
            onUninstall = uninstall,
            onAction = null,
            onUpdate = null,
            onShortcut = null,
        )
    }
}

private fun ManagedPluginUi.toModuleItem(withdrawnMessage: String) = PluginModuleItem(
    key = key,
    name = name,
    version = versionName,
    author = vendor,
    description = listOf(coordinate, target, if (withdrawn) withdrawnMessage else "").filter(String::isNotBlank).joinToString("\n"),
    enabled = enabled,
    bundled = bundled,
    withdrawn = withdrawn,
    actionAvailable = actionAvailable,
    updateAvailable = false,
)
