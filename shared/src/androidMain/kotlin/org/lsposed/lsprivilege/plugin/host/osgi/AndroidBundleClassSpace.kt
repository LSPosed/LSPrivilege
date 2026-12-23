package org.lsposed.lsprivilege.plugin.host.osgi

import org.osgi.framework.Constants
import org.osgi.framework.wiring.BundleCapability
import org.osgi.framework.namespace.BundleNamespace
import org.osgi.framework.namespace.PackageNamespace
import org.osgi.framework.wiring.BundleWiring
import java.net.URL
import java.util.Collections
import java.util.Enumeration

/** Executes resolved class/resource wires; dependency resolution remains a framework responsibility. */
internal class AndroidBundleClassSpace(
    private val wiring: BundleWiring,
    private val platform: ClassLoader,
) {
    private val loading = ThreadLocal<MutableSet<String>>()
    private val resourceLoading = ThreadLocal<MutableSet<String>>()

    fun loadClass(name: String, local: (String) -> Class<*>): Class<*> {
        if (name.startsWith("java.")) return platform.loadClass(name)
        val requests = loading.get() ?: HashSet<String>().also(loading::set)
        if (!requests.add(name)) throw ClassNotFoundException("Cyclic bundle lookup: $name")
        try {
            val packageName = name.substringBeforeLast('.', "")
            val imported = wiring.getRequiredWires(PackageNamespace.PACKAGE_NAMESPACE).firstOrNull {
                it.capability.attributes[PackageNamespace.PACKAGE_NAMESPACE] == packageName
            }
            // Import-Package is atomic: a miss must not fall through to a private duplicate.
            if (imported != null) {
                if (!visible(imported.capability, name)) throw ClassNotFoundException(name)
                return providerClass(imported.providerWiring, name)
            }
            for (required in wiring.getRequiredWires(BundleNamespace.BUNDLE_NAMESPACE)) {
                val provider = required.providerWiring
                if (exports(provider, packageName, name, HashSet())) {
                    try {
                        return providerClass(provider, name)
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
        requireCurrent(wiring)
        val name = requestedName.removePrefix("/")
        if (name.startsWith("java/")) return if (firstOnly) listOfNotNull(platform.getResource(name)) else platform.getResources(name).toList()
        val requests = resourceLoading.get() ?: HashSet<String>().also(resourceLoading::set)
        if (!requests.add(name)) return emptyList()
        try {
            val packageName = name.substringBeforeLast('/', "").replace('/', '.')
            val imported = wiring.getRequiredWires(PackageNamespace.PACKAGE_NAMESPACE).firstOrNull {
                it.capability.attributes[PackageNamespace.PACKAGE_NAMESPACE] == packageName
            }
            if (imported != null) return providerResources(imported.providerWiring, name, firstOnly)
            val result = ArrayList<URL>()
            for (required in wiring.getRequiredWires(BundleNamespace.BUNDLE_NAMESPACE)) {
                val provider = required.providerWiring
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
            requireCurrent(wiring)
        }
    }

    private fun providerResources(provider: BundleWiring, name: String, firstOnly: Boolean): List<URL> {
        requireCurrent(provider)
        val loader = checkNotNull(provider.classLoader) { "Resource provider has no class loader: ${provider.bundle.location}" }
        // Calling Bundle.getResource(s) here would reenter Felix's resource cycle guard from a Connect callback.
        val result = if (firstOnly) listOfNotNull(loader.getResource(name)) else loader.getResources(name).toList()
        requireCurrent(provider)
        return result
    }

    private fun providerClass(provider: BundleWiring, name: String): Class<*> {
        requireCurrent(provider)
        // Visibility is checked at the consuming wire; a provider may load its own filtered classes.
        val result = provider.bundle.loadClass(name)
        requireCurrent(provider)
        return result
    }

    private fun requireCurrent(expected: BundleWiring) {
        check(expected.bundle.adapt(BundleWiring::class.java) === expected) {
            "Bundle revision changed while its Android class space was retained: ${expected.bundle.location}"
        }
    }

    /** Export directives match the unqualified binary class name, with '*' as the wildcard. */
    private fun visible(capability: BundleCapability, name: String): Boolean {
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
        val include = capability.directives[Constants.INCLUDE_DIRECTIVE]
        val exclude = capability.directives[Constants.EXCLUDE_DIRECTIVE]
        return (include == null || matches(include)) && (exclude == null || !matches(exclude))
    }

    private fun exports(provider: BundleWiring, packageName: String, name: String?, visited: MutableSet<BundleWiring>): Boolean {
        if (!visited.add(provider)) return false
        provider.getCapabilities(PackageNamespace.PACKAGE_NAMESPACE).firstOrNull {
            it.attributes[PackageNamespace.PACKAGE_NAMESPACE] == packageName
        }?.let { return name == null || visible(it, name) }
        return provider.getRequiredWires(BundleNamespace.BUNDLE_NAMESPACE).any {
            it.requirement.directives[BundleNamespace.REQUIREMENT_VISIBILITY_DIRECTIVE] ==
                BundleNamespace.VISIBILITY_REEXPORT && exports(it.providerWiring, packageName, name, visited)
        }
    }
}
