package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode

/** Package facts name existing publications; they do not register additional instances. */
class AndroidDataDeclaration {
    private val codecs = linkedMapOf<String, String>()
    private val migrations = linkedMapOf<String, Map<String, Any>>()

    fun canonicalCodec(contract: String, contribution: String) {
        require(contract.isNotBlank() && contribution.isNotBlank()) { "Canonical codec needs a contract and contribution" }
        require(codecs.putIfAbsent(contract, contribution) == null) { "Repeated canonical contract: $contract" }
    }

    fun resourceMigration(id: String, scope: String, from: Long, to: Long,
        implementation: String, sourceContract: String, targetContract: String) {
        require(listOf(id, scope, implementation, sourceContract, targetContract).all(String::isNotBlank)) {
            "Resource migration fields must not be blank"
        }
        require(from >= 0 && to > from) { "Resource migration versions must increase: $id" }
        require(migrations.putIfAbsent(id, mapOf("id" to id, "scope" to scope, "from" to from, "to" to to,
            "implementation" to implementation, "sourceContract" to sourceContract, "targetContract" to targetContract)) == null) {
            "Repeated migration id: $id"
        }
    }

    internal fun json(): String = ObjectMapper().writeValueAsString(mapOf(
        "schemaVersion" to 1,
        "canonicalCodecs" to codecs.map { (contract, contribution) -> mapOf("contract" to contract, "contribution" to contribution) },
        "resourceMigrations" to migrations.values.toList(),
    ))

    internal companion object {
        fun merge(declarations: ObjectNode, data: JsonNode) {
            val publications = declarations.path("declarations").filter { it.path("publication").isObject }
            fun resolve(id: String): JsonNode = publications.filter { it.path("id").asText() == id }.singleOrNull()
                ?: error("Data declaration must name one publication in this bundle: $id")
            data.path("canonicalCodecs").forEach { codec ->
                val publication = resolve(codec.path("contribution").asText())
                require(publication.path("kind").asText() == "contribution" && publication.path("resourceCodec").isObject) {
                    "Canonical codec must name a typed ResourceCodec contribution: $codec"
                }
            }
            data.path("resourceMigrations").forEach { migration ->
                require(resolve(migration.path("implementation").asText()).path("dataMigration").asBoolean()) {
                    "Migration must name a PluginDataMigration publication: $migration"
                }
            }
            declarations.set<JsonNode>("data", data)
        }
    }
}
