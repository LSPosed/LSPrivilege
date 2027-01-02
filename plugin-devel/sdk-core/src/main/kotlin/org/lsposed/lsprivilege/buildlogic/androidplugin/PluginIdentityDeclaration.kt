package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper

/** Four author inputs; the fifth identity field is generated from semantic contracts. */
internal object PluginIdentityDeclaration {
    private val fields = listOf("authorPackage", "groupPackage", "id", "versionCode")

    fun requireInput(input: JsonNode) {
        require(input.isObject && input.properties().map { it.key }.toSet() in setOf(fields.toSet(), (fields + "contractHash").toSet())) {
            "Plugin identity needs independent authorPackage, groupPackage, id and Long versionCode"
        }
        listOf("authorPackage", "groupPackage").forEach { field ->
            require(input.path(field).isTextual && input.path(field).asText().split('.').all {
                it.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))
            }) { "Invalid identity package: $field" }
        }
        require(input.path("id").isTextual && input.path("id").asText().matches(Regex("[A-Za-z][A-Za-z0-9_.-]{0,127}")))
        require(input.path("versionCode").isIntegralNumber && input.path("versionCode").canConvertToLong()) { "versionCode must be a signed Long" }
    }

    fun sameInput(left: JsonNode, right: JsonNode): Boolean = fields.all { left[it] == right[it] }

    fun complete(input: JsonNode, contracts: JsonNode): JsonNode {
        requireInput(input)
        val root = PluginContractProjection.hash(contracts)
        require(!input.has("contractHash") || input.path("contractHash").asText() == root) { "Producer contractHash differs from canonical contracts" }
        return ObjectMapper().createObjectNode().also { result ->
            fields.forEach { result.set<JsonNode>(it, input.get(it)) }
            result.put("contractHash", root)
        }
    }
}
