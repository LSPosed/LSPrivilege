package org.lsposed.lsprivilege.ui.screen.home

import androidx.compose.runtime.Immutable
import org.lsposed.lsprivilege.PluginRunReadiness
import org.lsposed.lsprivilege.PluginRunUiState
import org.lsposed.lsprivilege.plugin.api.AttackStatusKind

/** Immutable device and application identity rendered by both home-page skins. */
@Immutable
data class SystemInfo(
    val kernelVersion: String,
    val appVersion: String,
    val deviceModel: String,
    val fingerprint: String,
    val selinuxStatus: String,
    val seccompStatus: Int,
    val socManufacturer: String = "",
    val socModel: String = "",
    val androidVersion: String = "",
) {
    val processor: String
        get() = listOf(socManufacturer, socModel)
            .map(String::trim)
            .filter { it.isNotEmpty() && !it.equals("unknown", ignoreCase = true) }
            .distinctBy(String::lowercase)
            .joinToString(" ")
}

internal fun PluginRunUiState.toHomeRunUiState(): HomeRunUiState {
    val kind = if (preparing) HomeRunStatusKind.Loading else when (controller.readiness) {
        PluginRunReadiness.Loading -> HomeRunStatusKind.Loading
        PluginRunReadiness.NoAttackSelected -> HomeRunStatusKind.NoAttackSelected
        PluginRunReadiness.NeedsSelection -> HomeRunStatusKind.NeedsSelection
        PluginRunReadiness.UiProfileRequired -> HomeRunStatusKind.UiProfileRequired
        PluginRunReadiness.Unavailable -> HomeRunStatusKind.Unavailable
        PluginRunReadiness.Ready -> when (status.kind) {
            AttackStatusKind.Unknown -> HomeRunStatusKind.Unknown
            AttackStatusKind.Supported -> HomeRunStatusKind.Supported
            AttackStatusKind.Unsupported -> HomeRunStatusKind.Unsupported
            AttackStatusKind.MissingConfiguration -> HomeRunStatusKind.MissingConfiguration
        }
    }
    val sessionStatusVisible = controller.readiness == PluginRunReadiness.Ready && !preparing
    val description = when {
        sessionStatusVisible -> status.description
        kind == HomeRunStatusKind.Unavailable -> controller.reason
        else -> null
    }?.takeIf(String::isNotBlank)
    return HomeRunUiState(
        kind = kind,
        title = status.title?.takeIf { sessionStatusVisible && it.isNotBlank() },
        description = description,
        selectionError = selectionError?.takeIf { it.isNotBlank() && it != description },
        definition = selectedEntry,
    )
}
