package org.lsposed.lsprivilege.data.diagnostics

import org.lsposed.lsprivilege.domain.diagnostics.DiagnosticReportUploadPort
import org.lsposed.lsprivilege.domain.diagnostics.ReportUploadProgress
import org.lsposed.lsprivilege.domain.diagnostics.ReportUploadResult
import org.lsposed.lsprivilege.domain.diagnostics.ReportUploadTarget
import java.io.File

/** Exposes the pending upload integration without opening the report or contacting a server. */
class DeferredDiagnosticReportUploadAdapter : DiagnosticReportUploadPort {
    override suspend fun upload(
        report: File,
        target: ReportUploadTarget?,
        onProgress: (ReportUploadProgress) -> Unit,
    ): ReportUploadResult = if (target == null || target.endpointUrl.isBlank()) {
        ReportUploadResult.NotConfigured
    } else {
        // TODO: When networking resumes, implement one-shot streaming, progress/cancellation and receipts;
        // leave uncertain submissions unconfirmed and prevent transparent auth/redirect replay.
        ReportUploadResult.NotImplemented
    }
}
