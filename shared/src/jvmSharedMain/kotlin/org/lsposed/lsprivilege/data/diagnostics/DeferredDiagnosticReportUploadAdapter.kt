package org.lsposed.lsprivilege.data.diagnostics

import org.lsposed.lsprivilege.domain.diagnostics.DiagnosticReportUploadPort
import org.lsposed.lsprivilege.domain.diagnostics.ReportUploadAvailability
import org.lsposed.lsprivilege.domain.diagnostics.ReportUploadProgress
import org.lsposed.lsprivilege.domain.diagnostics.ReportUploadResult
import org.lsposed.lsprivilege.domain.diagnostics.ReportUploadTarget
import java.io.File

/** Exposes the pending upload integration without opening the report or contacting a server. */
class DeferredDiagnosticReportUploadAdapter : DiagnosticReportUploadPort {
    override fun availability(target: ReportUploadTarget?): ReportUploadAvailability =
        if (target == null || target.endpointUrl.isBlank()) {
            ReportUploadAvailability.NOT_CONFIGURED
        } else {
            ReportUploadAvailability.NOT_IMPLEMENTED
        }

    override suspend fun upload(
        report: File,
        target: ReportUploadTarget?,
        onProgress: (ReportUploadProgress) -> Unit,
    ): ReportUploadResult = when (availability(target)) {
        ReportUploadAvailability.NOT_CONFIGURED -> ReportUploadResult.NotConfigured
        // TODO: When networking resumes, implement one-shot streaming, progress/cancellation and receipts;
        // leave uncertain submissions unconfirmed and prevent transparent auth/redirect replay.
        ReportUploadAvailability.NOT_IMPLEMENTED -> ReportUploadResult.NotImplemented
    }
}
