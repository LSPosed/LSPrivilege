package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.PluginUiEntry
import org.lsposed.lsprivilege.shared.generated.resources.Res
import org.lsposed.lsprivilege.shared.generated.resources.plugin_ui_open
import org.lsposed.lsprivilege.ui.component.ActionButton
import org.lsposed.lsprivilege.ui.component.ActionChoices
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator
import org.lsposed.lsprivilege.ui.navigation3.PluginEntryIdentity
import org.lsposed.lsprivilege.ui.navigation3.Route

@Composable
internal fun PluginUiOpenButton(entries: List<PluginUiEntry>, pluginKey: String, enabled: Boolean = true) {
    if (entries.isEmpty()) return
    val navigator = LocalNavigator.current
    ActionChoices(
        items = entries.map { entry ->
            if (entries.count { it.id == entry.id } == 1) entry.id
            else "${entry.id} · ${entry.exactRef.module.moduleId} · ${entry.exactRef.extensionId}"
        },
        onSelect = { index -> entries.getOrNull(index)?.let { navigator.push(Route.PluginUi(PluginEntryIdentity.from(it.exactRef))) } },
    ) { choose ->
        ActionButton(stringResource(Res.string.plugin_ui_open), choose, Modifier.testTag("plugin.open.$pluginKey"), enabled)
    }
}
