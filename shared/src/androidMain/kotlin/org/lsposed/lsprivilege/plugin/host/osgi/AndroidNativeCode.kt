package org.lsposed.lsprivilege.plugin.host.osgi

import org.apache.felix.utils.manifest.Parser
import org.apache.felix.utils.resource.SimpleFilter
import org.osgi.framework.BundleException
import org.osgi.framework.FrameworkUtil
import org.osgi.framework.Version
import org.osgi.framework.VersionRange
import org.osgi.framework.namespace.NativeNamespace
import java.io.File
import java.util.Hashtable

/** Captured values only: never retains a framework, property callback or filter AST. */
internal data class AndroidNativeEnvironment(
    val osNames: List<String>,
    val processors: List<String>,
    val osVersion: Version,
    val language: String?,
    val properties: Map<String, String>,
)

internal data class AndroidNativeClause(val paths: List<String>, val attributes: Map<String, List<String>>, val order: Int) {
    val selectionFilters: List<String> get() = attributes["selection-filter"].orEmpty()
}

/** Header syntax is parsed by Felix Utils; expanded paths remain one native clause. */
internal class AndroidNativeCode private constructor(private val clauses: List<AndroidNativeClause>, private val optional: Boolean) {
    val referencedProperties: Set<String> = buildSet {
        fun visit(filter: SimpleFilter) {
            filter.name?.let(::add)
            (filter.value as? Collection<*>)?.filterIsInstance<SimpleFilter>()?.forEach(::visit)
        }
        clauses.flatMap { it.selectionFilters }.forEach { visit(SimpleFilter.parse(it)) }
    }

    fun select(environment: AndroidNativeEnvironment): List<String> {
        data class Match(val clause: AndroidNativeClause, val versionSpecified: Boolean, val floor: Version, val language: Boolean)
        val matches = clauses.mapNotNull { clause ->
            val attributes = clause.attributes
            fun anyAlias(key: String, aliases: List<String>) = attributes[key].isNullOrEmpty() ||
                attributes.getValue(key).any { value -> aliases.any { it.equals(value, ignoreCase = true) } }
            if (!anyAlias("osname", environment.osNames) || !anyAlias("processor", environment.processors)) return@mapNotNull null
            val versions = attributes["osversion"].orEmpty().map(::VersionRange)
            val matchingVersions = versions.filter { it.includes(environment.osVersion) }
            if (versions.isNotEmpty() && matchingVersions.isEmpty()) return@mapNotNull null
            val languages = attributes["language"].orEmpty()
            if (languages.isNotEmpty() && languages.none { it.equals(environment.language, ignoreCase = true) }) return@mapNotNull null
            val filters = clause.selectionFilters
            if (filters.isNotEmpty() && filters.none { FrameworkUtil.createFilter(it).match(Hashtable(environment.properties)) }) return@mapNotNull null
            Match(clause, versions.isNotEmpty(), versions.maxOfOrNull { it.left } ?: Version.emptyVersion, languages.isNotEmpty())
        }
        return matches.sortedWith(compareByDescending<Match> { it.versionSpecified }.thenByDescending { it.floor }.thenByDescending { it.language }.thenBy { it.clause.order })
            .firstOrNull()?.clause?.paths ?: if (optional || clauses.isEmpty()) emptyList() else
            throw BundleException("No Bundle-NativeCode clause matches the current framework environment", BundleException.NATIVECODE_ERROR)
    }

    companion object {
        fun parse(header: String?): AndroidNativeCode {
            if (header.isNullOrBlank()) return AndroidNativeCode(emptyList(), false)
            val groups = Parser.parseDelimitedString(header, ",").map(String::trim)
            val optional = groups.lastOrNull() == "*"
            val clauses = groups.filterIndexed { index, group ->
                require(group != "*" || index == groups.lastIndex) { "Bundle-NativeCode wildcard must be last" }
                group != "*"
            }.mapIndexed { index, group ->
                val expanded = Parser.parseHeader(group)
                require(expanded.isNotEmpty()) { "Empty Bundle-NativeCode clause" }
                val attributes = expanded.first().attributes.groupBy({ it.name.lowercase() }, { it.value })
                AndroidNativeClause(expanded.map { it.name.removePrefix("/") }, attributes, index)
            }
            return AndroidNativeCode(clauses, optional)
        }
    }
}

/** The first declared basename wins, including an absent target. Undeclared names retain platform fallback. */
internal class AndroidNativeSearch(directories: List<File>, targets: Map<String, File>) {
    val directories: List<File> = directories.map { it.canonicalFile }
    private val targets = targets.mapValues { it.value.canonicalFile }.toMap()
    fun declaredPath(mappedName: String): String? = targets[mappedName]?.absolutePath
}

internal fun nativeAliases(attributes: Map<String, Any>, name: String): List<String> = when (val value = attributes[name]) {
    is String -> listOf(value)
    is Collection<*> -> value.filterIsInstance<String>()
    else -> error("Missing framework native aliases: $name")
}
