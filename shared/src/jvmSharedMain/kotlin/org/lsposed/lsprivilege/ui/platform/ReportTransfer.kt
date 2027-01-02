package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

import androidx.compose.runtime.Composable
import java.io.File

data class ReportTransferActions(
    val save: (suggestedName: String) -> Unit,
    val share: () -> Unit,
)

/** Bridges shared report controls to the platform document picker and share surface. */
@Composable
expect fun rememberReportTransferActions(
    createReport: suspend () -> File,
    fileProviderAuthority: String,
    shareTitle: String,
    onWorkingChanged: (Boolean) -> Unit,
    onSaveCancelled: () -> Unit,
    onSaved: () -> Unit,
    onFailure: (Throwable) -> Unit,
): ReportTransferActions
