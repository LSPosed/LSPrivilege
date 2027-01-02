package org.lsposed.lsprivilege

import android.app.Application
import androidx.lifecycle.ViewModelProvider
import org.lsposed.lsprivilege.domain.diagnostics.CreateDiagnosticReportUseCase
import androidx.compose.runtime.Composable
import org.lsposed.lsprivilege.data.runhost.client.AndroidPluginRunLauncher

/** Android process entry that creates the sole UI composition root only in the package main process. */
class LSPrivilegeApp : Application(), UiCompositionOwner {
    private var mainContainer: AppContainer? = null

    /** Main-process application composition root; secondary-process access fails closed. */
    val container: AppContainer
        get() = checkNotNull(mainContainer) { "UI container is unavailable in this process" }

    val buildInfo = AppBuildInfo(
        applicationId = BuildConfig.APPLICATION_ID,
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE.toLong(),
        isPrBuild = BuildConfig.IS_PR_BUILD,
        fileProviderAuthority = "${BuildConfig.APPLICATION_ID}.lsprivilege.fileprovider",
    )

    override val viewModelFactory: ViewModelProvider.Factory get() = container.viewModelFactory
    override val createDiagnosticReport: CreateDiagnosticReportUseCase get() = container.createDiagnosticReport
    override val diagnosticReportUpload get() = container.diagnosticReportUpload
    @Composable override fun pluginManagementState(): PluginManagementUiState =
        container.pluginManagementState()
    override fun refreshPlugins() = container.refreshPlugins()
    override val pluginUpdatesState get() = container.pluginUpdatesState
    override fun checkPluginUpdates() = container.checkPluginUpdates()
    override val pluginRepositoryState get() = container.pluginRepositoryState
    override fun refreshPluginRepositories() = container.refreshPluginRepositories()
    override suspend fun savePluginRepository(input: PluginRepositoryConfigInput) = container.savePluginRepository(input)
    override suspend fun deletePluginRepository(repositoryId: String, expectedRevision: Long?) =
        container.deletePluginRepository(repositoryId, expectedRevision)
    override val pluginInstallationState get() = container.pluginInstallationState
    suspend override fun preparePluginInstallation(uri: String) = container.preparePluginInstallation(uri)
    suspend override fun prepareBundledPluginInstallation() = container.prepareBundledPluginInstallation()
    override fun updatePluginInstallationSelection(selection: org.lsposed.lsprivilege.PluginInstallationSelection) = container.updatePluginInstallationSelection(selection)
    suspend override fun checkPluginInstallation() = container.checkPluginInstallation()
    override fun confirmPluginInstallation(acceptRisks: Boolean) = container.confirmPluginInstallation(acceptRisks)
    override fun markPluginInstallationPresented() = container.markPluginInstallationPresented()
    override fun cancelPluginInstallation() = container.cancelPluginInstallation()
    override suspend fun setPluginEnabled(key: String, enabled: Boolean) = container.setPluginEnabled(key, enabled)
    override suspend fun uninstallPlugin(key: String) = container.uninstallPlugin(key)
    override suspend fun openPluginUi(exactRef: org.lsposed.lsprivilege.plugin.api.ExactExtensionRef) = container.openPluginUi(exactRef)
    override suspend fun selectPluginEntryImplementations(request: PluginEntrySelectionRequest, selections: List<PluginEntrySelection>) =
        container.selectPluginEntryImplementations(request, selections)
    override suspend fun pluginEntrySelectionDirectory() = container.pluginEntrySelectionDirectory()
    override suspend fun preparePluginEntrySelection(target: PluginEntrySelectionTarget) = container.preparePluginEntrySelection(target)
    override val pluginRunState get() = container.pluginRunState
    @Composable override fun pluginRunState() = container.pluginRunState()
    override suspend fun selectAttack(exactRef: org.lsposed.lsprivilege.plugin.api.ExactExtensionRef) = container.selectAttack(exactRef)
    @Composable override fun PluginRunPanel(onRunController: (PluginRunController) -> Unit) =
        container.PluginRunPanel(onRunController)
    @Composable override fun PluginRunDialog() = container.PluginRunDialog()

    /** True only when this process owns the UI DataStores and composition root. */
    val hasUiContainer: Boolean
        get() = mainContainer != null

    override fun onCreate() {
        super.onCreate()
        if (isMainApplicationProcess(Application.getProcessName(), packageName)) {
            mainContainer = AppContainer(
                context = this,
                buildInfo = buildInfo,
                pluginRunLauncher = AndroidPluginRunLauncher(this) { container.containerLoggingPreferences() },
            )
        }
    }

    companion object {
        /** @return True only for the exact package process, never `:flowhost` or another suffix. */
        fun isMainApplicationProcess(processName: String?, packageName: String): Boolean =
            processName == packageName
    }
}
