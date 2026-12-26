package org.lsposed.lsprivilege.plugin.api.internal

class ConstructionCycle(val publicationPath: List<String>) :
    IllegalStateException("Synchronous construction cycle: ${publicationPath.joinToString(" -> ")}")

/** Executes exact selected definitions without caching their business products. */
class CallerDefinitionGraph(definitions: List<CallerDefinition>) {
    private val definitionsByKey: Map<String, CallerDefinition>
    private val activePath = ThreadLocal.withInitial { ArrayDeque<String>() }

    init {
        require(definitions.all { it.exactKey.isNotBlank() }) { "Definition keys must not be blank" }
        require(definitions.map { it.exactKey }.distinct().size == definitions.size) { "Duplicate exact definition key" }
        definitionsByKey = definitions.associateBy(CallerDefinition::exactKey)
    }

    fun get(exactKey: String): Any {
        val definition = checkNotNull(definitionsByKey[exactKey]) { "No frozen definition for $exactKey" }
        val path = activePath.get()
        if (exactKey in path) throw ConstructionCycle(path.toList() + exactKey)

        path.addLast(exactKey)
        try {
            return definition.create(DefinitionLookup(::get))
        } finally {
            check(path.removeLast() == exactKey) { "Construction path was changed outside the active factory" }
            if (path.isEmpty()) activePath.remove()
        }
    }
}
