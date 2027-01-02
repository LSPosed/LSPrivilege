package org.lsposed.lsprivilege.ui.component.miuix

import org.lsposed.lsprivilege.plugin.ui.component.miuix.*

import org.lsposed.lsprivilege.plugin.ui.icon.Icons as ProjectIcons

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.ui.LocalAppBuildInfo
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.plugin.ui.component.dialog.LoadingDialogHandle
import org.lsposed.lsprivilege.ui.component.reportUploadAvailabilityText
import org.lsposed.lsprivilege.domain.diagnostics.ReportUploadAvailability
import java.io.File
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.overlay.OverlayDialog
import top.yukonga.miuix.kmp.preference.ArrowPreference
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import org.lsposed.lsprivilege.ui.platform.rememberPlatformMessage
import org.lsposed.lsprivilege.ui.platform.rememberReportTransferActions
import org.lsposed.lsprivilege.plugin.ui.platform.platformCancelText

@Composable
fun SendLogDialog(
    show: Boolean,
    onDismissRequest: () -> Unit,
    loadingDialog: LoadingDialogHandle,
    createReport: suspend () -> File,
    uploadAvailability: ReportUploadAvailability,
    exportFilePrefix: String = "LSPrivilege_diagnostic",
) {
    val showMessage = rememberPlatformMessage()
    val logSavedText = stringResource(Res.string.log_saved)
    val transferFailedText = stringResource(Res.string.log_transfer_failed)
    val shareLogText = stringResource(Res.string.share_log)
    val fileProviderAuthority = LocalAppBuildInfo.current.fileProviderAuthority
    val reportActions = rememberReportTransferActions(
        createReport = createReport,
        fileProviderAuthority = fileProviderAuthority,
        shareTitle = shareLogText,
        onWorkingChanged = { working ->
            if (working) loadingDialog.show() else loadingDialog.hide()
        },
        onSaveCancelled = {},
        onSaved = { showMessage(logSavedText) },
        onFailure = { showMessage(transferFailedText) },
    )
    OverlayDialog(
        show = show,
        onDismissRequest = onDismissRequest,
        insideMargin = DpSize(0.dp, 0.dp),
        content = {
            Text(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 24.dp, bottom = 12.dp),
                text = stringResource(Res.string.diagnostic_report),
                fontSize = MiuixTheme.textStyles.title4.fontSize,
                fontWeight = FontWeight.Medium,
                textAlign = TextAlign.Center,
                color = colorScheme.onSurface
            )
            ArrowPreference(
                title = stringResource(resource = Res.string.save_log),
                startAction = {
                    Icon(
                        ProjectIcons.Rounded.Save.material,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 16.dp),
                        tint = colorScheme.onSurface
                    )
                },
                onClick = {
                    val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH_mm")
                    val current = LocalDateTime.now().format(formatter)
                    reportActions.save("${exportFilePrefix}_${current}.tar.gz")
                    onDismissRequest()
                },
                insideMargin = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
            )
            ArrowPreference(
                title = shareLogText,
                startAction = {
                    Icon(
                        ProjectIcons.Rounded.Share.material,
                        contentDescription = null,
                        modifier = Modifier.padding(end = 16.dp),
                        tint = colorScheme.onSurface
                    )
                },
                onClick = {
                    onDismissRequest()
                    reportActions.share()
                },
                insideMargin = PaddingValues(horizontal = 24.dp, vertical = 12.dp)
            )
            ArrowPreference(
                title = stringResource(Res.string.upload_report),
                summary = reportUploadAvailabilityText(uploadAvailability),
                enabled = false,
                onClick = {},
                insideMargin = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
            )
            TextButton(
                text = platformCancelText(),
                onClick = {
                    onDismissRequest()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 24.dp)
                    .padding(horizontal = 24.dp)
            )
        }
    )
}
