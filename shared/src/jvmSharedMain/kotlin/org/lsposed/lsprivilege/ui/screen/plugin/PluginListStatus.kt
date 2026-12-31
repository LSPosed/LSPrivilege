package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.component.CenteredListState
import org.lsposed.lsprivilege.ui.component.WarningCard
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator
import org.lsposed.lsprivilege.ui.navigation3.Route

@Composable
internal fun PluginLoadIssuesNotice(count: Int, modifier: Modifier = Modifier) {
    val navigator = LocalNavigator.current
    WarningCard(pluralStringResource(Res.plurals.plugins_load_issues_count, count, count),
        onClick = { navigator.push(Route.PluginLoadIssues) }, modifier = modifier.testTag("plugin.issues.open"))
}

/** Replaces the vendor list only when there are no visible plugin cards. */
@Composable
internal fun PluginListStatus(content: PluginPageContent, searching: Boolean, modifier: Modifier = Modifier) {
    val count = (content as? PluginPageContent.Ready)?.invalidInstallations?.size ?: 0
    Column(modifier) {
        if (count > 0 && !searching) PluginLoadIssuesNotice(count)
        val message = when (content) {
            PluginPageContent.Loading -> Res.string.plugins_loading
            is PluginPageContent.Unavailable -> Res.string.plugins_unavailable
            is PluginPageContent.Ready -> when {
                searching -> Res.string.plugins_search_empty
                count > 0 -> Res.string.plugins_none_available
                else -> Res.string.plugins_empty
            }
        }
        val detail = when (content) {
            is PluginPageContent.Unavailable -> content.reason
            PluginPageContent.Loading -> null
            is PluginPageContent.Ready -> stringResource(when {
                searching -> Res.string.plugins_search_hint
                count > 0 -> Res.string.plugins_none_available_hint
                else -> Res.string.plugins_empty_hint
            })
        }
        CenteredListState(stringResource(message), content is PluginPageContent.Loading,
            Modifier.weight(1f).testTag("plugin.list.status"), detail)
    }
}
