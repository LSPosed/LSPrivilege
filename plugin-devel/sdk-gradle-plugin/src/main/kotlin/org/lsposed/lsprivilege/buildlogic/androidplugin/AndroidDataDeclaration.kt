package org.lsposed.lsprivilege.buildlogic.androidplugin

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.ObjectNode

/** Package facts name existing publications; they do not register additional instances. */
class AndroidDataDeclaration {
    private val resources = linkedMapOf<String, Map<String, String>>()
    private val artifacts = linkedMapOf<String, Map<String, String>>()
    private val codecs = linkedMapOf<String, String>()
    private val supportedCodecs = linkedSetOf<Pair<String, String>>()
    private val migrations = linkedMapOf<String, Map<String, Any>>()
    private val settingsMigrations = linkedMapOf<String, Map<String, Any>>()
    private val storageMigrations = linkedMapOf<String, Map<String, Any>>()

    fun artifact(id: String, resource: String, kind: String, displayName: String, mediaType: String) {
        require(listOf(id, resource, kind, displayName, mediaType).all(String::isNotBlank)) {
            "Packaged Artifact fields must not be blank"
        }
        require(artifacts.putIfAbsent(id, mapOf("id" to id, "resource" to resource, "kind" to kind,
            "displayName" to displayName, "mediaType" to mediaType)) == null) { "Repeated packaged Artifact: $id" }
    }

    fun resource(id: String, resource: String, contract: String, displayName: String = id,
        mediaType: String = "application/octet-stream") {
        require(listOf(id, resource, contract, displayName, mediaType).all(String::isNotBlank)) {
            "Packaged Resource fields must not be blank"
        }
        require(resources.putIfAbsent(id, mapOf("id" to id, "resource" to resource, "contract" to contract,
            "displayName" to displayName, "mediaType" to mediaType)) == null) { "Repeated packaged Resource: $id" }
    }

    fun codec(contract: String, contribution: String) {
        require(contract.isNotBlank() && contribution.isNotBlank()) { "Codec needs a contract and contribution" }
        require(supportedCodecs.add(contract to contribution)) { "Repeated codec support: $contract/$contribution" }
    }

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

    fun settingsMigration(id: String, from: Long, to: Long, implementation: String) {
        addDataMigration(settingsMigrations, id, from, to, implementation, "Settings")
    }

    fun storageMigration(id: String, from: Long, to: Long, implementation: String) {
        addDataMigration(storageMigrations, id, from, to, implementation, "Storage")
    }

    private fun addDataMigration(target: MutableMap<String, Map<String, Any>>, id: String, from: Long, to: Long,
        implementation: String, kind: String) {
        require(id.isNotBlank() && implementation.isNotBlank()) { "$kind migration fields must not be blank" }
        require(from >= 0 && to > from) { "$kind migration versions must increase: $id" }
        require(target.putIfAbsent(id, mapOf("id" to id, "from" to from, "to" to to, "implementation" to implementation)) == null) {
            "Repeated $kind migration id: $id"
        }
    }

    internal fun json(): String = ObjectMapper().writeValueAsString(mapOf(
        "schemaVersion" to 1,
        "artifacts" to artifacts.values.toList(),
        "resources" to resources.values.toList(),
        "codecs" to supportedCodecs.map { (contract, contribution) -> mapOf("contract" to contract, "contribution" to contribution) },
        "canonicalCodecs" to codecs.map { (contract, contribution) -> mapOf("contract" to contract, "contribution" to contribution) },
        "resourceMigrations" to migrations.values.toList(),
        "settingsMigrations" to settingsMigrations.values.toList(),
        "storageMigrations" to storageMigrations.values.toList(),
    ))

    internal companion object {
        fun merge(declarations: ObjectNode, data: JsonNode) {
            val publications = declarations.path("declarations").filter { it.path("publication").isObject }
            fun resolve(id: String): JsonNode = publications.filter { it.path("id").asText() == id }.singleOrNull()
                ?: error("Data declaration must name one publication in this bundle: $id")
            val supports = data.path("canonicalCodecs").toList() + data.path("codecs").toList()
            require(supports.map { it.path("contract").asText() to it.path("contribution").asText() }.distinct().size == supports.size) {
                "Repeated codec support declaration"
            }
            supports.forEach { codec ->
                val publication = resolve(codec.path("contribution").asText())
                require(publication.path("kind").asText() == "contribution" && publication.path("resourceCodec").isObject) {
                    "Codec must name a typed ResourceCodec contribution: $codec"
                }
            }
            data.path("resourceMigrations").forEach { migration ->
                require(resolve(migration.path("implementation").asText()).path("dataMigration").asBoolean()) {
                    "Migration must name a PluginDataMigration publication: $migration"
                }
            }
            data.path("settingsMigrations").forEach { migration ->
                require(resolve(migration.path("implementation").asText()).path("settingsMigration").asBoolean()) {
                    "Settings migration must name a PluginSettingsMigration publication: $migration"
                }
            }
            data.path("storageMigrations").forEach { migration ->
                require(resolve(migration.path("implementation").asText()).path("dataMigration").asBoolean()) {
                    "Storage migration must name a PluginDataMigration publication: $migration"
                }
            }
            declarations.set<JsonNode>("data", data)
        }
    }
}
