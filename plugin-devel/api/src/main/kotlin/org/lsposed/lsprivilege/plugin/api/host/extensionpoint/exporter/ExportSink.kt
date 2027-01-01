package org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter

import org.lsposed.lsprivilege.plugin.api.ArtifactWriter

interface ExportSink : AutoCloseable {
    val destinationFact: String
    fun writer(): ArtifactWriter
}
