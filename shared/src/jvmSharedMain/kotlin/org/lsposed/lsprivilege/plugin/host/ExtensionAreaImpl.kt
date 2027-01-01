package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExtensionArea

internal interface ResourceReaderExtensionArea : ExtensionArea {
    fun resourceReaders(): List<ResourceReaderCandidate>
}

internal class ResourceReaderCandidate(
    override val identity: String,
    val types: org.lsposed.lsprivilege.plugin.api.internal.ResourceReaderTypes,
    val facts: org.lsposed.lsprivilege.plugin.host.distribution.DeclarationResourceReader,
    val origin: PluginRuntimeSet? = null,
    val create: () -> org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader.ResourceReader<Any?, Any>,
) : org.lsposed.lsprivilege.plugin.api.ResourceSourceRef
