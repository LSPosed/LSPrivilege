package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExtensionArea
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName
import org.lsposed.lsprivilege.plugin.api.ResourceCodec
import org.lsposed.lsprivilege.plugin.api.ResourceContractConverter
import org.lsposed.lsprivilege.plugin.api.ResourceContractId
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

internal interface ContractAwareExtensionArea : ExtensionArea {
    fun <T : Any> resourceCodecs(
        point: ExtensionPointName<ResourceCodec<T>>,
        contract: ResourceContractId,
    ): List<ResourceCodec<T>>
}

internal sealed interface AdmittedResourceContractFacts {
    data class Codec(val supportedContracts: Set<ResourceContractId>) : AdmittedResourceContractFacts
    data class Converter(
        val sourceContract: ResourceContractId,
        val targetContract: ResourceContractId,
    ) : AdmittedResourceContractFacts
}

internal fun admittedResourceContractFacts(
    pointType: Class<*>,
    properties: kotlinx.serialization.json.JsonObject,
): AdmittedResourceContractFacts? = when {
    ResourceCodec::class.java.isAssignableFrom(pointType) -> {
        val values = properties["supportedContracts"] as? JsonArray
            ?: error("ResourceCodec contribution must declare supportedContracts as an array")
        val contracts = values.map { value ->
            val primitive = value as? JsonPrimitive
                ?: error("ResourceCodec supportedContracts entries must be strings")
            require(primitive.isString) { "ResourceCodec supportedContracts entries must be strings" }
            ResourceContractId(primitive.content)
        }.toSet()
        require(contracts.isNotEmpty() && contracts.size == values.size) {
            "ResourceCodec supportedContracts must be non-empty and unique"
        }
        AdmittedResourceContractFacts.Codec(contracts)
    }
    ResourceContractConverter::class.java.isAssignableFrom(pointType) -> {
        fun contract(name: String): ResourceContractId {
            val primitive = properties[name] as? JsonPrimitive
                ?: error("ResourceContractConverter contribution must declare $name")
            require(primitive.isString) { "ResourceContractConverter $name must be a string" }
            return ResourceContractId(primitive.content)
        }
        AdmittedResourceContractFacts.Converter(contract("sourceContract"), contract("targetContract"))
    }
    else -> null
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
