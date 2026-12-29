package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Path
import java.util.Collections
import java.util.ServiceLoader
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.distribution.*
import org.osgi.service.feature.FeatureService
import org.osgi.service.feature.ID

internal fun standardId(value: String): ID = ServiceLoader.load(FeatureService::class.java, FeatureService::class.java.classLoader)
    .single().getIDfromMavenCoordinates(value)
internal fun standardIdCopy(id: ID): ID = standardId(id.toString())

internal fun org.lsposed.lsprivilege.plugin.api.PluginIdentity.toFeatureInstallation(): InstalledFeatureIdentity =
    InstalledFeatureIdentity(archiveSha256, release)

/** Version-independent bundle family used by ordinary Context storage across plugin updates. */
internal fun standardModuleScope(module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity): String =
    module.stableFamily

internal fun runtimeModuleLocation(release: org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity, moduleId: String, sha256: String): String =
    "release:${release.groupId}:${release.artifactId}:${release.version}:${release.variant}:module:$moduleId:$sha256"

internal fun featureIdentityCopy(identity: InstalledFeatureIdentity) = identity.copy()

internal data class StandardPublicationRef(
    val installation: InstalledFeatureIdentity,
    val bundleId: String,
    val bundleSha256: String,
    val kind: String,
    val declarationId: String,
    val publicationId: String,
) {
    init {
        require(bundleSha256.matches(Regex("[0-9a-f]{64}"))) { "Publication needs an exact bundle SHA-256" }
        require(kind.isNotBlank() && declarationId.isNotBlank() && publicationId.isNotBlank()) { "Publication reference is incomplete" }
    }
    fun snapshot() = copy(installation = featureIdentityCopy(installation))
}

internal data class StandardCallerSelection(
    val caller: StandardPublicationRef,
    val contractKind: String,
    val contractId: String,
    val implementation: StandardPublicationRef,
) {
    init {
        require(contractKind in setOf("operation", "extension-point") && contractId.isNotBlank())
    }
    fun snapshot() = copy(caller = caller.snapshot(), implementation = implementation.snapshot())
}

internal class StandardDomainRecord(
    val hostDomainId: String,
    val executionDomain: ExecutionDomain,
    visibleFeatures: Set<InstalledFeatureIdentity>,
    caller: StandardPublicationRef? = null,
    configurations: Map<StandardPublicationRef, JsonObject> = emptyMap(),
    selections: List<StandardCallerSelection> = emptyList(),
) {
    init { require(hostDomainId.matches(Regex("[A-Za-z0-9._-]+"))) { "invalid Host domain ID" } }
    val visibleFeatures: Set<InstalledFeatureIdentity> = Collections.unmodifiableSet(visibleFeatures.mapTo(linkedSetOf(), ::featureIdentityCopy))
    val caller: StandardPublicationRef? = caller?.snapshot()
    val selections = Collections.unmodifiableList(selections.map(StandardCallerSelection::snapshot)).also { entries ->
        require(entries.map { Triple(it.caller, it.contractKind, it.contractId) }.distinct().size == entries.size) {
            "Repeated caller contract selection"
        }
        require(entries.all { it.caller.installation in this.visibleFeatures && it.implementation.installation in this.visibleFeatures }) {
            "Caller selection is outside visible Features"
        }
    }
    private val configurationTexts = configurations.mapKeys { it.key.snapshot() }.mapValues { it.value.toString() }
    init {
        require(configurationTexts.keys.all { it.installation in this.visibleFeatures }) {
            "Configuration publication is outside visible Features"
        }
    }
    val configurations: Map<StandardPublicationRef, JsonObject>
        get() = Collections.unmodifiableMap(configurationTexts.mapValues { Json.parseToJsonElement(it.value).jsonObject })
    fun configuration(publication: StandardPublicationRef): JsonObject =
        configurationTexts[publication]?.let { Json.parseToJsonElement(it).jsonObject } ?: JsonObject(emptyMap())
    fun snapshot() = StandardDomainRecord(hostDomainId, executionDomain, visibleFeatures, caller, configurations, selections)
}

internal data class StoredStandardDomain(val record: StandardDomainRecord, val revision: Long)
internal sealed interface StandardDomainDiagnostic {
    data object Missing : StandardDomainDiagnostic
    data class Valid(val stored: StoredStandardDomain) : StandardDomainDiagnostic
    data class Corrupt(val reason: String) : StandardDomainDiagnostic
}

internal enum class StandardPreparationFailureCode {
    DOMAIN_MISSING, REVISION_CONFLICT, CORRUPT_DOMAIN, CORRUPT_FEATURE_STATE,
    MISSING_INSTALLATION, CALLER_NOT_SELECTED, CALLER_INELIGIBLE, CALLER_DECLARATION_UNAVAILABLE,
}
internal class StandardPreparationException(val code: StandardPreparationFailureCode, detail: String) : IllegalStateException(detail)

internal enum class StandardFeatureExclusionReason { MISSING_INSTALLATION, WITHDRAWN, NOT_GLOBALLY_ENABLED }
internal data class StandardFeatureExclusion(val installation: InstalledFeatureIdentity, val reason: StandardFeatureExclusionReason)

private fun declarationCopy(declaration: StaticPluginDeclaration): StaticPluginDeclaration = declaration.copy(
    domains = Collections.unmodifiableList(declaration.domains.toList()),
    shape = declaration.shape.copy(gaps = Collections.unmodifiableList(declaration.shape.gaps.toList()),
        defaultArguments = Collections.unmodifiableList(declaration.shape.defaultArguments.toList())),
    callables = Collections.unmodifiableList(declaration.callables.map { it.copy(domains = Collections.unmodifiableList(it.domains.toList())) }),
)

private fun catalogStateCopy(state: DeclarationCatalogState): DeclarationCatalogState = when (state) {
    is DeclarationCatalogState.Available -> DeclarationCatalogState.Available(Collections.unmodifiableList(state.declarations.map(::declarationCopy)),
        state.data.copy(canonicalCodecs = Collections.unmodifiableList(state.data.canonicalCodecs.toList()),
            codecs = Collections.unmodifiableList(state.data.codecs.toList()),
            artifacts = Collections.unmodifiableList(state.data.artifacts.toList()),
            resources = Collections.unmodifiableList(state.data.resources.toList())))
    is DeclarationCatalogState.MissingProjection -> state.copy(actual = state.actual?.let { Json.parseToJsonElement(it.toString()) })
    is DeclarationCatalogState.UnsupportedVersion -> state.copy(raw = Json.parseToJsonElement(state.raw.toString()))
    is DeclarationCatalogState.MalformedProjection -> state.copy(reported = state.reported?.let { Json.parseToJsonElement(it.toString()) },
        actual = state.actual?.let { Json.parseToJsonElement(it.toString()) })
}

internal class StandardPreparationBundle(
    val id: String, val sha256: String, val size: Long, val relativePath: String, val source: Path,
    state: DeclarationCatalogState,
    val description: PluginDescription,
    val module: PluginModuleDescription,
    val releaseArchiveSha256: String,
) {
    val location: String = runtimeModuleLocation(
        org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity(description.release.group, description.release.artifact,
            description.release.version, description.release.variant), module.id, sha256)
    private val catalog = catalogStateCopy(state)
    val declarationState: DeclarationCatalogState get() = catalogStateCopy(catalog)
}

internal class StandardPreparationFeature(
    installation: InstalledFeatureIdentity, val archiveLength: Long, val archive: Path,
    featureJson: ByteArray, bundles: List<StandardPreparationBundle>, val origin: DistributionOriginDiagnostic,
) {
    val installation = featureIdentityCopy(installation)
    private val originalFeature = featureJson.copyOf()
    val featureJson: ByteArray get() = originalFeature.copyOf()
    val featureSha256: String = sha256(originalFeature)
    val bundles: List<StandardPreparationBundle> = Collections.unmodifiableList(bundles.toList())
}

/** Management facts only: no artifact pin, provider graph, Class space or Ready execution. */
internal class StandardPreparationInput(
    domain: StoredStandardDomain,
    management: FeatureManagementState,
    features: List<StandardPreparationFeature>,
    eligible: Set<InstalledFeatureIdentity>,
    excluded: List<StandardFeatureExclusion>,
    callerDeclaration: StaticPluginDeclaration,
) {
    val domain = StoredStandardDomain(domain.record.snapshot(), domain.revision)
    val management = FeatureManagementState(
        Collections.unmodifiableSet(management.enabled.mapTo(linkedSetOf(), ::featureIdentityCopy)),
        Collections.unmodifiableSet(management.withdrawn.mapTo(linkedSetOf(), ::featureIdentityCopy)),
        management.revision,
    )
    val requestedFeatures: Set<InstalledFeatureIdentity> get() = domain.record.visibleFeatures
    val features: List<StandardPreparationFeature> = Collections.unmodifiableList(features.toList())
    val eligibleFeatures: Set<InstalledFeatureIdentity> = Collections.unmodifiableSet(eligible.mapTo(linkedSetOf(), ::featureIdentityCopy))
    val excluded: List<StandardFeatureExclusion> = Collections.unmodifiableList(excluded.map { it.copy(installation = featureIdentityCopy(it.installation)) })
    private val declaration = declarationCopy(callerDeclaration)
    val callerDeclaration: StaticPluginDeclaration get() = declarationCopy(declaration)
}
