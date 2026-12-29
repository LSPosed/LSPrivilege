package org.lsposed.lsprivilege

import androidx.compose.runtime.Immutable

/** Platform-neutral projection of the Host's installed plugin inventory. */
sealed interface PluginManagementUiState {
    data object Loading : PluginManagementUiState

    @Immutable
    data class Ready(
        val plugins: List<ManagedPluginUi>,
        val invalidInstallations: List<String> = emptyList(),
        val refreshing: Boolean = false,
    ) : PluginManagementUiState

    @Immutable
    data class Unavailable(val reason: String) : PluginManagementUiState
}

/** One exact installed plugin release shown by the restored KernelSU module-card layout. */
@Immutable
data class ManagedPluginUi(
    val key: String,
    val name: String,
    val versionName: String,
    val vendor: String,
    val coordinate: String,
    val target: String,
    val enabled: Boolean,
    val bundled: Boolean,
    val withdrawn: Boolean = false,
    val actionAvailable: Boolean,
)
