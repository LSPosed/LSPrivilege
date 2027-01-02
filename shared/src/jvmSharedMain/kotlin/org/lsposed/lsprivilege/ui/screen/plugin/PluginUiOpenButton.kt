package org.lsposed.lsprivilege.ui.screen.plugin

import kotlinx.coroutines.launch
import org.lsposed.lsprivilege.shared.generated.resources.run_selection_busy
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.PluginUiEntry
import org.lsposed.lsprivilege.shared.generated.resources.Res
import org.lsposed.lsprivilege.shared.generated.resources.plugin_ui_open
import org.lsposed.lsprivilege.plugin.ui.component.ActionButton
import org.lsposed.lsprivilege.plugin.ui.component.ActionChoices
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator
import org.lsposed.lsprivilege.ui.navigation3.PluginEntryIdentity
import org.lsposed.lsprivilege.ui.navigation3.Route

@Composable
internal fun PluginUiOpenButton(entries: List<PluginUiEntry>, pluginKey: String, enabled: Boolean = true, cardStyle: Boolean = false, showLabel: Boolean = true) {
    if (entries.isEmpty()) return
    val navigator = LocalNavigator.current
    ActionChoices(
        items = entries.map { entry ->
            if (entries.count { it.id == entry.id } == 1) entry.id
            else "${entry.id} · ${entry.exactRef.module.moduleId} · ${entry.exactRef.extensionId}"
        },
        onSelect = { index -> entries.getOrNull(index)?.let { navigator.push(Route.PluginUi(PluginEntryIdentity.from(it.exactRef))) } },
    ) { choose ->
        if (cardStyle) {
            org.lsposed.lsprivilege.plugin.ui.component.CompactActionButton(
                stringResource(Res.string.plugin_ui_open), choose, Modifier.testTag("plugin.open.$pluginKey"), enabled,
                icon = org.lsposed.lsprivilege.plugin.ui.icon.Icons.Rounded.Code.resolve(org.lsposed.lsprivilege.plugin.ui.LocalUiMode.current),
                showLabel = showLabel,
            )
        } else {
            ActionButton(stringResource(Res.string.plugin_ui_open), choose, Modifier.testTag("plugin.open.$pluginKey"), enabled)
        }
    }
}

/** The list and details share the same selection command and its result handling. */
@Composable
internal fun rememberPluginAction(onOpenRun: () -> Unit): (org.lsposed.lsprivilege.plugin.api.ExactExtensionRef) -> Unit {
    val owner = org.lsposed.lsprivilege.LocalUiCompositionOwner.current
    val navigator = LocalNavigator.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val notify = org.lsposed.lsprivilege.ui.platform.rememberPlatformMessage()
    val busyMessage = stringResource(org.lsposed.lsprivilege.shared.generated.resources.Res.string.run_selection_busy)
    return { exact ->
        val origin = navigator.current()
        scope.launch {
            when (val result = owner.selectAttack(exact)) {
                org.lsposed.lsprivilege.PluginAttackSelectionResult.Selected -> if (navigator.current() == origin) onOpenRun()
                org.lsposed.lsprivilege.PluginAttackSelectionResult.Busy -> notify(busyMessage)
                org.lsposed.lsprivilege.PluginAttackSelectionResult.Superseded -> Unit
                is org.lsposed.lsprivilege.PluginAttackSelectionResult.NeedsSelection -> if (navigator.current() == origin) {
                    onOpenRun()
                    navigator.push(Route.PluginEntrySelection(PluginEntryIdentity.from(result.request.entry.exactRef)))
                }
                is org.lsposed.lsprivilege.PluginAttackSelectionResult.Failed -> notify(result.reason)
            }
        }
    }
}
