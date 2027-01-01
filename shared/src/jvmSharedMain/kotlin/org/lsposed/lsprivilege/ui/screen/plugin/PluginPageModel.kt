package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.runtime.Immutable

@Immutable
data class PluginModuleItem(
    val key: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val coordinate: String = "",
    val enabled: Boolean,
    val bundled: Boolean,
    val withdrawn: Boolean = false,
    val pending: Boolean = false,
    val attacks: List<org.lsposed.lsprivilege.PluginAttackUiEntry> = emptyList(),
    val pluginUiEntries: List<org.lsposed.lsprivilege.PluginUiEntry> = emptyList(),
    val updateAvailable: Boolean = false,
    val icon: org.lsposed.lsprivilege.plugin.api.PluginManifestIconRef? = null,
) {
    val actionAvailable: Boolean get() = attacks.isNotEmpty()
}

sealed interface PluginPageContent {
    data object Loading : PluginPageContent

    @Immutable
    data class Ready(
        val plugins: List<PluginModuleItem>,
        val invalidInstallations: Map<String, org.lsposed.lsprivilege.UnavailablePluginUi> = emptyMap(),
        val refreshing: Boolean = false,
    ) : PluginPageContent

    @Immutable
    data class Unavailable(val reason: String) : PluginPageContent
}

/** One explicit ordering, retained while individual plugin commands finish. */
enum class PluginSort { NAME, STATUS, ACTION }
