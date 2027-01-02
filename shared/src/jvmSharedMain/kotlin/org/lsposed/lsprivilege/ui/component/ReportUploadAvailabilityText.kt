package org.lsposed.lsprivilege.ui.component

import org.lsposed.lsprivilege.plugin.ui.component.*

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.domain.diagnostics.ReportUploadAvailability
import org.lsposed.lsprivilege.shared.generated.resources.Res
import org.lsposed.lsprivilege.shared.generated.resources.report_upload_not_configured
import org.lsposed.lsprivilege.shared.generated.resources.report_upload_not_implemented

@Composable
internal fun reportUploadAvailabilityText(availability: ReportUploadAvailability): String =
    stringResource(
        when (availability) {
            ReportUploadAvailability.NOT_CONFIGURED -> Res.string.report_upload_not_configured
            ReportUploadAvailability.NOT_IMPLEMENTED -> Res.string.report_upload_not_implemented
        },
    )
