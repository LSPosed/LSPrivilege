package org.lsposed.lsprivilege

import androidx.lifecycle.ViewModelProvider
import org.lsposed.lsprivilege.domain.diagnostics.CreateDiagnosticReportUseCase
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Narrow application-owned UI composition seam consumed by shared Android screens. */
interface UiCompositionOwner {
    val viewModelFactory: ViewModelProvider.Factory
    val createDiagnosticReport: CreateDiagnosticReportUseCase
    @Composable fun pluginManagementState(): PluginManagementUiState
    fun refreshPlugins()
    suspend fun installPlugin(uri: String)
    suspend fun setPluginEnabled(key: String, enabled: Boolean)
    suspend fun uninstallPlugin(key: String)
    @Composable fun PluginRunPanel(onRunController: (PluginRunController) -> Unit)
}

val LocalUiCompositionOwner = staticCompositionLocalOf<UiCompositionOwner> {
    error("UiCompositionOwner is not installed")
}
