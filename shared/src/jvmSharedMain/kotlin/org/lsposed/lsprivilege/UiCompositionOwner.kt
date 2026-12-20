package org.lsposed.lsprivilege

import androidx.lifecycle.ViewModelProvider
import org.lsposed.lsprivilege.domain.diagnostics.CreateDiagnosticReportUseCase
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf

/** Narrow application-owned UI composition seam consumed by shared Android screens. */
interface UiCompositionOwner {
    val viewModelFactory: ViewModelProvider.Factory
    val createDiagnosticReport: CreateDiagnosticReportUseCase
    @Composable fun PluginRunPanel(onRunController: (PluginRunController) -> Unit)
}

val LocalUiCompositionOwner = staticCompositionLocalOf<UiCompositionOwner> {
    error("UiCompositionOwner is not installed")
}
