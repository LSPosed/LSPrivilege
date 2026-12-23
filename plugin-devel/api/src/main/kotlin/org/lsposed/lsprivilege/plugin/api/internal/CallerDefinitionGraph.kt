package org.lsposed.lsprivilege.plugin.api.internal

import org.koin.core.qualifier.StringQualifier
import org.koin.dsl.koinApplication
import org.koin.dsl.module

/** Caller-owned definition container, with no business-instance cache or global registration. */
class CallerDefinitionGraph(definitions: List<CallerDefinition>) {
    init {
        require(definitions.all { it.exactKey.isNotBlank() }) { "Definition keys must not be blank" }
        require(definitions.map { it.exactKey }.distinct().size == definitions.size) { "Duplicate exact definition key" }
    }
    private val keys = definitions.map { it.exactKey }.toSet()
    private val application = koinApplication {
        allowOverride(false)
        modules(module {
            definitions.forEach { definition ->
                factory<Any>(StringQualifier(definition.exactKey)) { definition.create(this) }
            }
        })
    }

    fun get(exactKey: String): Any {
        check(exactKey in keys) { "No frozen definition for $exactKey" }
        return application.koin.get<Any>(StringQualifier(exactKey))
    }
}
