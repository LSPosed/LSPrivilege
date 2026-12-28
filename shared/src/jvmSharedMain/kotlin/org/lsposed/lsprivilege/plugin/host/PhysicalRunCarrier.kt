package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Path
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.distribution.*

/** Immutable management facts and exact input identities, never a live worker selection. */
@Serializable
internal data class PhysicalRunDescriptor(
    val format: Int = 6,
    val locale: String,
    val domain: PhysicalDomainDescriptor? = null,
    val managementRevision: Long = 0,
    val enabled: List<PhysicalFeatureIdentityDescriptor> = emptyList(),
    val withdrawn: List<PhysicalFeatureIdentityDescriptor> = emptyList(),
    val eligible: List<PhysicalFeatureIdentityDescriptor> = emptyList(),
    val excluded: List<PhysicalFeatureExclusionDescriptor> = emptyList(),
    val features: List<PhysicalFeatureDescriptor> = emptyList(),
    val callerDeclaration: StaticPluginDeclaration? = null,
    val payloads: List<PhysicalPayloadDescriptor> = emptyList(),
    val executionDomain: String = ExecutionDomain.APP_UID.name,
)

@Serializable internal data class PhysicalPayloadDescriptor(val id: String, val size: Long, val sha256: String)

@Serializable internal data class PhysicalFeatureIdentityDescriptor(val feature: String, val archiveSha256: String) {
    fun identity() = InstalledFeatureIdentity(archiveSha256, standardId(feature))
}
@Serializable internal data class PhysicalPublicationDescriptor(
    val installation: PhysicalFeatureIdentityDescriptor, val bundle: String, val sha256: String,
    val kind: String, val declaration: String, val publication: String,
) {
    fun reference() = StandardPublicationRef(installation.identity(), standardId(bundle), sha256, kind, declaration, publication)
}
@Serializable internal data class PhysicalSelectionDescriptor(
    val caller: PhysicalPublicationDescriptor, val kind: String, val contract: String,
    val implementation: PhysicalPublicationDescriptor,
)
@Serializable internal data class PhysicalConfigurationDescriptor(val publication: PhysicalPublicationDescriptor, val value: JsonObject)
@Serializable internal data class PhysicalDomainDescriptor(
    val id: String, val revision: Long, val executionDomain: String,
    val visible: List<PhysicalFeatureIdentityDescriptor>, val caller: PhysicalPublicationDescriptor?,
    val configurations: List<PhysicalConfigurationDescriptor>, val selections: List<PhysicalSelectionDescriptor>,
)
@Serializable internal data class PhysicalFeatureExclusionDescriptor(val installation: PhysicalFeatureIdentityDescriptor, val reason: String)
@Serializable internal data class PhysicalBundleDescriptor(
    val id: String, val sha256: String, val size: Long, val relativePath: String, val declarations: DeclarationCatalogState,
) {
    val inputId: String get() = "bundle:$id:$sha256"
}
@Serializable internal data class PhysicalFeatureDescriptor(
    val identity: PhysicalFeatureIdentityDescriptor, val archiveLength: Long, val featureJson: ByteArray,
    val bundles: List<PhysicalBundleDescriptor>, val origin: DistributionOriginDiagnostic,
) {
    val inputId: String get() = "archive:${identity.archiveSha256}"
}

internal object PhysicalRunCarrierCodec {
    private val json = Json { ignoreUnknownKeys = false; explicitNulls = false }
    fun encode(preparation: FrozenPhysicalRunPreparation): ByteArray = java.io.ByteArrayOutputStream().also { bytes ->
        java.util.zip.GZIPOutputStream(bytes).use { it.write(json.encodeToString(preparation.descriptor).encodeToByteArray()) }
    }.toByteArray()
    fun decode(bytes: ByteArray): PhysicalRunDescriptor = java.util.zip.GZIPInputStream(bytes.inputStream()).bufferedReader().use {
        json.decodeFromString<PhysicalRunDescriptor>(it.readText())
    }.also {
        require(it.format == 6) { "Unsupported physical carrier format" }
        requireCanonicalFrozenLocale(it.locale)
        it.inputFacts()
    }

    fun capture(input: StandardPreparationInput, locale: String): PhysicalRunDescriptor = PhysicalRunDescriptor(
        locale = requireCanonicalFrozenLocale(locale),
        domain = input.domain.let { (record, revision) -> PhysicalDomainDescriptor(record.hostDomainId, revision,
            record.executionDomain.name, record.visibleFeatures.map { it.wire() }, record.caller?.wire(),
            record.configurations.map { PhysicalConfigurationDescriptor(it.key.wire(), it.value) },
            record.selections.map { PhysicalSelectionDescriptor(it.caller.wire(), it.contractKind, it.contractId, it.implementation.wire()) }) },
        managementRevision = input.management.revision,
        enabled = input.management.enabled.map { it.wire() }, withdrawn = input.management.withdrawn.map { it.wire() },
        eligible = input.eligibleFeatures.map { it.wire() },
        excluded = input.excluded.map { PhysicalFeatureExclusionDescriptor(it.installation.wire(), it.reason.name) },
        features = input.features.filter { it.installation in input.eligibleFeatures }.map { feature ->
            PhysicalFeatureDescriptor(feature.installation.wire(), feature.archiveLength, feature.featureJson,
                feature.bundles.map { PhysicalBundleDescriptor(it.id.toString(), it.sha256, it.size, it.relativePath, it.declarationState) }, feature.origin)
        },
        callerDeclaration = input.callerDeclaration,
        executionDomain = input.domain.record.executionDomain.name,
    )
}

internal fun PhysicalRunDescriptor.inputFacts(): Map<String, Pair<Long, String>> = buildMap {
    ExecutionDomain.valueOf(executionDomain)
    if (domain == null) {
        require(callerDeclaration == null && managementRevision == 0L && enabled.isEmpty() && withdrawn.isEmpty() &&
            eligible.isEmpty() && excluded.isEmpty() && features.isEmpty()) { "Host-only execution contains plugin selection facts" }
    } else require(callerDeclaration != null && domain.executionDomain == executionDomain) { "Incomplete plugin execution identity" }
    require(features.map { it.identity }.distinct().size == features.size) { "Repeated frozen Feature" }
    require(eligible.distinct().size == eligible.size && features.map { it.identity }.toSet() == eligible.toSet()) { "Incomplete eligible Feature set" }
    fun add(id: String, size: Long, digest: String) {
        require(size >= 0 && digest.matches(Regex("[0-9a-f]{64}"))) { "Invalid frozen content identity" }
        val fact = size to digest
        require(put(id, fact)?.let { it == fact } != false) { "Conflicting physical input identity: $id" }
    }
    features.forEach { feature ->
        add(feature.inputId, feature.archiveLength, feature.identity.archiveSha256)
        require(feature.bundles.map { it.id }.distinct().size == feature.bundles.size) { "Repeated Feature bundle" }
        feature.bundles.forEach { add(it.inputId, it.size, it.sha256) }
    }
    require(payloads.map { it.id }.distinct().size == payloads.size) { "Repeated frozen payload" }
    payloads.forEach {
        require(it.id.startsWith("payload:")) { "Invalid frozen payload identity" }
        add(it.id, it.size, it.sha256)
    }
}

internal fun PhysicalRunDescriptor.preparationInput(sources: Map<String, Path>): StandardPreparationInput {
    require(sources.keys == inputFacts().keys) { "Frozen source set differs from descriptor" }
    val domain = requireNotNull(domain) { "Host-only execution has no plugin preparation" }
    fun identities(values: List<PhysicalFeatureIdentityDescriptor>): Set<InstalledFeatureIdentity> {
        require(values.distinct().size == values.size) { "Repeated Feature identity" }
        return values.mapTo(linkedSetOf()) { it.identity() }
    }
    val configuration = domain.configurations.associate { it.publication.reference() to it.value }
    require(configuration.size == domain.configurations.size) { "Repeated publication configuration" }
    val record = StandardDomainRecord(domain.id, ExecutionDomain.valueOf(domain.executionDomain), identities(domain.visible),
        domain.caller?.reference(), configuration, domain.selections.map {
            StandardCallerSelection(it.caller.reference(), it.kind, it.contract, it.implementation.reference())
        })
    require(domain.revision > 0 && managementRevision >= 0)
    val eligibleIdentities = identities(eligible)
    require(record.caller?.installation in eligibleIdentities) { "Frozen caller is outside eligible Features" }
    require(eligibleIdentities.all { it in record.visibleFeatures })
    return StandardPreparationInput(StoredStandardDomain(record, domain.revision),
        FeatureManagementState(identities(enabled), identities(withdrawn), managementRevision),
        features.map { feature -> StandardPreparationFeature(feature.identity.identity(), feature.archiveLength,
            sources.getValue(feature.inputId), feature.featureJson, feature.bundles.map { bundle ->
                StandardPreparationBundle(standardId(bundle.id), bundle.sha256, bundle.size, bundle.relativePath,
                    sources.getValue(bundle.inputId), bundle.declarations)
            }, feature.origin) }, eligibleIdentities,
        excluded.map { StandardFeatureExclusion(it.installation.identity(), StandardFeatureExclusionReason.valueOf(it.reason)) },
        requireNotNull(callerDeclaration))
}

internal fun physicalPreparationFromCarrier(runId: String, descriptor: PhysicalRunDescriptor,
    sources: Map<String, Path>, owner: AutoCloseable): FrozenPhysicalRunPreparation =
    FrozenPhysicalRunPreparation(runId, descriptor.locale, descriptor, sources, owner)

private fun InstalledFeatureIdentity.wire() = PhysicalFeatureIdentityDescriptor(featureId.toString(), archiveSha256)
private fun StandardPublicationRef.wire() = PhysicalPublicationDescriptor(installation.wire(), bundleId.toString(), bundleSha256,
    kind, declarationId, publicationId)

internal fun requireCanonicalFrozenLocale(value: String): String {
    require(value.isNotBlank()) { "frozen locale is blank" }
    val parsed = java.util.Locale.forLanguageTag(value)
    require(parsed.language.isNotBlank() && parsed.toLanguageTag() == value) { "frozen locale is not canonical" }
    return value
}
