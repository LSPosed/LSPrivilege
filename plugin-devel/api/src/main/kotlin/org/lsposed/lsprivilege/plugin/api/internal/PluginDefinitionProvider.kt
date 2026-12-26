package org.lsposed.lsprivilege.plugin.api.internal

import org.lsposed.lsprivilege.plugin.api.PluginContext

/** Construction facts only. Selection and exact dependency keys belong to the Host. */
data class ConstructorDependency(val parameter: String, val contract: Class<*>, val point: String? = null)

class DefinitionInput(
    val exactKey: String,
    private val context: () -> PluginContext,
    dependencyKeys: Map<String, String> = emptyMap(),
    collectionKeys: Map<String, List<String>> = emptyMap(),
) {
    constructor(
        exactKey: String,
        pluginContext: PluginContext,
        dependencyKeys: Map<String, String> = emptyMap(),
        collectionKeys: Map<String, List<String>> = emptyMap(),
    ) : this(exactKey, { pluginContext }, dependencyKeys, collectionKeys)

    val pluginContext: PluginContext get() = context()
    private val dependencies = dependencyKeys.toMap()
    private val collections = collectionKeys.mapValues { it.value.toList() }
    fun dependency(parameter: String): String = checkNotNull(dependencies[parameter]) { "Missing frozen dependency $exactKey/$parameter" }
    fun collection(parameter: String): List<String> = checkNotNull(collections[parameter]) { "Missing frozen collection $exactKey/$parameter" }
}

fun interface DefinitionLookup {
    fun get(exactKey: String): Any
}

class CallerDefinition(val exactKey: String, val create: (DefinitionLookup) -> Any)

/** Stateless construction entry; it must not retain caller inputs or created business objects. */
interface PluginDefinitionProvider {
    /** Exact stable publication id projected into the bundle declaration catalog. */
    val publicationId: String
    /** Static class/object type or factory return type; never an eagerly discovered runtime class. */
    val declaredProductType: Class<*>
    val serviceType: Class<*>
    val dependencies: List<ConstructorDependency>
    fun resourceReaderTypes(): ResourceReaderTypes? = null
    fun resourceCodecType(): kotlin.reflect.KType? = null
    fun definition(input: DefinitionInput): CallerDefinition
}
