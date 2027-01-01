package org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter

sealed interface ExportWriteResult {
    data class Completed(val bytesWritten: Long) : ExportWriteResult
    data class Failed(val code: String, val partial: Boolean) : ExportWriteResult
}
