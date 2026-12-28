package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode

/** Package facts name existing publications; they do not register additional instances. */
class AndroidDataDeclaration {
    private val resources = linkedMapOf<String, Map<String, String>>()
    private val artifacts = linkedMapOf<String, Map<String, String>>()
    private val codecs = linkedMapOf<String, String>()
    private val supportedCodecs = linkedSetOf<Pair<String, String>>()

    fun artifact(id: String, resource: String, kind: String, displayName: String, mediaType: String) {
        require(listOf(id, resource, kind, displayName, mediaType).all(String::isNotBlank)) {
            "Packaged Artifact fields must not be blank"
        }
        require(artifacts.putIfAbsent(id, mapOf("id" to id, "resource" to resource, "kind" to kind,
            "displayName" to displayName, "mediaType" to mediaType)) == null) { "Repeated packaged Artifact: $id" }
    }

    fun resource(id: String, resource: String, contract: String, displayName: String = id,
        mediaType: String = "application/octet-stream") {
        require(listOf(id, resource, contract, displayName, mediaType).all(String::isNotBlank)) {
            "Packaged Resource fields must not be blank"
        }
        require(resources.putIfAbsent(id, mapOf("id" to id, "resource" to resource, "contract" to contract,
            "displayName" to displayName, "mediaType" to mediaType)) == null) { "Repeated packaged Resource: $id" }
    }

    fun codec(contract: String, contribution: String) {
        require(contract.isNotBlank() && contribution.isNotBlank()) { "Codec needs a contract and contribution" }
        require(supportedCodecs.add(contract to contribution)) { "Repeated codec support: $contract/$contribution" }
    }

    fun canonicalCodec(contract: String, contribution: String) {
        require(contract.isNotBlank() && contribution.isNotBlank()) { "Canonical codec needs a contract and contribution" }
        require(codecs.putIfAbsent(contract, contribution) == null) { "Repeated canonical contract: $contract" }
    }

    internal fun json(): String = ObjectMapper().writeValueAsString(mapOf(
        "schemaVersion" to 1,
        "artifacts" to artifacts.values.toList(),
        "resources" to resources.values.toList(),
        "codecs" to supportedCodecs.map { (contract, contribution) -> mapOf("contract" to contract, "contribution" to contribution) },
        "canonicalCodecs" to codecs.map { (contract, contribution) -> mapOf("contract" to contract, "contribution" to contribution) },
    ))

    internal companion object {
        fun merge(declarations: ObjectNode, data: JsonNode) {
            val publications = declarations.path("declarations").filter { it.path("publication").isObject }
            fun resolve(id: String): JsonNode = publications.filter { it.path("id").asText() == id }.singleOrNull()
                ?: error("Data declaration must name one publication in this bundle: $id")
            val supports = data.path("canonicalCodecs").toList() + data.path("codecs").toList()
            require(supports.map { it.path("contract").asText() to it.path("contribution").asText() }.distinct().size == supports.size) {
                "Repeated codec support declaration"
            }
            supports.forEach { codec ->
                val publication = resolve(codec.path("contribution").asText())
                require(publication.path("kind").asText() == "contribution" && publication.path("resourceCodec").isObject) {
                    "Codec must name a typed ResourceCodec contribution: $codec"
                }
            }
            declarations.set<JsonNode>("data", data)
        }
    }
}
