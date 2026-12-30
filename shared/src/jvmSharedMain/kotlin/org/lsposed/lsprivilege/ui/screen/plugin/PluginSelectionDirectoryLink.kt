package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.Res
import org.lsposed.lsprivilege.shared.generated.resources.plugin_choice_title
import org.lsposed.lsprivilege.shared.generated.resources.plugin_choice_directory_summary
import org.lsposed.lsprivilege.ui.component.ChoiceListItem
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator
import org.lsposed.lsprivilege.ui.navigation3.Route

@Composable
internal fun PluginSelectionDirectoryLink() {
    val navigator = LocalNavigator.current
    ChoiceListItem(
        title = stringResource(Res.string.plugin_choice_title),
        summary = stringResource(Res.string.plugin_choice_directory_summary),
        modifier = Modifier.testTag("plugin.selection.directory"),
        onClick = { navigator.push(Route.PluginSelectionDirectory) },
    )
}
