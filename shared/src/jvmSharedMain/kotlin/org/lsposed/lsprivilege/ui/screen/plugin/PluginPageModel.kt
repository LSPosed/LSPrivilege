package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.runtime.Immutable

@Immutable
data class PluginModuleItem(
    val key: String,
    val name: String,
    val version: String,
    val author: String,
    val description: String,
    val enabled: Boolean,
    val bundled: Boolean,
    val withdrawn: Boolean = false,
    val actionAvailable: Boolean,
    val updateAvailable: Boolean = false,
)

sealed interface PluginPageContent {
    data object Loading : PluginPageContent

    @Immutable
    data class Ready(
        val plugins: List<PluginModuleItem>,
        val invalidInstallations: List<String> = emptyList(),
        val refreshing: Boolean = false,
    ) : PluginPageContent

    @Immutable
    data class Unavailable(val reason: String) : PluginPageContent
}
