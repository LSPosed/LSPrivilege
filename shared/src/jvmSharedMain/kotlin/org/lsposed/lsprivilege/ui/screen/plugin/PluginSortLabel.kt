package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.*

@Composable
internal fun pluginSortLabel(sort: PluginSort): String = stringResource(when (sort) {
    PluginSort.NAME -> Res.string.plugin_sort_name
    PluginSort.STATUS -> Res.string.plugin_sort_status
    PluginSort.ACTION -> Res.string.plugin_sort_action
})
