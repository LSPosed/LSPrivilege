package org.lsposed.lsprivilege.plugin.host.osgi

import org.lsposed.lsprivilege.plugin.api.ExtensionArea
import org.lsposed.lsprivilege.plugin.api.Operations
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph
import org.lsposed.lsprivilege.plugin.api.internal.CallerDefinition
import org.lsposed.lsprivilege.plugin.api.internal.DefinitionInput
import org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider
import org.osgi.framework.BundleContext
import org.osgi.framework.ServiceReference

/** All keys and edges have already been selected by the Host; this input does not solve a graph. */
internal data class OsgiDefinitionBinding(
    val exactKey: String,
    val provider: ServiceReference<PluginDefinitionProvider>,
    val context: (Operations, ExtensionArea) -> PluginContext,
    val dependencyKeys: Map<String, String> = emptyMap(),
    val collectionKeys: Map<String, List<String>> = emptyMap(),
    val operations: Map<Class<*>, String> = emptyMap(),
    val extensions: Map<String, List<String>> = emptyMap(),
    val operationDiagnostics: Map<String, StandardBindingDiagnostic> = emptyMap(),
    val extensionDiagnostics: Map<String, StandardBindingDiagnostic> = emptyMap(),
    val constructionDiagnostics: List<StandardBindingDiagnostic> = emptyList(),
)

/** No static fields or retained caller graphs. Only stateless provider services are borrowed. */
internal object OsgiCallerDefinitionGraph {
    fun create(registry: BundleContext, bindings: List<OsgiDefinitionBinding>): CallerDefinitionGraph {
        require(bindings.map { it.exactKey }.distinct().size == bindings.size) { "Duplicate exact definition key" }
        val providers = linkedMapOf<String, PluginDefinitionProvider>()
        val borrowed = mutableListOf<ServiceReference<PluginDefinitionProvider>>()
        try {
            bindings.forEach { binding ->
                providers[binding.exactKey] = checkNotNull(registry.getService(binding.provider)) { "Selected definition provider is unavailable: ${binding.exactKey}" }
                borrowed += binding.provider
            }
            bindings.forEach { binding ->
                val provider = providers.getValue(binding.exactKey)
                check(provider.serviceType.isAssignableFrom(provider.declaredProductType)) { "Definition declared product class space mismatch: ${binding.exactKey}" }
                if (binding.constructionDiagnostics.isEmpty()) provider.dependencies.forEach { dependency ->
                    val keys = if (dependency.point == null) listOf(checkNotNull(binding.dependencyKeys[dependency.parameter]) {
                        "Missing frozen dependency ${binding.exactKey}/${dependency.parameter}"
                    }) else checkNotNull(binding.collectionKeys[dependency.parameter]) { "Missing frozen collection ${binding.exactKey}/${dependency.parameter}" }
                    keys.forEach { key ->
                        val target = checkNotNull(providers[key]) { "Missing selected definition $key" }
                        check(dependency.contract.isAssignableFrom(target.serviceType)) { "Dependency class space mismatch: ${binding.exactKey}/${dependency.parameter} -> $key" }
                        if (dependency.point != null) {
                            check(bindings.single { it.exactKey == key }.provider.getProperty("lsprivilege.extension.point") == dependency.point) {
                                "Selected contribution does not belong to ${dependency.point}: $key"
                            }
                        }
                    }
                }
                binding.operations.forEach { (contract, key) ->
                    check(contract.isAssignableFrom(checkNotNull(providers[key]).serviceType)) { "Operation class space mismatch: $key" }
                }
                binding.extensions.forEach { (point, keys) -> keys.forEach { key ->
                    check(key in providers) { "Missing selected contribution $key" }
                    check(bindings.single { it.exactKey == key }.provider.getProperty("lsprivilege.extension.point") == point) {
                        "Selected contribution does not belong to $point: $key"
                    }
                } }
            }
            lateinit var graph: CallerDefinitionGraph
            val definitions = bindings.map { binding ->
                val operations = OsgiOperations({ graph }, binding.operations, binding.operationDiagnostics)
                val extensions = OsgiExtensionArea({ graph }, binding.extensions, binding.extensionDiagnostics)
                val input = DefinitionInput(binding.exactKey, binding.context(operations, extensions), binding.dependencyKeys, binding.collectionKeys)
                val provider = providers.getValue(binding.exactKey)
                val serviceType = provider.serviceType
                val definition = provider.definition(input)
                check(definition.exactKey == binding.exactKey) { "Definition provider changed the selected key" }
                val constructionDiagnostics = binding.constructionDiagnostics.toList()
                CallerDefinition(definition.exactKey) {
                    check(constructionDiagnostics.isEmpty()) { constructionDiagnostics.joinToString("; ") }
                    definition.create(this).also { product ->
                        check(serviceType.isInstance(product)) { "Created product does not implement ${serviceType.name}: ${definition.exactKey}" }
                    }
                }
            }
            graph = CallerDefinitionGraph(definitions)
            return graph
        } finally {
            borrowed.asReversed().forEach { registry.ungetService(it) }
        }
    }
}
