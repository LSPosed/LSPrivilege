package org.lsposed.lsprivilege.plugin.host

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Paths-only index for archives bundled by the application build. */
internal object BundledPluginArchiveIndex {
    fun parse(source: String): List<String> {
        val root = Json.parseToJsonElement(source).jsonObject
        require(root.keys == setOf("archives")) { "bundled plugin index must contain only archive paths" }
        val paths = root.getValue("archives").jsonArray.map { it.jsonPrimitive.content }
        val seen = HashSet<String>()
        val duplicates = linkedSetOf<String>()
        paths.forEach { path -> if (!seen.add(path)) duplicates += path }
        require(duplicates.isEmpty()) {
            "bundled plugin index contains duplicate archive paths: ${duplicates.joinToString()}"
        }
        paths.forEach { path ->
            require(path.startsWith("lsprivilege-plugins/archives/")) { "archive path is outside the bundled plugin directory" }
            require(!path.contains('\\') && path.split('/').none { it.isEmpty() || it == "." || it == ".." }) {
                "bundled plugin archive path is not normalized"
            }
            require(path.endsWith(".zip")) { "bundled plugin entry is not a distribution ZIP archive" }
        }
        return paths
    }
}
