package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.host.distribution.PluginProvenanceDiagnostic
import org.lsposed.lsprivilege.plugin.host.distribution.PluginDownloadSnapshot
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryManagementRecord
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryAuditFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdateCandidate
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdateDecisionFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdatePolicy
import org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.core.AdmittedPluginPackage
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.PluginPackageManifest
import org.lsposed.lsprivilege.plugin.core.TargetModel
import java.nio.file.Path
import org.osgi.service.feature.ID

data class HostCompatibility(
    val platform: PlatformModel,
    val architecture: ArchitectureModel,
    val platformVersion: Int?,
    val hostApiMajor: Int,
    val hostApiMinor: Int,
) {
    fun accepts(target: TargetModel): Boolean {
        val platformMatches = target.platform == PlatformModel.UNIVERSAL || target.platform == platform
        val architectureMatches =
            target.architecture == ArchitectureModel.UNIVERSAL || target.architecture == architecture
        val versionMatches = target.minimumPlatformVersion?.let { minimum ->
            platformVersion != null && platformVersion >= minimum
        } ?: true
        return platformMatches && architectureMatches && versionMatches
    }

    fun accepts(plugin: AdmittedPluginPackage): Boolean {
        return accepts(plugin.manifest)
    }

    fun accepts(manifest: PluginPackageManifest): Boolean {
        val range = manifest.hostApi
        val maximumMinor = range.maxMinor
        return accepts(manifest.target) &&
            range.major == hostApiMajor &&
            hostApiMinor >= range.minMinor &&
            (maximumMinor == null || hostApiMinor <= maximumMinor)
    }
}

data class PluginPackageIdentity(
    val coordinate: org.lsposed.lsprivilege.plugin.api.PluginCoordinate,
    val versionCode: Long,
    val target: TargetModel,
) {
    init {
        require(versionCode > 0) { "versionCode must be positive" }
    }

    val directoryName: String
        get() = buildString {
            append(versionCode)
            append('-')
            append(target.platform.name.lowercase())
            append('-')
            append(target.architecture.name.lowercase())
            target.minimumPlatformVersion?.let {
                append('-')
                append(it)
            }
        }

    companion object {
        fun from(plugin: AdmittedPluginPackage): PluginPackageIdentity {
            return PluginPackageIdentity(
                coordinate = plugin.manifest.plugin.coordinate,
                versionCode = plugin.manifest.plugin.versionCode,
                target = plugin.manifest.target,
            )
        }
    }
}

internal fun org.lsposed.lsprivilege.plugin.api.PluginIdentity.toPackageIdentity(): PluginPackageIdentity =
    PluginPackageIdentity(
        coordinate = coordinate,
        versionCode = versionCode,
        target = TargetModel(
            platform = PlatformModel.valueOf(target.platform.name),
            architecture = ArchitectureModel.valueOf(target.architecture.name),
            minimumPlatformVersion = target.minimumPlatformVersion,
        ),
    )

data class InstalledPluginPackage(
    val identity: PluginPackageIdentity,
    val directory: Path,
    val admitted: AdmittedPluginPackage,
)

data class InvalidInstalledPackage(
    val directory: Path,
    val reason: String,
)

data class InstalledInventory(
    val packages: List<InstalledPluginPackage>,
    val invalid: List<InvalidInstalledPackage>,
) {
    private val byIdentity = packages.associateBy(InstalledPluginPackage::identity)

    fun find(identity: PluginPackageIdentity): InstalledPluginPackage? = byIdentity[identity]
}

enum class PluginSelectionSource { BUNDLED, EXTERNAL }

data class PluginSelection(
    val coordinate: org.lsposed.lsprivilege.plugin.api.PluginCoordinate,
    val selected: PluginPackageIdentity?,
    val lastKnownGood: PluginPackageIdentity?,
    val source: PluginSelectionSource,
) {
    init {
        require(selected == null || selected.coordinate == coordinate)
        require(lastKnownGood == null || lastKnownGood.coordinate == coordinate)
    }
}

data class SelectionSnapshot(
    val selections: Map<org.lsposed.lsprivilege.plugin.api.PluginCoordinate, PluginSelection>,
    val corruptCoordinates: Set<org.lsposed.lsprivilege.plugin.api.PluginCoordinate>,
    val globallyEnabledInstallations: Set<PluginPackageIdentity> = emptySet(),
)

sealed interface DisabledPluginsSnapshot {
    data class Available(val coordinates: Set<org.lsposed.lsprivilege.plugin.api.PluginCoordinate>) : DisabledPluginsSnapshot
    data class FailSafe(val reason: String) : DisabledPluginsSnapshot
}

internal sealed interface PluginCatalogRecord {
    val relativeDirectory: String
    val manifestDigest: String?

    data class Valid(
        override val relativeDirectory: String,
        override val manifestDigest: String,
        val identity: PluginPackageIdentity,
        val manifest: PluginPackageManifest,
    ) : PluginCatalogRecord

    data class Invalid(
        override val relativeDirectory: String,
        override val manifestDigest: String?,
        val diagnostic: String,
    ) : PluginCatalogRecord
}

internal enum class PluginRegistryCacheCondition {
    REUSED,
    REBUILT,
    REBUILT_NOT_PERSISTED,
}

internal data class PluginRegistrySnapshot(
    val records: List<PluginCatalogRecord>,
    val cacheCondition: PluginRegistryCacheCondition,
    val persistenceDiagnostic: String? = null,
) {
    val valid: List<PluginCatalogRecord.Valid> = records.filterIsInstance<PluginCatalogRecord.Valid>()
    val invalid: List<PluginCatalogRecord.Invalid> = records.filterIsInstance<PluginCatalogRecord.Invalid>()

    init {
        require(records.map(PluginCatalogRecord::relativeDirectory).distinct().size == records.size) {
            "Registry snapshot contains duplicate installation directories"
        }
        require(valid.map(PluginCatalogRecord.Valid::identity).distinct().size == valid.size) {
            "Registry snapshot contains duplicate exact installation identities"
        }
    }
}

internal sealed interface GlobalEnableDiagnostic {
    data class Valid(val installations: Set<PluginPackageIdentity>) : GlobalEnableDiagnostic
    data object Missing : GlobalEnableDiagnostic
    data class Corrupt(val reason: String) : GlobalEnableDiagnostic
}

internal data class InstalledFeatureIdentity(val archiveSha256: String, val featureId: ID) {
    init {
        require(archiveSha256.length == 64 && archiveSha256.all { it in '0'..'9' || it in 'a'..'f' }) {
            "Feature installation needs a canonical archive SHA-256"
        }
    }
}

internal data class FeatureManagementState(
    val enabled: Set<InstalledFeatureIdentity> = emptySet(),
    val withdrawn: Set<InstalledFeatureIdentity> = emptySet(),
) {
    init {
        require(enabled.intersect(withdrawn).isEmpty()) { "a withdrawn Feature cannot be enabled" }
    }
}

internal sealed interface FeatureManagementDiagnostic {
    data class Valid(val state: FeatureManagementState) : FeatureManagementDiagnostic
    data object Missing : FeatureManagementDiagnostic
    data class Corrupt(val reason: String) : FeatureManagementDiagnostic
}

internal sealed interface FeatureUninstallResult {
    data class PendingReclamation(val identity: InstalledFeatureIdentity) : FeatureUninstallResult
}

internal data class CorruptSelectionRecord(
    val relativePath: String,
    val coordinate: org.lsposed.lsprivilege.plugin.api.PluginCoordinate?,
    val diagnostic: String,
)

internal data class PluginSelectionDiagnosticSnapshot(
    val selections: Map<org.lsposed.lsprivilege.plugin.api.PluginCoordinate, PluginSelection>,
    val corruptRecords: List<CorruptSelectionRecord>,
    val globalEnable: GlobalEnableDiagnostic,
) {
    val hasSelectionEntries: Boolean
        get() = selections.isNotEmpty() || corruptRecords.isNotEmpty()
}

internal sealed interface ActivationStoreDiagnostic {
    val storageKey: String

    data class Valid(
        override val storageKey: String,
        val record: PluginActivationRecord,
        val revision: Long,
    ) : ActivationStoreDiagnostic

    data class Corrupt(
        override val storageKey: String,
        val diagnostic: String,
    ) : ActivationStoreDiagnostic
}

internal enum class ActivationHealth {
    VALID,
    CORRUPT_RECORD,
    MISSING_INSTALLATION,
    INVALID_INSTALLATION,
    GLOBALLY_DISABLED,
    INCOMPATIBLE_INSTALLATION,
    MISSING_CONTRIBUTION,
    BINDING_CONFLICT,
    GLOBAL_ENABLE_STATE_UNAVAILABLE,
}

internal data class PluginActivationManagementRecord(
    val storageKey: String,
    val hostDomainId: String?,
    val health: ActivationHealth,
    val diagnostic: String? = null,
    val record: PluginActivationRecord? = null,
    val revision: Long? = null,
)

internal data class PluginInstallationManagementRecord(
    val identity: PluginPackageIdentity,
    val relativeDirectory: String,
    val hostCompatible: Boolean,
    val globallyEnabled: Boolean?,
    val selected: Boolean,
    val lastKnownGood: Boolean,
    val provenance: PluginProvenanceDiagnostic,
)

internal enum class ExactReferenceAvailability {
    PRESENT,
    INVALID_MANIFEST,
    INVALID_INSTALLATION,
    MISSING,
}

internal data class PluginSelectionManagementRecord(
    val coordinate: org.lsposed.lsprivilege.plugin.api.PluginCoordinate,
    val selected: PluginPackageIdentity?,
    val selectedAvailability: ExactReferenceAvailability?,
    val lastKnownGood: PluginPackageIdentity?,
    val lastKnownGoodAvailability: ExactReferenceAvailability?,
    val source: PluginSelectionSource,
)

internal data class PluginManagementSnapshot(
    val registry: PluginRegistrySnapshot,
    val selections: PluginSelectionDiagnosticSnapshot,
    val installations: List<PluginInstallationManagementRecord>,
    val selectionStates: List<PluginSelectionManagementRecord>,
    val activations: List<PluginActivationManagementRecord>,
    val pendingDeletions: List<PendingPluginDeletion>,
    val actions: List<PluginActionDescriptor>,
    val shortcuts: List<PluginShortcutRecord>,
    val repositories: List<PluginRepositoryManagementRecord>,
    val updateCandidates: List<PluginUpdateCandidate>,
    val updatePolicy: PluginUpdatePolicy,
    val updateDecisions: List<PluginUpdateDecisionFact>,
    val repositoryAudit: List<PluginRepositoryAuditFact>,
    val downloads: List<PluginDownloadSnapshot>,
    /** Verified standard installations and static declarations; not activated or Ready instances. */
    val standardDistributions: List<InstalledPluginDistribution>,
    val standardFeatureManagement: FeatureManagementDiagnostic,
)

internal data class PendingPluginDeletion(
    val relativeDirectory: String?,
    val identity: PluginPackageIdentity?,
    val retained: Boolean?,
    val diagnostic: String? = null,
)

internal enum class PluginActionKind {
    ATTACK_RUN,
    OPERATION,
    MANAGEMENT,
}

internal data class PluginActionDescriptor(
    val actionId: String,
    val exactOwner: ExactExtensionRef,
    val kind: PluginActionKind,
    val contractId: String?,
    val dispatchKey: String?,
    val requiredDomains: Set<ExecutionDomain>,
    val unavailableReason: String? = null,
)

internal data class PluginActionReference(
    val actionId: String,
    val exactOwner: ExactExtensionRef,
    val kind: PluginActionKind,
    val dispatchKey: String?,
)

internal data class PluginShortcutRecord(
    val shortcutId: String,
    val action: PluginActionReference,
) {
    init {
        require(shortcutId.matches(Regex("[A-Za-z0-9._-]+"))) { "invalid shortcut ID" }
    }
}

internal data class ResolvedPluginShortcut(
    val record: PluginShortcutRecord,
    val descriptor: PluginActionDescriptor?,
    val unavailableReason: String?,
)

internal sealed interface ActivationMutationResult {
    data class Applied(
        val record: PluginActivationRecord,
        val revision: Long,
    ) : ActivationMutationResult

    data class Rejected(
        val code: PluginManagementFailureCode,
        val diagnostic: String,
        val currentRevision: Long?,
    ) : ActivationMutationResult
}

internal data class ActivationDeletionResult(
    val deleted: Boolean,
    val previous: PluginActivationRecord?,
    val previousRevision: Long?,
    val diagnostic: String? = null,
)

internal enum class PluginManagementFailureCode {
    REVISION_CONFLICT,
    CORRUPT_AUTHORITY,
    MISSING_INSTALLATION,
    INVALID_INSTALLATION,
    INCOMPATIBLE_INSTALLATION,
    GLOBALLY_DISABLED,
    MISSING_CONTRIBUTION,
    BINDING_CONFLICT,
}

internal enum class SelectionReferenceField { SELECTED, LAST_KNOWN_GOOD }

internal sealed interface PluginRepairCommand {
    data object RebuildRegistry : PluginRepairCommand
    data class ClearCorruptSelection(val relativePath: String) : PluginRepairCommand
    data class ClearDanglingSelection(
        val coordinate: PluginCoordinate,
        val field: SelectionReferenceField,
    ) : PluginRepairCommand
    data class ClearActivation(val storageKey: String) : PluginRepairCommand
    data class ClearCorruptProvenance(val identity: PluginPackageIdentity) : PluginRepairCommand
}

internal data class PluginRepairResult(
    val command: PluginRepairCommand,
    val changed: Boolean,
    val before: String,
    val after: String,
    val reason: String,
)
