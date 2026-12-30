package org.lsposed.lsprivilege

import androidx.lifecycle.ViewModelProvider
import org.lsposed.lsprivilege.domain.diagnostics.CreateDiagnosticReportUseCase
import org.lsposed.lsprivilege.domain.diagnostics.DiagnosticReportUploadPort
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Narrow application-owned UI composition seam consumed by shared Android screens. */
interface UiCompositionOwner {
    val viewModelFactory: ViewModelProvider.Factory
    val createDiagnosticReport: CreateDiagnosticReportUseCase
    val diagnosticReportUpload: DiagnosticReportUploadPort
    @Composable fun pluginManagementState(): PluginManagementUiState
    fun refreshPlugins(): kotlinx.coroutines.Job?
    val pluginUpdatesState: kotlinx.coroutines.flow.StateFlow<PluginUpdatesUiState>
    fun checkPluginUpdates(): kotlinx.coroutines.Job?
    val pluginRepositoryState: kotlinx.coroutines.flow.StateFlow<PluginRepositoryUiState>
    fun refreshPluginRepositories(): kotlinx.coroutines.Job?
    suspend fun savePluginRepository(input: PluginRepositoryConfigInput)
    suspend fun deletePluginRepository(repositoryId: String, expectedRevision: Long?)
    val pluginInstallationState: kotlinx.coroutines.flow.StateFlow<PluginInstallationUiState>
    suspend fun preparePluginInstallation(uri: String)
    suspend fun prepareBundledPluginInstallation()
    fun updatePluginInstallationSelection(selection: PluginInstallationSelection)
    suspend fun checkPluginInstallation()
    fun confirmPluginInstallation(acceptRisks: Boolean): kotlinx.coroutines.Job?
    fun markPluginInstallationPresented()
    fun cancelPluginInstallation()
    suspend fun setPluginEnabled(key: String, enabled: Boolean)
    suspend fun uninstallPlugin(key: String)
    suspend fun openPluginUi(exactRef: org.lsposed.lsprivilege.plugin.api.ExactExtensionRef): PluginUiOpenResult
    suspend fun selectPluginEntryImplementations(request: PluginEntrySelectionRequest, selections: List<PluginEntrySelection>)
    suspend fun pluginEntrySelectionDirectory(): PluginEntrySelectionDirectory
    suspend fun preparePluginEntrySelection(target: PluginEntrySelectionTarget): PluginEntrySelectionInspection
    val pluginRunState: kotlinx.coroutines.flow.StateFlow<PluginRunUiState>
    suspend fun selectAttack(exactRef: org.lsposed.lsprivilege.plugin.api.ExactExtensionRef): PluginAttackSelectionResult
    fun selectAttackUiProfile(exactRef: org.lsposed.lsprivilege.plugin.api.ExactExtensionRef): Boolean
    @Composable fun PluginRunPanel(onRunController: (PluginRunController) -> Unit)
}

val LocalUiCompositionOwner = staticCompositionLocalOf<UiCompositionOwner> {
    error("UiCompositionOwner is not installed")
}
