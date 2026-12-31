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
import org.lsposed.lsprivilege.ui.component.BackTopBar
import org.lsposed.lsprivilege.ui.component.CenteredListState
import org.lsposed.lsprivilege.ui.component.PluginInformationDisclosure
import org.lsposed.lsprivilege.ui.component.PluginInformationGroup
import org.lsposed.lsprivilege.ui.component.PluginInformationText
import org.lsposed.lsprivilege.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.ui.kit.Spacing
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator

@Composable
fun PluginLoadIssuesScreen() {
    val navigator = LocalNavigator.current
    val state = LocalUiCompositionOwner.current.pluginManagementState()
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
                    items(state.invalidInstallations.entries.toList(), key = { it.key }) { (address, reason) ->
                        PluginInformationGroup(stringResource(Res.string.plugins_load_issue_package, address.take(12))) {
                            PluginInformationText(stringResource(Res.string.plugins_load_issue_not_loaded), secondary = true)
                            PluginInformationDisclosure(stringResource(Res.string.plugins_load_issue_details), inGroup = true,
                                modifier = Modifier.testTag("plugin.issue.$address")) {
                                SelectionContainer { PluginInformationText("$address\n\n$reason") }
                            }
                        }
                    }
                }
            }
        }
    }
}
