package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode

internal object PluginManifestProjection {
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
        val manifests = sources.mapNotNull { (source, declarations) ->
            declarations.get("manifest")?.let { source to it }
        }
        require(manifests.size <= 1) {
            "Plugin can declare at most one PluginManifest implementation across all modules: ${manifests.map { it.first }}"
        }
        val (source, manifest) = manifests.singleOrNull() ?: return null
        val fields = setOf("implementation", "definitionProvider", "declaredProductType")
        require(manifest.isObject && manifest.fieldNames().asSequence().toSet() == fields &&
            fields.all { manifest.path(it).isTextual && manifest.path(it).asText().isNotBlank() }) {
            "PluginManifest is missing exact generated factory facts: $source"
        }
        val owners = fields.associateWith { field ->
            val name = manifest.path(field).asText()
            requireNotNull(classModuleOwners[name.replace('.', '/')]) {
                "PluginManifest $field has no exact code-root owner: $name ($source)"
            }
        }
        require(owners.values.distinct().size == 1) {
            "PluginManifest implementation, generated factory and product must belong to the same module: $owners"
        }
        return mapper.createObjectNode().put("moduleId", owners.getValue("implementation")).also { output ->
            fields.forEach { output.put(it, manifest.path(it).asText()) }
        }
    }
}
