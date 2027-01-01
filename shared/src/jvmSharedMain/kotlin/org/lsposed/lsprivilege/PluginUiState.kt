package org.lsposed.lsprivilege

import kotlinx.coroutines.flow.StateFlow
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.pluginui.PluginUi

/** An exact static contribution; reading this directory does not construct a page. */
data class PluginUiEntry(val exactRef: ExactExtensionRef, val id: String)

/** Held by the existing navigation entry owner for the lifetime of this ordinary page object. */
class PreparedPluginUi internal constructor(
    val entry: PluginUiEntry,
    val ui: PluginUi,
    val locale: StateFlow<String>,
) {
    val title: String
        get() = try {
            ui.title.takeIf(String::isNotBlank) ?: entry.id
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            entry.id
        }
}

sealed interface PluginUiOpenResult {
    data class Ready(val page: PreparedPluginUi) : PluginUiOpenResult
    data class NeedsSelection(val request: PluginEntrySelectionRequest) : PluginUiOpenResult
    data class Failed(val reason: String) : PluginUiOpenResult
}
