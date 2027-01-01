package org.lsposed.lsprivilege.plugin.api.host.extensionpoint

import org.lsposed.lsprivilege.plugin.api.ExtensionCardinality
import org.lsposed.lsprivilege.plugin.api.ExtensionPoint
import org.lsposed.lsprivilege.plugin.api.ExportSink
import org.lsposed.lsprivilege.plugin.api.ExportWriteResult
import org.lsposed.lsprivilege.plugin.api.FrozenExportSource

@ExtensionPoint(id = "lsprivilege.exporter", cardinality = ExtensionCardinality.MULTIPLE)
interface Exporter {
    suspend fun export(source: FrozenExportSource, sink: ExportSink): ExportWriteResult
}
