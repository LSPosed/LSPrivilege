package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode

internal object PluginInfoProjection {
    const val DECLARATIONS_PATH = "META-INF/lsprivilege/declarations.json"

    fun collect(entries: Map<String, ByteArray>, roots: List<SelectedAndroidCodeRoot>,
        classModuleOwners: Map<String, String>): ObjectNode? {
        val mapper = ObjectMapper()
        val sources = linkedMapOf<String, JsonNode>()
        entries[DECLARATIONS_PATH]?.let { sources[DECLARATIONS_PATH] = mapper.readTree(it) }
        roots.forEach { selected ->
            selected.root.entries[DECLARATIONS_PATH]?.let { bytes ->
                val path = selected.root.prefix?.let { it + DECLARATIONS_PATH }
                    ?: "${selected.root.path}!/$DECLARATIONS_PATH"
                sources.putIfAbsent(path, mapper.readTree(bytes))
            }
        }
        val infos = sources.mapNotNull { (source, declarations) ->
            declarations.get("info")?.let { source to it }
        }
        require(infos.size <= 1) {
            "Plugin can declare at most one PluginInfo implementation across all modules: ${infos.map { it.first }}"
        }
        val (source, info) = infos.singleOrNull() ?: return null
        val fields = setOf("implementation", "definitionProvider", "declaredProductType")
        require(info.isObject && info.fieldNames().asSequence().toSet() == fields &&
            fields.all { info.path(it).isTextual && info.path(it).asText().isNotBlank() }) {
            "PluginInfo is missing exact generated factory facts: $source"
        }
        val owners = fields.associateWith { field ->
            val name = info.path(field).asText()
            requireNotNull(classModuleOwners[name.replace('.', '/')]) {
                "PluginInfo $field has no exact code-root owner: $name ($source)"
            }
        }
        require(owners.values.distinct().size == 1) {
            "PluginInfo implementation, generated factory and product must belong to the same module: $owners"
        }
        return mapper.createObjectNode().put("moduleId", owners.getValue("implementation")).also { output ->
            fields.forEach { output.put(it, info.path(it).asText()) }
        }
    }
}
