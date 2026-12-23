package org.lsposed.lsprivilege.plugin.host.osgi

import java.net.URL
import java.util.Collections
import java.util.Enumeration

/** Executes resolved class/resource wires; dependency resolution remains a framework responsibility. */
internal class AndroidBundleClassSpace(
    private val graph: AndroidClassSpaceGraph,
    private val nodeId: String,
    private val platform: ClassLoader,
) {
    private val loading = ThreadLocal<MutableSet<String>>()
    private val resourceLoading = ThreadLocal<MutableSet<String>>()

    fun loadClass(name: String, local: (String) -> Class<*>): Class<*> {
        val node = graph.node(nodeId)
        if (name.startsWith("java.")) return platform.loadClass(name)
        val requests = loading.get() ?: HashSet<String>().also(loading::set)
        if (!requests.add(name)) throw ClassNotFoundException("Cyclic bundle lookup: $name")
        try {
            val packageName = name.substringBeforeLast('.', "")
            val imported = node.imports[packageName]
            // Import-Package is atomic: a miss must not fall through to a private duplicate.
            if (imported != null) {
                if (!visible(imported.export, name)) throw ClassNotFoundException(name)
                return imported.provider.loader.loadClass(name)
            }
            for (required in node.required) {
                val provider = required.provider
                if (exports(provider, packageName, name, HashSet())) {
                    try {
                        return provider.loader.loadClass(name)
                    } catch (_: ClassNotFoundException) {
                        // Require-Bundle permits a package split across required bundles and local content.
                    }
                }
            }
            return local(name)
        } finally {
            requests.remove(name)
            if (requests.isEmpty()) loading.remove()
        }
    }

    fun getResource(name: String, local: (String) -> URL?): URL? =
        resources(name, firstOnly = true) { listOfNotNull(local(it)) }.firstOrNull()

    fun getResources(name: String, local: (String) -> Enumeration<URL>): Enumeration<URL> =
        Collections.enumeration(resources(name, firstOnly = false) { local(it).toList() })

    private fun resources(requestedName: String, firstOnly: Boolean, local: (String) -> List<URL>): List<URL> {
        val node = graph.node(nodeId)
        val name = requestedName.removePrefix("/")
        if (name.startsWith("java/")) return if (firstOnly) listOfNotNull(platform.getResource(name)) else platform.getResources(name).toList()
        val requests = resourceLoading.get() ?: HashSet<String>().also(resourceLoading::set)
        if (!requests.add(name)) return emptyList()
        try {
            val packageName = name.substringBeforeLast('/', "").replace('/', '.')
            val imported = node.imports[packageName]
            if (imported != null) return providerResources(imported.provider, name, firstOnly)
            val result = ArrayList<URL>()
            for (required in node.required) {
                val provider = required.provider
                // Export class include/exclude directives do not filter package resources.
                if (exports(provider, packageName, null, HashSet())) {
                    result += providerResources(provider, name, firstOnly)
                    if (firstOnly && result.isNotEmpty()) return result
                }
            }
            result += local(name)
            return result
        } finally {
            requests.remove(name)
            if (requests.isEmpty()) resourceLoading.remove()
        }
    }

    private fun providerResources(provider: AndroidClassSpaceTarget, name: String, firstOnly: Boolean): List<URL> =
        if (firstOnly) listOfNotNull(provider.loader.getResource(name)) else provider.loader.getResources(name).toList()

    /** Export directives match the unqualified binary class name, with '*' as the wildcard. */
    private fun visible(export: AndroidPackageExport, name: String): Boolean {
        val simpleName = name.substringAfterLast('.')
        fun matches(directive: String): Boolean = directive.split(',').any { pattern ->
            val expression = StringBuilder()
            var escaped = false
            for (character in pattern.trim()) {
                when {
                    escaped -> { expression.append(Regex.escape(character.toString())); escaped = false }
                    character == '\\' -> escaped = true
                    character == '*' -> expression.append(".*")
                    else -> expression.append(Regex.escape(character.toString()))
                }
            }
            Regex(expression.toString()).matches(simpleName)
        }
        val include = export.include
        val exclude = export.exclude
        return (include == null || matches(include)) && (exclude == null || !matches(exclude))
    }

    private fun exports(provider: AndroidClassSpaceTarget, packageName: String, name: String?, visited: MutableSet<String>): Boolean {
        if (!visited.add(provider.id)) return false
        val node = graph.node(provider.id)
        node.exports.firstOrNull { it.packageName == packageName }?.let { return name == null || visible(it, name) }
        return node.required.any { it.reexport && exports(it.provider, packageName, name, visited) }
    }
}
