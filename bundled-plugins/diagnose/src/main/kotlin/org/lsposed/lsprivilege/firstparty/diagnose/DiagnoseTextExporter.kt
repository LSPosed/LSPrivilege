package org.lsposed.lsprivilege.firstparty.diagnose

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.Exporter
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ExportSink
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ExportWriteResult
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource

@Contribution
class DiagnoseTextExporter : Exporter {
    companion object {
        @JvmField var finishSink = true
        @JvmField var reportedLengthAdjustment = 0L
    }

    override suspend fun export(source: FrozenExportSource, sink: ExportSink): ExportWriteResult {
        val context = currentCoroutineContext()
        val writer = sink.writer()
        val heading = "Diagnose report\n".encodeToByteArray()
        context.ensureActive()
        writer.write(heading, 0, heading.size)
        source.payload.open().use { reader ->
            val buffer = ByteArray(8192)
            while (true) {
                context.ensureActive()
                val count = reader.read(buffer, 0, buffer.size)
                if (count < 0) break
                if (count > 0) writer.write(buffer, 0, count)
            }
        }
        if (!finishSink) return ExportWriteResult.Completed(0)
        return ExportWriteResult.Completed(writer.finish() + reportedLengthAdjustment)
    }
}
