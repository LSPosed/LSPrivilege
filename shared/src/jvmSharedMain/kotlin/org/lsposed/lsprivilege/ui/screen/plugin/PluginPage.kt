package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import org.lsposed.lsprivilege.domain.update.PluginUpdateStatus
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode

/** Both themes consume the same Host snapshot and submit the same management commands. */
@Composable
fun PluginPage(
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean = true,
    onOpenRun: () -> Unit = {},
) {
    val owner = LocalUiCompositionOwner.current
    val state = owner.pluginManagementState()
    val updates by owner.pluginUpdatesState.collectAsStateWithLifecycle()
    val runState by owner.pluginRunState.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var sort by rememberSaveable { mutableStateOf(PluginSort.NAME) }
    val refreshing = state == PluginManagementUiState.Loading ||
        (state as? PluginManagementUiState.Ready)?.refreshing == true
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var pendingCounts by remember { mutableStateOf(emptyMap<String, Int>()) }
    var requestedEnabled by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    val pendingKeys = pendingCounts.keys
    val notify = org.lsposed.lsprivilege.ui.platform.rememberPlatformMessage()
    val busyMessage = stringResource(Res.string.run_selection_busy)
    val navigator = org.lsposed.lsprivilege.ui.navigation3.LocalNavigator.current
    var orderRevision by remember { mutableStateOf(0) }
    val orderedKeys = remember(sort, orderRevision) { mutableListOf<String>() }
    val confirmation = rememberConfirmDialog()
    val failureDialog = rememberConfirmDialog()
    val loading = rememberLoadingDialog()
    val failureTitle = stringResource(Res.string.plugin_command_failed)
    val uninstallTitle = stringResource(Res.string.uninstall)
    val uninstallMessage = stringResource(Res.string.plugin_uninstall_message)

    fun submit(block: suspend () -> Unit) {
        if (busy || refreshing || pendingKeys.isNotEmpty()) return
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
        if (uri != null) submit { loading.withLoading { owner.preparePluginInstallation(uri) } }
    }
    fun submitItem(key: String, block: suspend () -> Unit) {
        if (busy || refreshing) return
        pendingCounts = pendingCounts + (key to (pendingCounts.getOrDefault(key, 0) + 1))
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                failureDialog.showConfirm(failureTitle, failure.message ?: failure.javaClass.simpleName)
            } finally {
                val remaining = pendingCounts.getValue(key) - 1
                if (remaining == 0) {
                    pendingCounts = pendingCounts - key
                    requestedEnabled = requestedEnabled - key
                } else pendingCounts = pendingCounts + (key to remaining)
            }
        }
    }

    val toggle: ((String, Boolean) -> Unit)? = if (busy || refreshing) null else { key, enabled ->
        requestedEnabled = requestedEnabled + (key to enabled)
        submitItem(key) { owner.setPluginEnabled(key, enabled) }
    }
    val uninstall: ((String) -> Unit)? = if (busy || refreshing) null else { key ->
        submit {
            if (confirmation.awaitConfirm(uninstallTitle, uninstallMessage) == ConfirmResult.Confirmed) {
                owner.uninstallPlugin(key)
            }
        }
    }



    val refresh: () -> Unit = {
        if (!busy && pendingKeys.isEmpty()) {
            owner.checkPluginUpdates()
            val job = owner.refreshPlugins()
            if (job != null) scope.launch {
                job.join()
                orderRevision++
            }
        }
    }

    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) {
            query = ""
            searchExpanded = false
        }
    }

    val action: (org.lsposed.lsprivilege.plugin.api.ExactExtensionRef) -> Unit = { exact ->
        scope.launch {
            when (val result = owner.selectAttack(exact)) {
                org.lsposed.lsprivilege.PluginAttackSelectionResult.Selected -> onOpenRun()
                org.lsposed.lsprivilege.PluginAttackSelectionResult.Busy -> notify(busyMessage)
                org.lsposed.lsprivilege.PluginAttackSelectionResult.Superseded -> Unit
                is org.lsposed.lsprivilege.PluginAttackSelectionResult.NeedsSelection -> if (
                    navigator.current() == org.lsposed.lsprivilege.ui.navigation3.Route.Main
                ) {
                    onOpenRun()
                    navigator.push(org.lsposed.lsprivilege.ui.navigation3.Route.PluginEntrySelection(
                        org.lsposed.lsprivilege.ui.navigation3.PluginEntryIdentity.from(result.request.entry.exactRef),
                    ))
                }
                is org.lsposed.lsprivilege.PluginAttackSelectionResult.Failed -> notify(result.reason)
            }
        }
    }

    val content = when (state) {
        PluginManagementUiState.Loading -> PluginPageContent.Loading
        is PluginManagementUiState.Unavailable -> PluginPageContent.Unavailable(state.reason)
        is PluginManagementUiState.Ready -> {
            val available = state.plugins.filterNot { it.withdrawn }.map { plugin ->
                plugin.copy(actionAvailable = runState.attacks.any { it.exactRef.module.plugin == plugin.identity })
            }
            if (orderedKeys.isEmpty()) {
                orderedKeys.addAll(available.sortedWith(
                    compareByDescending<ManagedPluginUi> { sort == PluginSort.ACTION && (it.actionAvailable || it.pluginUiEntries.isNotEmpty()) }
                        .thenByDescending { sort == PluginSort.STATUS && it.enabled }
                        .thenBy { it.name.lowercase() }
                        .thenBy { it.key },
                ).map { it.key })
            }
            val known = orderedKeys.toSet()
            orderedKeys.addAll(available.filter { it.key !in known }.map { it.key })
            val positions = orderedKeys.withIndex().associate { it.value to it.index }
            val plugins = available
                .filter { plugin ->
                    query.isBlank() || listOfNotNull(plugin.name, plugin.coordinate, plugin.author, plugin.versionName)
                        .any { it.contains(query, ignoreCase = true) }
                }
                .sortedBy { positions.getValue(it.key) }
                .map { plugin ->
                    plugin.toModuleItem(
                        attacks = runState.attacks.filter { entry -> entry.exactRef.module.plugin == plugin.identity },
                        updateStatus = updates.results[plugin.key],
                    ).copy(
                        pending = plugin.key in pendingKeys,
                        enabled = requestedEnabled[plugin.key] ?: plugin.enabled,
                    )
                }
            PluginPageContent.Ready(plugins, state.invalidInstallations, state.refreshing)
        }
    }

    when (LocalUiMode.current) {
        UiMode.Material -> PluginPageMaterial(
            content = content,
            query = query,
            onQueryChange = { query = it },
            sort = sort,
            onSortChange = { sort = it },
            onOpenDetails = { navigator.push(org.lsposed.lsprivilege.ui.navigation3.Route.PluginDetails(it)) },
            bottomInnerPadding = bottomInnerPadding,
            onOpenRepository = { navigator.push(org.lsposed.lsprivilege.ui.navigation3.Route.PluginRepository) },
            onRefresh = refresh,
            onInstall = if (busy || refreshing || pendingKeys.isNotEmpty()) null else install,
            onInstallBundled = if (busy || refreshing) null else ({ submit { loading.withLoading { owner.prepareBundledPluginInstallation() } } }),
            onToggle = toggle,
            onUninstall = uninstall,
            onAction = action,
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
            sort = sort,
            onSortChange = { sort = it },
            onOpenDetails = { navigator.push(org.lsposed.lsprivilege.ui.navigation3.Route.PluginDetails(it)) },
            bottomInnerPadding = bottomInnerPadding,
            isCurrentPage = isCurrentPage,
            onOpenRepository = { navigator.push(org.lsposed.lsprivilege.ui.navigation3.Route.PluginRepository) },
            onRefresh = refresh,
            onInstall = if (busy || refreshing || pendingKeys.isNotEmpty()) null else install,
            onInstallBundled = if (busy || refreshing) null else ({ submit { loading.withLoading { owner.prepareBundledPluginInstallation() } } }),
            onToggle = toggle,
            onUninstall = uninstall,
            onAction = action,
            onUpdate = null,
            onShortcut = null,
        )
    }
}

private fun ManagedPluginUi.toModuleItem(
    attacks: List<org.lsposed.lsprivilege.PluginAttackUiEntry>,
    updateStatus: PluginUpdateStatus?,
) = PluginModuleItem(
    key = key,
    name = name,
    version = versionName,
    author = author.orEmpty(),
    coordinate = coordinate,
    description = description.orEmpty(),
    enabled = enabled,
    bundled = bundled,
    withdrawn = withdrawn,
    attacks = attacks,
    pluginUiEntries = pluginUiEntries,
    updateAvailable = updateStatus == PluginUpdateStatus.UPDATE_AVAILABLE,
    icon = icon,
)
