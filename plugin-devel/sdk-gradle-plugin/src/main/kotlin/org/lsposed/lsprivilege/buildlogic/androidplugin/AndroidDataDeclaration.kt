package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode

/** Package facts name existing publications; they do not register additional instances. */
class AndroidDataDeclaration {
    private val resources = linkedMapOf<String, Map<String, String>>()
    private val artifacts = linkedMapOf<String, Map<String, String>>()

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

    internal fun json(): String = ObjectMapper().writeValueAsString(mapOf(
        "schemaVersion" to 1,
        "artifacts" to artifacts.values.toList(),
        "resources" to resources.values.toList(),
    ))

    internal companion object {
        fun merge(declarations: ObjectNode, data: JsonNode) {
            declarations.set<JsonNode>("data", data)
        }
    }
}
