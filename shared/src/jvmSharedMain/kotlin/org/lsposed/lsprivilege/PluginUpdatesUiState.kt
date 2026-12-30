package org.lsposed.lsprivilege

import androidx.compose.runtime.Immutable
import org.lsposed.lsprivilege.domain.update.PluginUpdateStatus

@Immutable
data class PluginUpdatesUiState(
    val checking: Boolean = false,
    val results: Map<String, PluginUpdateStatus> = emptyMap(),
    val failure: String? = null,
)
