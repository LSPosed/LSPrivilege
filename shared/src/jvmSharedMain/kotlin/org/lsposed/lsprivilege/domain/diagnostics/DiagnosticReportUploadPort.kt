package org.lsposed.lsprivilege.domain.diagnostics

import java.io.File

interface DiagnosticReportUploadPort {
    /** Reports the pending integration state without reading a report or performing I/O. */
    fun availability(target: ReportUploadTarget?): ReportUploadAvailability

    /**
     * Submits this immutable report once. Progress counts file bytes written, not server acknowledgement.
     * Cancellation stops this request and propagates; it cannot revoke a submission already received.
     * Progress callbacks run on an I/O thread. Retrying an unconfirmed submission may create a duplicate.
     */
    suspend fun upload(
        report: File,
        target: ReportUploadTarget?,
        onProgress: (ReportUploadProgress) -> Unit = {},
    ): ReportUploadResult
}

enum class ReportUploadAvailability {
    NOT_CONFIGURED,
    NOT_IMPLEMENTED,
}

data class ReportUploadTarget(
    val endpointUrl: String,
    val authorization: String? = null,
)

data class ReportUploadProgress(val bytesWritten: Long, val totalBytes: Long)

data class ReportUploadReceipt(
    val statusCode: Int,
    val reportId: String? = null,
    val viewUrl: String? = null,
    val message: String? = null,
)

sealed interface ReportUploadResult {
    data object NotConfigured : ReportUploadResult
    data object NotImplemented : ReportUploadResult
    data class InvalidConfiguration(val detail: String) : ReportUploadResult
    data class LocalFailure(val detail: String) : ReportUploadResult
    data class Submitted(val receipt: ReportUploadReceipt) : ReportUploadResult
    data class Rejected(val statusCode: Int) : ReportUploadResult
    data class NetworkFailure(val detail: String) : ReportUploadResult
    data class SubmissionUnconfirmed(val detail: String) : ReportUploadResult
}
