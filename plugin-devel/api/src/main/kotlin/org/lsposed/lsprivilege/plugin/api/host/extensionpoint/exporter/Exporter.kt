package org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter

import org.lsposed.lsprivilege.plugin.api.ExtensionCardinality
import org.lsposed.lsprivilege.plugin.api.ExtensionPoint

@ExtensionPoint(id = "lsprivilege.exporter", cardinality = ExtensionCardinality.MULTIPLE)
interface Exporter {
    suspend fun export(source: FrozenExportSource, sink: ExportSink): ExportWriteResult
}
