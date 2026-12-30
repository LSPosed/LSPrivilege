package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode

/** Product information written into the one generated plugin.conf. */
class PluginPresentationDeclaration {
    var displayName: String? = null
    var description: String? = null
    var versionName: String? = null
    var versionCode: Long? = null
    var author: String? = null
    var updateUrl: String? = null
    var icon: String? = null

    fun json(): String {
        val values = linkedMapOf<String, Any>()
        listOf(
            "displayName" to displayName,
            "description" to description,
            "versionName" to versionName,
            "author" to author,
            "updateUrl" to updateUrl,
            "icon" to icon,
        ).forEach { (name, value) ->
            value?.let { values[name] = it }
        }
        versionCode?.let { values["versionCode"] = it }
        return validateInput(ObjectMapper().valueToTree<ObjectNode>(values)).toString()
    }

    companion object {
        /** Shared static-field validation for package generation and catalog projection. */
        fun validateProductInformation(input: JsonNode?): ObjectNode {
            require(input != null && input.isObject) { "Plugin presentation must be an object" }
            require(input.path("versionCode").let { it.isIntegralNumber && it.canConvertToLong() }) {
                "Plugin presentation versionCode must be a signed 64-bit integer"
            }
            listOf("author", "description").forEach { name ->
                require(input.path(name).let { it.isTextual && it.asText().isNotBlank() }) {
                    "Plugin presentation $name must be nonblank text"
                }
            }
            listOf("displayName", "versionName", "updateUrl").forEach { name ->
                input.get(name)?.let { value ->
                    require(value.isTextual && value.asText().isNotBlank()) {
                        "Invalid plugin presentation field: $name"
                    }
                }
            }
            return input as ObjectNode
        }

        internal fun validateInput(input: JsonNode?): ObjectNode {
            val value = validateProductInformation(input)
            val allowedFields = setOf("displayName", "description", "versionName", "versionCode", "author", "updateUrl", "icon")
            require(value.fieldNames().asSequence().all { it in allowedFields }) {
                "Plugin presentation input has unsupported fields"
            }
            value.get("icon")?.let {
                require(it.isTextual && it.asText().isNotBlank()) { "Invalid plugin presentation field: icon" }
            }
            return value
        }
    }
}
