package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.TargetModel
import org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution
import org.lsposed.lsprivilege.plugin.host.distribution.PluginDownloadSnapshot
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryAuditFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryManagementRecord
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdateCandidate
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdateDecisionFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdatePolicy

data class HostCompatibility(
    val platform: PlatformModel,
    val architecture: ArchitectureModel,
    val platformVersion: Int?,
    val hostApiMajor: Int,
    val hostApiMinor: Int,
) {
    fun accepts(target: TargetModel): Boolean {
        val platformMatches = target.platform == PlatformModel.UNIVERSAL || target.platform == platform
        val architectureMatches = target.architecture == ArchitectureModel.UNIVERSAL || target.architecture == architecture
        val versionMatches = target.minimumPlatformVersion?.let { minimum ->
            platformVersion != null && platformVersion >= minimum
        } ?: true
        return platformMatches && architectureMatches && versionMatches
    }
}

internal data class InstalledFeatureIdentity(val release: PluginReleaseIdentity) {
    val featureId: PluginReleaseIdentity get() = release
}

/** The selected input is a physical locator, never part of plugin or module identity. */
internal data class PluginMaterialSource(val archiveSha256: String, val relativePath: String,
    val sha256: String, val size: Long) {
    init { require(listOf(archiveSha256, sha256).all { it.matches(Regex("[0-9a-f]{64}")) } && size >= 0) }
}

/** Unavailable old entries remain in their original store without inventing new identity fields. */
internal data class StoredPluginEntryDiagnostic(val section: String, val raw: kotlinx.serialization.json.JsonElement, val detail: String)

internal data class FeatureManagementState(
    val enabled: Set<InstalledFeatureIdentity> = emptySet(),
    val withdrawn: Set<InstalledFeatureIdentity> = emptySet(),
    val revision: Long = 0,
    val materials: Map<InstalledFeatureIdentity, PluginMaterialSource> = emptyMap(),
    /** Per-plugin historical conflicts do not make unrelated plugins unavailable. */
    val diagnostics: Map<InstalledFeatureIdentity, String> = emptyMap(),
    val unavailableEntries: List<StoredPluginEntryDiagnostic> = emptyList(),
) {
    init { require(enabled.intersect(withdrawn).isEmpty()) { "a withdrawn plugin cannot be enabled" } }
}

internal sealed interface FeatureManagementDiagnostic {
    data class Valid(val state: FeatureManagementState) : FeatureManagementDiagnostic
    data object Missing : FeatureManagementDiagnostic
    data class Corrupt(val reason: String) : FeatureManagementDiagnostic
}

internal sealed interface FeatureUninstallResult {
    data class PendingReclamation(val identity: InstalledFeatureIdentity) : FeatureUninstallResult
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

internal data class PluginRepositoryLocalSnapshot(
    val repositories: List<PluginRepositoryManagementRecord>,
    val downloads: List<PluginDownloadSnapshot>,
    val verifiedCandidates: Map<org.lsposed.lsprivilege.plugin.host.distribution.RepositoryReleaseIdentity, InstalledFeatureIdentity> = emptyMap(),
)

internal data class PluginManagementSnapshot(
    val activations: List<PluginActivationManagementRecord>,
    val actions: List<PluginActionDescriptor>,
    val shortcuts: List<PluginShortcutRecord>,
    val repositories: List<PluginRepositoryManagementRecord>,
    val updateCandidates: List<PluginUpdateCandidate>,
    val updatePolicy: PluginUpdatePolicy,
    val updateDecisions: List<PluginUpdateDecisionFact>,
    val repositoryAudit: List<PluginRepositoryAuditFact>,
    val downloads: List<PluginDownloadSnapshot>,
    /** Verified standard releases and static declarations; not activated or Ready instances. */
    val standardDistributions: List<InstalledPluginDistribution>,
    val standardFeatureManagement: FeatureManagementDiagnostic,
    val standardPlugins: Map<InstalledFeatureIdentity, InstalledPluginDistribution> = emptyMap(),
    val invalidDistributions: Map<String, org.lsposed.lsprivilege.plugin.host.distribution.RejectedPluginDistribution> = emptyMap(),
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
    GLOBALLY_DISABLED,
    MISSING_CONTRIBUTION,
    BINDING_CONFLICT,
}
