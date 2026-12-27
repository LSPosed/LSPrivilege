package org.lsposed.lsprivilege.plugin.host.distribution

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.osgi.service.feature.FeatureExtension
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.internal.ResourceDataSchema

internal const val DECLARATION_RESOURCE = "META-INF/lsprivilege/declarations.json"
internal const val DECLARATION_EXTENSION = "lsprivilege.declarations"

@Serializable internal data class DeclarationContract(val kind: String, val id: String, val type: String)
@Serializable internal data class DeclarationShape(val format: String, val status: String, val value: String?, val gaps: List<String>,
    val defaultArguments: List<String> = emptyList())
@Serializable internal data class DeclarationPublication(val sourceKind: String, val source: String, val declaredProductType: String,
    val definitionProvider: String, val publicationId: String)
@Serializable internal data class DeclarationCallable(val name: String, val signature: String, val displayNameKey: String, val domains: List<String>)
@Serializable internal data class DeclarationResourceReader(val key: ResourceDataSchema, val value: ResourceDataSchema)
@Serializable internal data class StaticPluginDeclaration(val kind: String, val id: String, val type: String,
    val displayNameKey: String?, val domains: List<String>, val cardinality: String?, val contract: DeclarationContract?,
    val shape: DeclarationShape, val publication: DeclarationPublication?, val callables: List<DeclarationCallable>,
    val resourceReader: DeclarationResourceReader? = null,
    val resourceCodec: ResourceDataSchema? = null,
    val dataMigration: Boolean = false,
    val settingsMigration: Boolean = false)
@Serializable internal data class ResourceCodecDeclaration(val contract: String, val contribution: String)
@Serializable internal data class ResourceMigrationDeclaration(val id: String, val scope: String, val from: Long, val to: Long,
    val implementation: String, val sourceContract: String, val targetContract: String)
@Serializable internal data class SettingsMigrationDeclaration(val id: String, val from: Long, val to: Long, val implementation: String)
@Serializable internal data class StorageMigrationDeclaration(val id: String, val from: Long, val to: Long, val implementation: String)
@Serializable internal data class PackagedResourceDeclaration(val id: String, val resource: String, val contract: String,
    val displayName: String, val mediaType: String)
@Serializable internal data class PackagedArtifactDeclaration(val id: String, val resource: String, val kind: String,
    val displayName: String, val mediaType: String)
@Serializable internal data class PackageDataDeclarations(val schemaVersion: Long = 1,
    val canonicalCodecs: List<ResourceCodecDeclaration> = emptyList(),
    val codecs: List<ResourceCodecDeclaration> = emptyList(),
    val resourceMigrations: List<ResourceMigrationDeclaration> = emptyList(),
    val settingsMigrations: List<SettingsMigrationDeclaration> = emptyList(),
    val storageMigrations: List<StorageMigrationDeclaration> = emptyList(),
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

internal data class BundleDeclarationCatalog(val bundleId: String, val bundle: DistributionBundle, val state: DeclarationCatalogState)
internal data class FeatureDeclarationCatalog(val featureId: String, val bundles: List<BundleDeclarationCatalog>)

/** The only business schema decoder. Standard installation validity and business selection are separate. */
internal object PluginDeclarationCatalog {
    private val json = Json { ignoreUnknownKeys = false }
    private val domains = ExecutionDomain.entries.map { it.name }.toSet()

    fun read(distribution: InstalledPluginDistribution): List<FeatureDeclarationCatalog> = distribution.features.map { feature ->
        val extension = feature.extensions[DECLARATION_EXTENSION]
        var envelope: JsonElement? = null
        var failure: DeclarationCatalogState? = null
        var reported = emptyMap<String, JsonElement>()
        if (extension == null) failure = DeclarationCatalogState.MissingProjection("Feature has no declaration extension")
        else try {
            require(extension.type == FeatureExtension.Type.JSON && extension.kind == FeatureExtension.Kind.OPTIONAL) { "Declaration extension must be OPTIONAL JSON" }
            envelope = json.parseToJsonElement(extension.json)
            val version = version(envelope)
            if (version != 1L) failure = DeclarationCatalogState.UnsupportedVersion(version, envelope)
            else {
                val root = envelope.jsonObject
                require(root.keys == setOf("schemaVersion", "bundles")) { "Unknown declaration envelope fields" }
                val entries = root.getValue("bundles").jsonArray.map { element ->
                    val entry = element.jsonObject
                    require(entry.keys == setOf("id", "projection")) { "Unknown bundle projection envelope fields" }
                    entry.getValue("id").jsonPrimitive.content to entry.getValue("projection")
                }
                require(entries.map { it.first }.distinct().size == entries.size) { "Repeated bundle projection ID" }
                require(entries.map { it.first }.toSet() == feature.bundles.map { it.id.toString() }.toSet()) { "Projection bundle membership differs from Feature" }
                reported = entries.toMap()
            }
        } catch (error: Exception) {
            failure = DeclarationCatalogState.MalformedProjection(error.message.orEmpty(), envelope)
        }
        FeatureDeclarationCatalog(feature.id.toString(), feature.bundles.map { member ->
            val bundle = distribution.bundleFor(member.id)
            val state = failure ?: decode(reported.getValue(member.id.toString()), bundle.declarationProjection)
            BundleDeclarationCatalog(member.id.toString(), bundle, state)
        })
    }

    private fun decode(reported: JsonElement, bytes: ByteArray?): DeclarationCatalogState {
        var actual: JsonElement? = null
        return try {
            if (bytes == null) {
                if (reported == JsonNull) DeclarationCatalogState.MissingProjection("Bundle has no KSP declaration projection")
                else DeclarationCatalogState.MalformedProjection("Feature claims a projection absent from its bundle", reported)
            } else {
                actual = json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true))
                val actualVersion = version(actual)
                when {
                    actualVersion != 1L -> DeclarationCatalogState.UnsupportedVersion(actualVersion, actual)
                    reported == JsonNull -> DeclarationCatalogState.MissingProjection("Feature has no copy of the bundle projection", actual)
                    version(reported) != 1L -> DeclarationCatalogState.UnsupportedVersion(version(reported), reported)
                    actual != reported -> DeclarationCatalogState.MalformedProjection("Feature projection differs from the verified bundle projection", reported, actual)
                    else -> {
                        val projection = json.decodeFromJsonElement(BundleDeclarationProjection.serializer(), actual)
                        projection.declarations.forEach(::validate)
                        val keys = projection.declarations.map { listOf(it.kind, it.id, it.type,
                            if (it.kind == "contribution") it.publication?.publicationId.orEmpty() else "") }
                        require(keys.distinct().size == keys.size) { "Repeated business declaration identity" }
                        validateData(projection.data, projection.declarations)
                        DeclarationCatalogState.Available(projection.declarations, projection.data)
                    }
                }
            }
        } catch (error: Exception) {
            DeclarationCatalogState.MalformedProjection(error.message.orEmpty(), reported, actual)
        }
    }

    private fun validateData(data: PackageDataDeclarations, declarations: List<StaticPluginDeclaration>) {
        require(data.schemaVersion == 1L) { "Unsupported package data schema: ${data.schemaVersion}" }
        require(data.canonicalCodecs.map { it.contract }.distinct().size == data.canonicalCodecs.size) { "Duplicate canonical contract" }
        require(data.resourceMigrations.map { it.id }.distinct().size == data.resourceMigrations.size) { "Duplicate migration id" }
        require(data.settingsMigrations.map { it.id }.distinct().size == data.settingsMigrations.size) { "Duplicate settings migration id" }
        require(data.storageMigrations.map { it.id }.distinct().size == data.storageMigrations.size) { "Duplicate storage migration id" }
        require(data.artifacts.map { it.id }.distinct().size == data.artifacts.size) { "Duplicate packaged Artifact id" }
        data.artifacts.forEach {
            require(listOf(it.id, it.resource, it.kind, it.displayName, it.mediaType).all(String::isNotBlank)) {
                "Invalid packaged Artifact: ${it.id}"
            }
        }
        require(data.resources.map { it.id }.distinct().size == data.resources.size) { "Duplicate packaged Resource id" }
        data.resources.forEach {
            require(listOf(it.id, it.resource, it.contract, it.displayName, it.mediaType).all(String::isNotBlank)) {
                "Invalid packaged Resource: ${it.id}"
            }
        }
        fun publication(id: String) = declarations.singleOrNull { it.id == id && it.publication != null }
            ?: error("Missing or ambiguous data publication: $id")
        val supports = data.canonicalCodecs + data.codecs
        require(supports.distinct().size == supports.size) { "Duplicate codec support declaration" }
        supports.forEach {
            require(it.contract.isNotBlank() && it.contribution.isNotBlank()) { "Blank codec support declaration" }
            val codec = publication(it.contribution)
            require(codec.kind == "contribution" && codec.resourceCodec != null) { "Codec lacks typed contribution facts" }
        }
        data.resourceMigrations.forEach {
            require(listOf(it.id, it.scope, it.sourceContract, it.targetContract).all(String::isNotBlank) && it.from >= 0 && it.to > it.from) {
                "Invalid resource migration: ${it.id}"
            }
            require(publication(it.implementation).dataMigration) { "Migration publication lacks implementation facts: ${it.id}" }
        }
        data.settingsMigrations.forEach {
            require(it.id.isNotBlank() && it.implementation.isNotBlank() && it.from >= 0 && it.to > it.from) {
                "Invalid settings migration: ${it.id}"
            }
            require(publication(it.implementation).settingsMigration) { "Settings migration publication lacks implementation facts: ${it.id}" }
        }
        data.storageMigrations.forEach {
            require(it.id.isNotBlank() && it.implementation.isNotBlank() && it.from >= 0 && it.to > it.from) {
                "Invalid storage migration: ${it.id}"
            }
            require(publication(it.implementation).dataMigration) { "Storage migration publication lacks implementation facts: ${it.id}" }
        }
    }

    private fun version(value: JsonElement): Long {
        val primitive = value.jsonObject.getValue("schemaVersion").jsonPrimitive
        require(!primitive.isString) { "schemaVersion must be an integer" }
        return requireNotNull(primitive.longOrNull) { "schemaVersion must be an integer" }
    }

    private fun validate(declaration: StaticPluginDeclaration) {
        require(declaration.kind in setOf("operation", "extension-point", "contribution") && declaration.id.isNotBlank() && declaration.type.isNotBlank()) { "Invalid business declaration" }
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
            declaration.contract.type == "org.lsposed.lsprivilege.plugin.api.ResourceReader") {
            require(declaration.resourceReader != null) { "Resource reader publication has no concrete key/value schema facts" }
        }
        declaration.resourceReader?.let {
            val contract = declaration.contract
            require(declaration.kind == "contribution" && contract != null && contract.id == "lsprivilege.resource-reader" &&
                contract.type == "org.lsposed.lsprivilege.plugin.api.ResourceReader") {
                "Resource reader schema is not associated with its service publication"
            }
            require(it.key.root.classifier.isNotBlank() && it.value.root.classifier.isNotBlank() && !it.value.root.nullable) {
                "Resource reader key/value type facts are invalid"
            }
        }
        declaration.callables.forEach {
            require(it.name.isNotBlank() && it.signature.isNotBlank() && it.displayNameKey.isNotBlank() &&
                it.domains.all { domain -> domain in domains }) { "Invalid callable intent" }
        }
    }
}
