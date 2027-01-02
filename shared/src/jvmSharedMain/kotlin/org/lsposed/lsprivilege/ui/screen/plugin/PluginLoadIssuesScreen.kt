package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.PluginManagementUiState
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.plugin.ui.component.BackTopBar
import org.lsposed.lsprivilege.plugin.ui.component.CenteredListState
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationDisclosure
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationRows
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationTitle
import org.lsposed.lsprivilege.plugin.ui.component.CompactActionButton
import org.lsposed.lsprivilege.plugin.ui.component.dialog.rememberConfirmDialog
import org.lsposed.lsprivilege.plugin.ui.component.dialog.ConfirmResult
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationText
import org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.plugin.ui.kit.Spacing
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator

@Composable
fun PluginLoadIssuesScreen() {
    val navigator = LocalNavigator.current
    val owner = LocalUiCompositionOwner.current
    val state = owner.pluginManagementState()
    val scope = rememberCoroutineScope()
    val confirmation = rememberConfirmDialog()
    val failureDialog = rememberConfirmDialog()
    var pending by remember { mutableStateOf<String?>(null) }
    val uninstallTitle = stringResource(Res.string.uninstall)
    val uninstallMessage = stringResource(Res.string.plugin_uninstall_message)
    val failureTitle = stringResource(Res.string.plugin_command_failed)
    fun uninstall(address: String) {
        if (pending != null) return
        pending = address
        scope.launch {
            try {
                if (confirmation.awaitConfirm(uninstallTitle, uninstallMessage) == ConfirmResult.Confirmed) {
                    owner.uninstallPlugin("invalid:$address")
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (failure: Exception) {
                failureDialog.showConfirm(failureTitle, failure.message ?: failure.javaClass.simpleName)
            } finally { pending = null }
        }
    }
    LocalUiKit.current.Page(
        topBar = { BackTopBar(stringResource(Res.string.plugins_load_issues_title), navigator::pop) }, bottomBar = {},
    ) {
        when (state) {
            PluginManagementUiState.Loading -> CenteredListState(stringResource(Res.string.plugins_loading), true)
            is PluginManagementUiState.Unavailable -> CenteredListState(stringResource(Res.string.plugins_unavailable), false, detail = state.reason)
            is PluginManagementUiState.Ready -> {
                if (state.invalidInstallations.isEmpty()) {
                    CenteredListState(stringResource(Res.string.plugins_load_issues_none), false)
                } else LazyColumn(Modifier.fillMaxSize().navigationBarsPadding().testTag("plugin.issues.page"),
                    contentPadding = PaddingValues(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    item { PluginInformationText(stringResource(Res.string.plugins_load_issues_summary), secondary = true) }
                    items(state.invalidInstallations.entries.toList(), key = { it.key }) { (address, issue) ->
                        PluginInformationRows {
                            Column(Modifier.padding(Spacing.lg).testTag("plugin.issue.card.$address"),
                                verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                                if (issue.releases.isEmpty()) {
                                    PluginInformationTitle(stringResource(Res.string.plugins_load_issue_unknown))
                                } else issue.releases.forEach { release ->
                                    Column {
                                        PluginInformationTitle(release.name ?: stringResource(Res.string.plugins_load_issue_unknown))
                                        if (release.versionName != null || release.versionCode != null) {
                                            PluginInformationText("${release.versionName ?: "—"} (${release.versionCode ?: "—"})", secondary = true)
                                        }
                                        release.author?.let { PluginInformationText(it, secondary = true) }
                                        release.description?.let { PluginInformationText(it) }
                                    }
                                }
                                PluginInformationText(stringResource(Res.string.plugins_load_issue_not_loaded), secondary = true)
                                PluginInformationDisclosure(stringResource(Res.string.plugins_load_issue_details), inGroup = true,
                                    modifier = Modifier.testTag("plugin.issue.$address")) {
                                    SelectionContainer { PluginInformationText("$address\n\n${issue.reason}") }
                                }
                                CompactActionButton(uninstallTitle, { uninstall(address) },
                                    modifier = Modifier.testTag("plugin.issue.uninstall.$address"),
                                    enabled = pending == null)
                            }
                        }
                    }
                }
            }
        }
    }
}
