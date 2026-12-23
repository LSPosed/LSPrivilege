package org.lsposed.lsprivilege.plugin.host.distribution

import java.net.URI
import java.util.ServiceLoader
import org.osgi.framework.FrameworkUtil
import org.osgi.framework.Version
import org.osgi.resource.Resource
import org.osgi.service.feature.FeatureService

internal fun repositoryFeatureEntries(resources: List<Resource>, index: URI): List<PluginRepositoryCatalogEntry> {
    data class Content(val sha: String, val size: Long, val mime: String, val locations: Set<String>)
    fun content(resource: Resource): Content {
        val capabilities = resource.getCapabilities("osgi.content")
        require(capabilities.isNotEmpty()) { "Repository Resource has no content" }
        val facts = capabilities.map { capability ->
            val a = capability.attributes
            val sha = (a["osgi.content"] as String).lowercase()
            val size = (a["size"] as Number).toLong()
            require(sha.matches(Regex("[0-9a-f]{64}")) && size >= 0) { "Invalid Repository content identity" }
            Triple(sha, size, a["mime"] as String)
        }.distinct()
        require(facts.size == 1) { "Multiple content formats on one Resource are not a unique download candidate" }
        val (sha, size, mime) = facts.single()
        return Content(sha, size, mime, capabilities.mapTo(linkedSetOf()) { index.resolve(it.attributes["url"] as String).toString() })
    }
    val service = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader).single()
    val features = resources.mapNotNull { resource ->
        val identity = resource.getCapabilities("osgi.identity").single().attributes
        val id = identity["lsprivilege.feature.id"] as? String ?: return@mapNotNull null
        val c = content(resource)
        require(identity["osgi.identity"] == "lsprivilege.content.${c.sha}" && identity["type"] == "unknown" &&
            (identity["version"] ?: Version.emptyVersion) == Version.emptyVersion && c.mime == "application/json") { "Invalid Feature Resource identity" }
        Triple(resource, service.getIDfromMavenCoordinates(id), c)
    }
    val entries = mutableListOf<PluginRepositoryCatalogEntry>()
    resources.forEach { resource ->
        val links = resource.getRequirements("osgi.content").filter { it.directives["classifier"] == "feature" }
        if (links.isEmpty()) return@forEach
        val c = content(resource)
        val identity = resource.getCapabilities("osgi.identity").single().attributes
        require(c.mime == "application/zip" && identity["type"] == "unknown" &&
            identity["osgi.identity"] == "lsprivilege.content.${c.sha}" &&
            (identity["version"] ?: Version.emptyVersion) == Version.emptyVersion) { "Invalid distribution Resource identity" }
        links.forEach { link ->
            require(link.directives["effective"] == "meta" && link.directives["resolution"] == "optional") { "Feature relation must be informational" }
            val filter = FrameworkUtil.createFilter(requireNotNull(link.directives["filter"]))
            val matches = features.filter { (feature, _, _) -> feature.getCapabilities("osgi.content").any { filter.matches(it.attributes) } }
            require(matches.isNotEmpty()) { "Distribution links a missing Feature Resource" }
            matches.forEach { (_, id, featureContent) ->
                entries += PluginRepositoryCatalogEntry(RepositoryFeatureIdentity(id, featureContent.sha, c.sha), c.locations, c.size)
            }
        }
    }
    return entries.groupBy { it.identity }.map { (_, copies) ->
        require(copies.map { it.archiveLength }.distinct().size == 1) { "Conflicting distribution content sizes" }
        copies.first().copy(locations = copies.flatMapTo(linkedSetOf()) { it.locations })
    }
}
