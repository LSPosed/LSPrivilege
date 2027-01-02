@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package org.lsposed.lsprivilege.ui.component.material

import org.lsposed.lsprivilege.plugin.ui.component.material.*

import org.lsposed.lsprivilege.plugin.ui.icon.Icons as ProjectIcons

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.lsposed.lsprivilege.ui.LocalAppBuildInfo
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.plugin.ui.component.dialog.rememberLoadingDialog
import org.lsposed.lsprivilege.ui.component.reportUploadAvailabilityText
import org.lsposed.lsprivilege.domain.diagnostics.ReportUploadAvailability
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import org.lsposed.lsprivilege.ui.platform.rememberReportTransferActions

@Composable
fun SendLogBottomSheet(
    onDismiss: () -> Unit,
    snackbarHostState: SnackbarHostState,
    createReport: suspend () -> File,
    uploadAvailability: ReportUploadAvailability,
    exportFilePrefix: String = "LSPrivilege_diagnostic",
) {
    val logSaved = stringResource(Res.string.log_saved)
    val transferFailed = stringResource(Res.string.log_transfer_failed)
    val shareLog = stringResource(Res.string.share_log)
    val loadingDialog = rememberLoadingDialog()
    val haptic = LocalHapticFeedback.current
    val fileProviderAuthority = LocalAppBuildInfo.current.fileProviderAuthority
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.Hidden)
    val scope = rememberCoroutineScope()
    val dismiss = {
        scope.launch { sheetState.hide() }
        onDismiss()
    }

    val reportActions = rememberReportTransferActions(
        createReport = createReport,
        fileProviderAuthority = fileProviderAuthority,
        shareTitle = shareLog,
        onWorkingChanged = { working ->
            if (working) loadingDialog.show() else loadingDialog.hide()
        },
        onSaveCancelled = { dismiss() },
        onSaved = {
            dismiss()
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(logSaved)
            }
        },
        onFailure = {
            scope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(transferFailed)
            }
        },
    )
    ModalBottomSheet(
        onDismissRequest = { dismiss() },
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        content = {
            Text(
                text = stringResource(Res.string.diagnostic_report),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 16.dp),
            )
            Row(
                modifier = Modifier
                    .padding(top = 16.dp, bottom = 16.dp)
                    .align(Alignment.CenterHorizontally)
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    FilledTonalIconButton(
                        modifier = Modifier.size(64.dp),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                            val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH_mm")
                            val current = LocalDateTime.now().format(formatter)
                            reportActions.save("${exportFilePrefix}_${current}.tar.gz")
                        }) {
                        Icon(
                            ProjectIcons.Filled.Save.material,
                            contentDescription = stringResource(resource = Res.string.save_log),
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(resource = Res.string.save_log), textAlign = TextAlign.Center.also {
                            LineHeightStyle(
                                alignment = LineHeightStyle.Alignment.Center, trim = LineHeightStyle.Trim.None
                            )
                        }
                    )
                }
                Spacer(Modifier.width(16.dp))
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    FilledTonalIconButton(
                        modifier = Modifier.size(64.dp),
                        onClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                            reportActions.share()
                        }) {
                        Icon(
                            ProjectIcons.Filled.Share.material,
                            contentDescription = shareLog,
                            modifier = Modifier.align(Alignment.CenterHorizontally)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = shareLog, textAlign = TextAlign.Center.also {
                            LineHeightStyle(
                                alignment = LineHeightStyle.Alignment.Center, trim = LineHeightStyle.Trim.None
                            )
                        })
                }
            }
            TextButton(
                onClick = {},
                enabled = false,
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) {
                Text(stringResource(Res.string.upload_report))
            }
            Text(
                text = reportUploadAvailabilityText(uploadAvailability),
                style = MaterialTheme.typography.bodyMedium,
                textAlign = TextAlign.Center,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
            )
        })
}
