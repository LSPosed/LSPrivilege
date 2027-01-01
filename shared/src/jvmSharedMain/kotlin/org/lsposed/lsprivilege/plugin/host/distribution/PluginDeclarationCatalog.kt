package org.lsposed.lsprivilege.plugin.host.distribution

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.*
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity
import org.lsposed.lsprivilege.plugin.api.internal.ResourceDataSchema

@Serializable internal data class DeclarationContract(val kind: String, val id: String, val type: String)
@Serializable internal data class DeclarationShape(val format: String, val status: String, val value: String?, val gaps: List<String>,
    val defaultArguments: List<String> = emptyList())
@Serializable internal data class DeclarationPublication(val sourceKind: String, val source: String, val declaredProductType: String,
    val definitionProvider: String, val publicationId: String)
@Serializable internal data class DeclarationCallable(val name: String, val signature: String, val displayNameKey: String, val domains: List<String>)
@Serializable internal data class DeclarationResourceReader(val key: ResourceDataSchema, val value: ResourceDataSchema)
@Serializable internal data class OperationBindingReference(val type: String, val optional: Boolean,
    val method: String? = null, val descriptor: String? = null, val origin: JsonObject? = null, val dependency: Boolean = false, val conditional: Boolean = false)
@Serializable internal data class OperationEntryReferences(val name: String, val descriptor: String,
    val requests: List<OperationBindingReference>, val unknown: List<String>)
@Serializable internal data class StaticPluginDeclaration(val kind: String, val id: String, val type: String,
    val displayNameKey: String?, val domains: List<String>, val cardinality: String?, val contract: DeclarationContract?,
    val shape: DeclarationShape, val publication: DeclarationPublication?, val callables: List<DeclarationCallable>,
    val resourceReader: DeclarationResourceReader? = null,
    val moduleId: String = "main",
    val operationEntries: List<OperationEntryReferences> = emptyList(),
    val name: String = "", val description: String = "")
@Serializable internal data class PackagedResourceDeclaration(val id: String, val resource: String, val contract: String,
    val displayName: String, val mediaType: String, val moduleId: String = "main")
@Serializable internal data class PackagedArtifactDeclaration(val id: String, val resource: String, val kind: String,
    val displayName: String, val mediaType: String, val moduleId: String = "main")
@Serializable internal data class PackageDataDeclarations(val schemaVersion: Long = 1,
    val artifacts: List<PackagedArtifactDeclaration> = emptyList(),
    val resources: List<PackagedResourceDeclaration> = emptyList())
@Serializable private data class BundleDeclarationProjection(val schemaVersion: Long, val declarations: List<StaticPluginDeclaration>,
    val data: PackageDataDeclarations = PackageDataDeclarations())

@Serializable internal sealed interface DeclarationCatalogState {
    /** Schema-readable facts, not a Ready instance or an assurance of complete ABI shape. */
    @Serializable data class Available(val declarations: List<StaticPluginDeclaration>, val data: PackageDataDeclarations = PackageDataDeclarations()) : DeclarationCatalogState
    @Serializable data class MissingProjection(val reason: String, val actual: JsonElement? = null) : DeclarationCatalogState
    @Serializable data class UnsupportedVersion(val version: Long, val raw: JsonElement) : DeclarationCatalogState
    @Serializable data class MalformedProjection(val reason: String, val reported: JsonElement? = null, val actual: JsonElement? = null) : DeclarationCatalogState
}

internal data class BundleDeclarationCatalog(val moduleId: String, val bundle: DistributionBundle, val state: DeclarationCatalogState)
internal data class PluginReleaseDeclarationCatalog(val release: PluginReleaseIdentity, val modules: List<BundleDeclarationCatalog>)

/** The only business schema decoder. Standard installation validity and business selection are separate. */
internal object PluginDeclarationCatalog {
    private val json = Json { ignoreUnknownKeys = false }
    private val domains = ExecutionDomain.entries.map { it.name }.toSet()

    fun read(distribution: InstalledPluginDistribution): List<PluginReleaseDeclarationCatalog> = distribution.releases.map { release ->
        PluginReleaseDeclarationCatalog(release.identity, release.moduleIds.map { moduleId ->
            val bundle = distribution.bundleFor(release.identity, moduleId)
            BundleDeclarationCatalog(moduleId, bundle,
                decode(bundle.description.declarations, bundle.description.data, bundle.module.id))
        })
    }

    private fun decode(declarations: JsonElement?, data: JsonElement?, moduleId: String): DeclarationCatalogState {
        var actual: JsonElement? = declarations
        return try {
            if (declarations == null || declarations == JsonNull) {
                DeclarationCatalogState.MissingProjection("plugin.conf has no declarations projection")
            } else {
                val elements = declarations as? JsonArray ?: error("plugin.conf declarations must be an array")
                val all = json.decodeFromJsonElement(ListSerializer(StaticPluginDeclaration.serializer()), elements)
                require(all.map { listOf(it.moduleId, it.kind, it.id, it.type,
                    if (it.kind == "contribution") it.publication?.publicationId.orEmpty() else "") }.distinct().size == all.size) {
                    "Repeated business declaration identity"
                }
                val selected = all.filter { it.moduleId == moduleId }
                selected.forEach(::validate)
                val packageData = if (data == null || data == JsonNull) PackageDataDeclarations()
                    else json.decodeFromJsonElement(PackageDataDeclarations.serializer(), data)
                val scopedData = packageData.copy(
                    artifacts = packageData.artifacts.filter { it.moduleId == moduleId },
                    resources = packageData.resources.filter { it.moduleId == moduleId },
                )
                validateData(scopedData, moduleId)
                DeclarationCatalogState.Available(selected, scopedData)
            }
        } catch (error: Exception) {
            val unsupported = runCatching { version(requireNotNull(data)) }.getOrNull()
            if (unsupported != null && unsupported != 1L) DeclarationCatalogState.UnsupportedVersion(unsupported, requireNotNull(data))
            else DeclarationCatalogState.MalformedProjection(error.message.orEmpty(), actual, actual)
        }
    }

    private fun validateData(data: PackageDataDeclarations, moduleId: String) {
        require(data.schemaVersion == 1L) { "Unsupported package data schema: ${data.schemaVersion}" }
        require(data.artifacts.map { it.id }.distinct().size == data.artifacts.size) { "Duplicate packaged Artifact id" }
        data.artifacts.forEach {
            require(listOf(it.id, it.resource, it.kind, it.displayName, it.mediaType).all(String::isNotBlank) && it.moduleId == moduleId) {
                "Invalid packaged Artifact: ${it.id}"
            }
        }
        require(data.resources.map { it.id }.distinct().size == data.resources.size) { "Duplicate packaged Resource id" }
        data.resources.forEach {
            require(listOf(it.id, it.resource, it.contract, it.displayName, it.mediaType).all(String::isNotBlank) && it.moduleId == moduleId) {
                "Invalid packaged Resource: ${it.id}"
            }
        }
    }

    private fun version(value: JsonElement): Long {
        val primitive = value.jsonObject.getValue("schemaVersion").jsonPrimitive
        require(!primitive.isString) { "schemaVersion must be an integer" }
        return requireNotNull(primitive.longOrNull) { "schemaVersion must be an integer" }
    }

    private fun validate(declaration: StaticPluginDeclaration) {
        require(declaration.kind in setOf("operation", "extension-point", "contribution") && declaration.id.isNotBlank() && declaration.type.isNotBlank()) { "Invalid business declaration" }
        require(declaration.moduleId.isNotBlank()) { "Invalid declaration module identity" }
        require(declaration.domains.distinct().size == declaration.domains.size && declaration.domains.all { it in domains }) { "Invalid declaration domains" }
        require(declaration.shape.format == "canonical-callable-v1" && declaration.shape.status in setOf("AVAILABLE", "UNAVAILABLE")) { "Unknown shape projection" }
        require(if (declaration.shape.status == "AVAILABLE") declaration.shape.value != null && declaration.shape.gaps.isEmpty()
            else declaration.shape.value == null && declaration.shape.gaps.isNotEmpty()) { "Inconsistent shape status" }
        if (declaration.kind == "extension-point") require(declaration.cardinality in setOf("SINGLE", "MULTIPLE") && declaration.publication == null && declaration.contract == null) { "Invalid extension-point declaration" }
        if (declaration.kind == "contribution") {
            val contract = declaration.contract
            require(declaration.publication != null && contract != null && contract.kind in setOf("operation", "extension-point") && contract.id.isNotBlank() && contract.type.isNotBlank()) { "Invalid contribution contract reference" }
        }
        declaration.publication?.let {
            require(it.sourceKind in setOf("class", "object", "factory", "function") &&
                listOf(it.source, it.declaredProductType, it.definitionProvider, it.publicationId).all(String::isNotBlank)) { "Invalid publication location" }
        }
        if (declaration.kind == "contribution" && declaration.contract?.id == "lsprivilege.resource-reader" &&
            declaration.contract.type == "org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader.ResourceReader") {
            require(declaration.resourceReader != null) { "Resource reader publication has no concrete key/value schema facts" }
        }
        declaration.resourceReader?.let {
            val contract = declaration.contract
            require(declaration.kind == "contribution" && contract != null && contract.id == "lsprivilege.resource-reader" &&
                contract.type == "org.lsposed.lsprivilege.plugin.api.host.extensionpoint.resourcereader.ResourceReader") {
                "Resource reader schema is not associated with its service publication"
            }
            require(it.key.root.classifier.isNotBlank() && it.value.root.classifier.isNotBlank() && !it.value.root.nullable) {
                "Resource reader key/value type facts are invalid"
            }
        }
        require(declaration.operationEntries.map { it.name to it.descriptor }.distinct().size == declaration.operationEntries.size) {
            "Duplicate Operation entry facts"
        }
        declaration.operationEntries.forEach { entry ->
            require(declaration.publication != null && entry.name.isNotBlank() &&
                (entry.name == "<construction>" && entry.descriptor.isEmpty() || entry.descriptor.startsWith("("))) {
                "Invalid Operation entry identity"
            }
            entry.requests.forEach { request ->
                require(request.type.isNotBlank() && (request.method == null) == (request.descriptor == null) &&
                    (request.method == null || request.method.isNotBlank() && request.descriptor!!.startsWith("("))) {
                    "Invalid Operation entry reference"
                }
            }
        }
        declaration.callables.forEach {
            require(it.name.isNotBlank() && it.signature.isNotBlank() && it.displayNameKey.isNotBlank() &&
                it.domains.all { domain -> domain in domains }) { "Invalid callable intent" }
        }
    }
}
