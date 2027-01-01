package org.lsposed.lsprivilege

import androidx.compose.runtime.Immutable
import org.lsposed.lsprivilege.plugin.api.PluginManifestIconRef
import org.lsposed.lsprivilege.plugin.api.PluginIdentity

/** Platform-neutral projection of the Host's installed plugin inventory. */
sealed interface PluginManagementUiState {
    data object Loading : PluginManagementUiState

    @Immutable
    data class Ready(
        val plugins: List<ManagedPluginUi>,
        val invalidInstallations: Map<String, UnavailablePluginUi> = emptyMap(),
        val refreshing: Boolean = false,
    ) : PluginManagementUiState

    @Immutable
    data class Unavailable(val reason: String) : PluginManagementUiState
}

/** One exact installed plugin release shown by the restored KernelSU module-card layout. */
@Immutable
data class ManagedPluginUi(
    val key: String,
    val identity: PluginIdentity,
    val name: String,
    val versionName: String,
    val coordinate: String,
    val target: String,
    val versionCode: Long,
    val author: String,
    val description: String,
    val updateUrl: String? = null,
    val icon: PluginManifestIconRef? = null,
    val publicCapabilities: List<String> = emptyList(),
    val modules: List<String> = emptyList(),
    val runtime: PluginContextUi? = null,
    val enabled: Boolean,
    val bundled: Boolean,
    val withdrawn: Boolean = false,
    val actionAvailable: Boolean,
    val pluginUiEntries: List<PluginUiEntry> = emptyList(),
)

/** Facts from an already prepared exact Context, never a request to prepare one for display. */
@Immutable
data class PluginContextUi(
    val domainId: String,
    val moduleId: String,
    val locale: String,
    val processUid: Int,
)
