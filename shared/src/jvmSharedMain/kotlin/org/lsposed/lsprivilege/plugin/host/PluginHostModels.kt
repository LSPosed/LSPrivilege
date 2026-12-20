package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.core.AdmittedPluginPackage
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.core.PluginPackageManifest
import org.lsposed.lsprivilege.plugin.core.PluginMetadataCodec
import org.lsposed.lsprivilege.plugin.core.TargetModel
import java.nio.file.Path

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
)

internal data class PluginInstallationManagementRecord(
    val identity: PluginPackageIdentity,
    val relativeDirectory: String,
    val hostCompatible: Boolean,
    val globallyEnabled: Boolean?,
    val selected: Boolean,
    val lastKnownGood: Boolean,
)

internal enum class ExactReferenceAvailability {
    PRESENT,
    INVALID_MANIFEST,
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
)
