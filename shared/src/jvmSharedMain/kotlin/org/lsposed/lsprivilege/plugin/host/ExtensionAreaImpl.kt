package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExtensionArea
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName
import org.lsposed.lsprivilege.plugin.api.ResourceCodec
import org.lsposed.lsprivilege.plugin.api.ResourceContractId

internal interface ContractAwareExtensionArea : ExtensionArea {
    fun <T : Any> resourceCodecs(
        point: ExtensionPointName<ResourceCodec<T>>,
        contract: ResourceContractId,
    ): List<ResourceCodec<T>>
}

internal sealed interface AdmittedResourceContractFacts {
    data class Converter(
        val sourceContract: ResourceContractId,
        val targetContract: ResourceContractId,
    ) : AdmittedResourceContractFacts
}

internal interface ResourceReaderExtensionArea : ExtensionArea {
    fun resourceReaders(): List<ResourceReaderCandidate>
}

internal class ResourceReaderCandidate(
    override val identity: String,
    val types: org.lsposed.lsprivilege.plugin.api.internal.ResourceReaderTypes,
    val facts: org.lsposed.lsprivilege.plugin.host.distribution.DeclarationResourceReader,
    val create: () -> org.lsposed.lsprivilege.plugin.api.ResourceReader<Any?, Any>,
) : org.lsposed.lsprivilege.plugin.api.ResourceSourceRef
