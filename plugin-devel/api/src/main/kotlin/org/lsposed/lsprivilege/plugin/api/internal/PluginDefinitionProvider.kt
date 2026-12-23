package org.lsposed.lsprivilege.plugin.api.internal

import org.koin.core.scope.Scope
import org.lsposed.lsprivilege.plugin.api.PluginContext

/** Construction facts only. Selection belongs to the Host, recursive creation to Koin. */
data class ConstructorDependency(val parameter: String, val contract: Class<*>, val point: String? = null)

class DefinitionInput(
    val exactKey: String,
    val pluginContext: PluginContext,
    dependencyKeys: Map<String, String> = emptyMap(),
    collectionKeys: Map<String, List<String>> = emptyMap(),
) {
    private val dependencies = dependencyKeys.toMap()
    private val collections = collectionKeys.mapValues { it.value.toList() }
    fun dependency(parameter: String): String = checkNotNull(dependencies[parameter]) { "Missing frozen dependency $exactKey/$parameter" }
    fun collection(parameter: String): List<String> = checkNotNull(collections[parameter]) { "Missing frozen collection $exactKey/$parameter" }
}

class CallerDefinition(val exactKey: String, val create: Scope.() -> Any)

/** SCR owns this stateless service; it must not retain inputs, caller containers or created objects. */
interface PluginDefinitionProvider {
    /** Static class/object type or factory return type; never an eagerly discovered runtime class. */
    val declaredProductType: Class<*>
    val serviceType: Class<*>
    val dependencies: List<ConstructorDependency>
    fun definition(input: DefinitionInput): CallerDefinition
}
