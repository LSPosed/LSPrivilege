package org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter

import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import org.lsposed.lsprivilege.plugin.api.ResourceContractId
import org.lsposed.lsprivilege.plugin.api.ArtifactRef

sealed interface FrozenExportSource : AutoCloseable {
    val mediaType: String
    val suggestedName: String
    val payload: ReadablePayload

    interface Resource : FrozenExportSource {
        val ref: ResourceRef<*>
        val view: ResourceExportView
        val contract: ResourceContractId
        val digest: String
        val length: Long
    }

    interface Artifact : FrozenExportSource {
        val ref: ArtifactRef
    }

    interface RunResult : FrozenExportSource {
        val runId: String
        val descriptor: String
    }
}
