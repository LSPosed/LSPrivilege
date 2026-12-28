package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.PluginMigrationDescriptor
import org.lsposed.lsprivilege.plugin.core.DependencyModel
import org.lsposed.lsprivilege.plugin.core.ExtensionPointCardinalityModel
import org.lsposed.lsprivilege.plugin.core.ExtensionModel
import org.lsposed.lsprivilege.plugin.core.ExtensionPointModel
import org.lsposed.lsprivilege.plugin.core.ModuleModel
import org.lsposed.lsprivilege.plugin.core.OperationSurfaceBeanModel

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.IdentityHashMap
import java.util.UUID
import kotlinx.serialization.json.jsonPrimitive
import org.lsposed.lsprivilege.plugin.host.distribution.FixedPluginArchive
import org.lsposed.lsprivilege.plugin.host.distribution.PathPluginArchiveSource
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSource
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveStager
import org.lsposed.lsprivilege.plugin.host.distribution.PluginInstallTransactionStore
import org.lsposed.lsprivilege.plugin.host.distribution.PluginProvenanceDiagnostic
import org.lsposed.lsprivilege.plugin.host.distribution.PluginProvenanceRecord
import org.lsposed.lsprivilege.plugin.host.distribution.PluginProvenanceStore
import org.lsposed.lsprivilege.plugin.host.distribution.PluginDownloadTicket
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryAuditStore
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryCatalogCoordinator
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryCatalogStore
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfig
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfigDiagnostic
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfigStore
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryDownloadCoordinator
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryException
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryFailureCode
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryInstallRequest
import org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryTransport
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdateCandidate
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdateCandidateKind
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdateDecisionFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdatePolicy
import org.lsposed.lsprivilege.plugin.host.distribution.PluginUpdatePolicyStore
import org.lsposed.lsprivilege.plugin.host.distribution.PluginDistributionStorage
import org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution
import org.osgi.service.feature.ID
import org.apache.maven.artifact.versioning.ComparableVersion
import org.lsposed.lsprivilege.plugin.host.distribution.RepositoryFeatureIdentity
import org.lsposed.lsprivilege.plugin.host.distribution.StaticPluginDeclaration
import org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState

private const val OPERATION_SURFACE_POINT = "lsprivilege.operationSurface"
private const val ATTACK_POINT = "lsprivilege.attack"
private const val DEFAULT_MAXIMUM_PLUGIN_ARCHIVE_LENGTH = 512L * 1024L * 1024L

internal sealed interface BundledDistributionImportResult {
    data class Imported(val distribution: InstalledPluginDistribution) : BundledDistributionImportResult
    data object SkippedWithdrawn : BundledDistributionImportResult
}

class PluginManager(
    private val root: Path,
    private val compatibility: HostCompatibility,
    private val retention: InstalledDirectoryRetention = InstalledDirectoryRetention(root.resolve("plugins")),
    maximumConcurrentPluginDownloads: Int = 2,
    private val maximumPluginArchiveLength: Long = DEFAULT_MAXIMUM_PLUGIN_ARCHIVE_LENGTH,
) {
    private val installer = PluginPackageInstaller(root, compatibility, retention)
    private val scanner = PluginInventoryScanner(root)
    private val registry = PluginRegistry(root)
    private val selections = PluginSelectionStore(root)
    private val activations = PluginActivationStore(root)
    private val shortcuts = PluginShortcutStore(root)
    private val archiveStager = PluginArchiveStager(root)
    private val distributions = PluginDistributionStorage(root)
    private val provenance = PluginProvenanceStore(root)
    private val installTransactions = PluginInstallTransactionStore(root, provenance)
    private val repositoryConfigs = PluginRepositoryConfigStore(root)
    private val repositoryCatalogs = PluginRepositoryCatalogStore(root)
    private val repositoryCoordinator = PluginRepositoryCatalogCoordinator(repositoryConfigs, repositoryCatalogs)
    private val repositoryDownloads = PluginRepositoryDownloadCoordinator(
        repositoryCoordinator,
        maximumConcurrentPluginDownloads,
    )
    private val updatePolicies = PluginUpdatePolicyStore(root)
    private val repositoryAudit = PluginRepositoryAuditStore(root)
    private val disabled = DisabledPluginsStore(root)
    private val startup = PluginStartupRecovery(root)
    private val stateLock = root.resolve("plugin-state.lock")
    private val startupAttempts = IdentityHashMap<PluginSet, String>()
    internal var afterRegistryRefreshForTest: (() -> Unit)? = null

    init {
        require(maximumPluginArchiveLength >= 0) { "plugin archive byte limit must not be negative" }
    }

    fun installExternal(archive: Path): InstalledPluginPackage = installSource(
        PathPluginArchiveSource(
            archive,
            PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER),
        ),
    )

    internal fun installSource(
        source: PluginArchiveSource,
        maximumLength: Long = maximumPluginArchiveLength,
        isCanceled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
    ): InstalledPluginPackage = mutateState {
        val recoveryFailures = recoverInstallationTransactions()
        require(recoveryFailures.isEmpty()) {
            "pending plugin install transactions must recover before install: ${recoveryFailures.joinToString("; ")}"
        }
        archiveStager.stage(source, maximumLength, isCanceled, onProgress).use(::installFixedArchive)
    }

    internal fun installDistribution(
        source: PluginArchiveSource,
        maximumLength: Long = maximumPluginArchiveLength,
        isCanceled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
    ): InstalledPluginDistribution = mutateState {
        selections.featureManagementForMutation()
        val installed = prepareDistributionContent(source, maximumLength, isCanceled, onProgress)
        val restored = installed.features.mapTo(hashSetOf()) { InstalledFeatureIdentity(installed.archiveSha256, it.id) }
        selections.updateFeatureManagement { it.copy(withdrawn = it.withdrawn - restored) }
        installed
    }

    internal fun importBundledDistribution(
        source: PluginArchiveSource,
        maximumLength: Long = maximumPluginArchiveLength,
    ): BundledDistributionImportResult = mutateState {
        require(source.fact.kind == PluginArchiveSourceKind.BUNDLED) {
            "bundled distribution import requires BUNDLED source provenance"
        }
        val management = selections.featureManagementForMutation()
        archiveStager.stage(source, maximumLength).use { archive ->
            val withdrawn = management.withdrawn
                .asSequence()
                .filter { it.archiveSha256 == archive.sha256 }
                .mapTo(hashSetOf()) { it.featureId }
            val installed = distributions.importBundled(archive, withdrawn)
            if (installed == null) {
                BundledDistributionImportResult.SkippedWithdrawn
            } else {
                BundledDistributionImportResult.Imported(installed)
            }
        }
    }

    private fun prepareDistributionContent(
        source: PluginArchiveSource,
        maximumLength: Long,
        isCanceled: () -> Boolean,
        onProgress: (Long) -> Unit,
        expectedSha256: String? = null,
    ): InstalledPluginDistribution = archiveStager.stage(source, maximumLength, isCanceled, onProgress).use { archive ->
        require(expectedSha256 == null || archive.sha256 == expectedSha256) { "replacement archive content identity differs" }
        distributions.install(archive)
    }

    internal fun distributionInventory(): List<InstalledPluginDistribution> =
        PluginStoreTransactionLock.withLock(root) { distributions.inventory() }

    internal fun putStandardDomain(record: StandardDomainRecord, expectedRevision: Long): StoredStandardDomain = mutateState {
        val inventory = distributions.inventory()
        val installed = standardFeatureInstallations(inventory)
        record.visibleFeatures.forEach { identity ->
            if (identity !in installed) throw StandardPreparationException(StandardPreparationFailureCode.MISSING_INSTALLATION,
                "standard domain references an absent Feature: $identity")
        }
        record.caller?.let { caller ->
            if (caller.installation !in record.visibleFeatures) throw StandardPreparationException(StandardPreparationFailureCode.CALLER_INELIGIBLE,
                "caller is outside the domain visible Features")
            standardCallerDeclaration(caller, installed)
        }
        record.configurations.keys.forEach { publication -> standardCallerDeclaration(publication, installed) }
        activations.writeStandard(record, expectedRevision)
    }

    internal fun standardDomain(hostDomainId: String): StandardDomainDiagnostic =
        PluginStoreTransactionLock.withLock(root) { activations.readStandard(hostDomainId) }

    internal fun copyStandardPreparation(input: StandardPreparationInput, destination: Path, register: (StandardBundleCopy) -> Unit) = mutateState {
        copyStandardPreparationInputs(root, input, destination, register)
    }

    internal fun captureStandardPreparation(hostDomainId: String, expectedRevision: Long? = null): StandardPreparationInput = mutateState {
        val stored = when (val diagnostic = activations.readStandard(hostDomainId)) {
            StandardDomainDiagnostic.Missing -> throw StandardPreparationException(StandardPreparationFailureCode.DOMAIN_MISSING, "standard domain is missing: $hostDomainId")
            is StandardDomainDiagnostic.Corrupt -> throw StandardPreparationException(StandardPreparationFailureCode.CORRUPT_DOMAIN, diagnostic.reason)
            is StandardDomainDiagnostic.Valid -> diagnostic.stored
        }
        if (expectedRevision != null && expectedRevision != stored.revision) throw StandardPreparationException(
            StandardPreparationFailureCode.REVISION_CONFLICT, "expected standard domain revision $expectedRevision but found ${stored.revision}")
        val management = when (val diagnostic = selections.readFeatureManagementDiagnostic()) {
            FeatureManagementDiagnostic.Missing -> FeatureManagementState()
            is FeatureManagementDiagnostic.Valid -> diagnostic.state
            is FeatureManagementDiagnostic.Corrupt -> throw StandardPreparationException(StandardPreparationFailureCode.CORRUPT_FEATURE_STATE, diagnostic.reason)
        }
        standardPreparation(stored, management)
    }

    private fun standardPreparation(stored: StoredStandardDomain, management: FeatureManagementState,
        requireEnabled: Boolean = true): StandardPreparationInput {
        val caller = stored.record.caller ?: throw StandardPreparationException(StandardPreparationFailureCode.CALLER_NOT_SELECTED,
            "standard domain has no selected plugin caller")
        val installed = standardFeatureInstallations(distributions.inventory())
        val excluded = stored.record.visibleFeatures.mapNotNull { identity ->
            val reason = when {
                identity !in installed -> StandardFeatureExclusionReason.MISSING_INSTALLATION
                identity in management.withdrawn -> StandardFeatureExclusionReason.WITHDRAWN
                requireEnabled && identity !in management.enabled -> StandardFeatureExclusionReason.NOT_GLOBALLY_ENABLED
                else -> null
            }
            reason?.let { StandardFeatureExclusion(identity, it) }
        }
        val eligible = stored.record.visibleFeatures - excluded.map { it.installation }.toSet()
        if (caller.installation !in eligible) throw StandardPreparationException(StandardPreparationFailureCode.CALLER_INELIGIBLE,
            "selected caller is not in the installed, globally enabled domain intersection")
        val declaration = standardCallerDeclaration(caller, installed)
        val features = stored.record.visibleFeatures.filter { it in installed }
            .sortedWith(compareBy<InstalledFeatureIdentity> { it.featureId.toString() }.thenBy { it.archiveSha256 }).map { identity ->
            val distribution = installed.getValue(identity)
            val feature = distribution.features.single { it.id == identity.featureId }
            val catalog = distribution.declarationCatalog.single { it.featureId == identity.featureId.toString() }
            StandardPreparationFeature(identity, distribution.archiveLength, distribution.directory.resolve("archive.zip"),
                distributions.featureContent(distribution, identity.featureId), feature.bundles.map { member ->
                    val bundle = catalog.bundles.single { it.bundleId == member.id.toString() }
                    StandardPreparationBundle(member.id, bundle.bundle.sha256, bundle.bundle.size, bundle.bundle.path,
                        distribution.bundleFile(bundle.bundle), bundle.state)
                }, distribution.origin)
        }
        return StandardPreparationInput(stored, management, features, eligible, excluded, declaration)
    }

    private fun standardFeatureInstallations(inventory: List<InstalledPluginDistribution>): Map<InstalledFeatureIdentity, InstalledPluginDistribution> =
        inventory.flatMap { distribution -> distribution.features.map { feature ->
            InstalledFeatureIdentity(distribution.archiveSha256, feature.id) to distribution
        } }.toMap()

    private fun standardCallerDeclaration(caller: StandardPublicationRef,
        installed: Map<InstalledFeatureIdentity, InstalledPluginDistribution>): StaticPluginDeclaration {
        val distribution = installed[caller.installation] ?: throw StandardPreparationException(
            StandardPreparationFailureCode.CALLER_DECLARATION_UNAVAILABLE, "caller Feature installation is missing")
        val catalog = distribution.declarationCatalog.single { it.featureId == caller.installation.featureId.toString() }
        val bundle = catalog.bundles.singleOrNull { it.bundleId == caller.bundleId.toString() && it.bundle.sha256 == caller.bundleSha256 }
        val declarations = (bundle?.state as? DeclarationCatalogState.Available)?.declarations.orEmpty()
        return declarations.singleOrNull { it.kind == caller.kind && it.id == caller.declarationId && it.publication?.publicationId == caller.publicationId }
            ?: throw StandardPreparationException(StandardPreparationFailureCode.CALLER_DECLARATION_UNAVAILABLE,
                "caller publication is absent, ambiguous, or its declaration is not interpretable")
    }

    internal fun setFeatureGloballyEnabled(identity: InstalledFeatureIdentity, enabled: Boolean) = mutateState {
        if (enabled) {
            requireInstalledFeature(identity)
        }
        selections.setFeatureEnabled(identity, enabled)
    }

    internal fun requestFeatureUninstall(identity: InstalledFeatureIdentity): FeatureUninstallResult = mutateState {
        val state = selections.featureManagementForMutation()
        if (identity !in state.withdrawn) requireInstalledFeature(identity)
        selections.updateFeatureManagement { it.copy(enabled = it.enabled - identity, withdrawn = it.withdrawn + identity) }
        FeatureUninstallResult.PendingReclamation(identity)
    }

    internal fun replaceFeatureInstallation(
        from: InstalledFeatureIdentity,
        to: InstalledFeatureIdentity,
        source: PluginArchiveSource,
        maximumLength: Long = maximumPluginArchiveLength,
        isCanceled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
    ): InstalledPluginDistribution = mutateState {
        val state = selections.featureManagementForMutation()
        val original = requireInstalledFeature(from)
        require(from !in state.withdrawn) { "cannot replace a withdrawn Feature installation" }
        require(sameFeatureFamily(from.featureId, to.featureId)) { "replacement must have the same Feature group/artifact/type/classifier" }
        if (from == to) return@mutateState original
        val replacement = prepareDistributionContent(source, maximumLength, isCanceled, onProgress, to.archiveSha256)
        require(replacement.features.any { it.id == to.featureId }) { "replacement archive does not contain the exact target Feature" }
        selections.updateFeatureManagement { previous ->
            FeatureManagementState(
                enabled = (previous.enabled - from) + if (from in previous.enabled) setOf(to) else emptySet(),
                withdrawn = (previous.withdrawn + from) - to,
            )
        }
        replacement
    }

    private fun requireInstalledFeature(identity: InstalledFeatureIdentity): InstalledPluginDistribution =
        requireNotNull(distributions.inventory().singleOrNull { installed ->
            installed.archiveSha256 == identity.archiveSha256 && installed.features.any { it.id == identity.featureId }
        }) { "missing or invalid exact Feature installation" }

    private fun sameFeatureFamily(first: ID, second: ID): Boolean = first.groupId == second.groupId &&
        first.artifactId == second.artifactId && first.type == second.type && first.classifier == second.classifier

    internal fun putRepositoryConfig(
        config: PluginRepositoryConfig,
        expectedRevision: Long? = null,
    ): PluginRepositoryConfigDiagnostic = mutateState {
        repositoryCoordinator.putConfig(config, expectedRevision)
    }

    internal fun deleteRepositoryConfig(repositoryId: String, expectedRevision: Long? = null): Boolean = mutateState {
        repositoryCoordinator.deleteConfig(repositoryId, expectedRevision)
    }

    internal fun refreshRepository(
        repositoryId: String,
        transport: PluginRepositoryTransport,
        isCanceled: () -> Boolean = { false },
    ) = repositoryCoordinator.refresh(repositoryId, transport, isCanceled)

    internal fun setUpdatePolicy(value: PluginUpdatePolicy, expectedRevision: Long): PluginUpdatePolicy = mutateState {
        updatePolicies.write(value, expectedRevision, System.currentTimeMillis())
    }

    internal fun prepareRepositoryInstall(request: PluginRepositoryInstallRequest): PluginDownloadTicket = mutateState {
        val catalog = repositoryCoordinator.currentCatalog(request.repositoryId)
        val entry = catalog.entries.singleOrNull { it.identity == request.identity }
        val resolution = currentFeatureResolution(request.identity)
        val current = request.replaceFrom ?: resolution.installations.singleOrNull()
        val policy = updatePolicies.read()
        val automaticReplacement = !request.explicit && request.replaceFrom != null
        val automaticProvenanceFailure = if (!request.explicit && current != null && !automaticReplacement) {
            if (requireInstalledFeature(current).source?.kind == PluginArchiveSourceKind.REPOSITORY) null else
                "current installation provenance is not repository-backed"
        } else null
        if (request.replaceFrom != null && !automaticReplacement) {
            requireInstalledFeature(request.replaceFrom)
            require(request.replaceFrom !in selections.featureManagementForMutation().withdrawn) { "cannot replace a withdrawn Feature installation" }
            require(sameFeatureFamily(request.replaceFrom.featureId, request.identity.featureId)) { "replacement Feature family differs" }
        }
        val rejection = when {
            automaticReplacement -> "Feature replacement requires an explicit request"
            resolution.diagnostic != null -> resolution.diagnostic
            request.replaceFrom == null && resolution.installations.size > 1 -> "current Feature installation is ambiguous; specify replaceFrom"
            catalog.generation != request.catalogGeneration -> "catalog generation is stale"
            entry == null -> "exact candidate is missing"
            entry.archiveLength > maximumPluginArchiveLength -> "candidate archive exceeds the Host byte limit"
            !request.explicit && !policy.automaticDownload -> "automatic download is disabled"
            automaticProvenanceFailure != null -> automaticProvenanceFailure
            current != null && ComparableVersion(request.identity.featureId.version) < ComparableVersion(current.featureId.version) &&
                !request.allowDowngrade && !policy.allowDowngrade -> "downgrade is not allowed"
            else -> null
        }
        fun decisionFact(accepted: Boolean, reason: String) = PluginUpdateDecisionFact(
            decisionId = UUID.randomUUID().toString(),
            repositoryId = request.repositoryId,
            catalogGeneration = request.catalogGeneration,
            candidate = request.identity,
            currentIdentity = current,
            accepted = accepted,
            reason = reason,
            decidedAtEpochMillis = System.currentTimeMillis(),
        )
        if (rejection != null) {
            repositoryAudit.recordDecision(decisionFact(false, rejection))
            val code = when {
                automaticReplacement -> PluginRepositoryFailureCode.EXPLICIT_REPLACEMENT_REQUIRED
                rejection == "downgrade is not allowed" -> PluginRepositoryFailureCode.DOWNGRADE_NOT_ALLOWED
                rejection == "candidate target is incompatible" -> PluginRepositoryFailureCode.INCOMPATIBLE
                rejection == "candidate archive exceeds the Host byte limit" -> PluginRepositoryFailureCode.LENGTH_LIMIT
                rejection == "automatic download is disabled" ->
                    PluginRepositoryFailureCode.AUTOMATIC_DOWNLOAD_DISABLED
                rejection.startsWith("current installation provenance is") ->
                    PluginRepositoryFailureCode.PROVENANCE_UNKNOWN
                else -> PluginRepositoryFailureCode.CANDIDATE_STALE
            }
            throw PluginRepositoryException(code, rejection)
        }
        val ticket = try {
            repositoryDownloads.prepare(request)
        } catch (error: PluginRepositoryException) {
            repositoryAudit.recordDecision(decisionFact(false, error.message.orEmpty()))
            throw error
        }
        try {
            repositoryAudit.recordDecision(
                decisionFact(true, if (request.explicit) "explicit install accepted" else "automatic download accepted"),
            )
        } catch (error: Throwable) {
            repositoryDownloads.releasePrepared(ticket.downloadId)
            throw error
        }
        ticket
    }

    internal fun installRepository(
        ticket: PluginDownloadTicket,
        transport: PluginRepositoryTransport,
    ): InstalledPluginDistribution = repositoryDownloads.downloadAndInstall(ticket, transport) {
        source, maximumLength, isCanceled, onProgress ->
        mutateState {
            selections.featureManagementForMutation()
            val candidate = ticket.entry.identity
            val installed = prepareDistributionContent(source, minOf(maximumLength, maximumPluginArchiveLength),
                isCanceled, onProgress, candidate.archiveSha256)
            distributions.requireFeatureContent(installed, candidate.featureId, candidate.featureSha256)
            val from = ticket.replaceFrom
            if (from != null) {
                requireInstalledFeature(from)
                require(sameFeatureFamily(from.featureId, candidate.featureId)) { "replacement Feature family differs" }
            }
            selections.updateFeatureManagement { state ->
                if (from == null) state.copy(withdrawn = state.withdrawn - candidate.installation) else {
                    require(from !in state.withdrawn) { "cannot replace a withdrawn Feature installation" }
                    if (from == candidate.installation) state else FeatureManagementState(
                        (state.enabled - from) + if (from in state.enabled) setOf(candidate.installation) else emptySet(),
                        (state.withdrawn + from) - candidate.installation,
                    )
                }
            }
            installed
        }
    }

    internal fun cancelRepositoryDownload(downloadId: String): Boolean = repositoryDownloads.cancel(downloadId)

    fun installBundled(archives: Collection<Path>): List<InstalledPluginPackage> = PluginStoreTransactionLock.withLock(root) {
        val installed = archives.map { archive ->
            installSource(
                PathPluginArchiveSource(
                    archive,
                    PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED),
                ),
            )
        }
        mutateState {
            selections.reconcileBundled(
                inventory = scanner.scan(),
                bundledIdentities = installed.map { it.identity }.toSet(),
                compatibility = compatibility,
                disabled = disabled.read(),
            )
        }
        installed
    }

    fun setDisabled(coordinates: Set<PluginCoordinate>) = mutateState { disabled.replace(coordinates) }

    fun setGloballyEnabled(identity: PluginPackageIdentity, enabled: Boolean) = mutateState {
        if (enabled) {
            val installed = requireNotNull(scanner.scan().find(identity)) {
                "cannot enable a missing or invalid plugin package"
            }
            require(compatibility.accepts(installed.admitted)) { "cannot enable an incompatible plugin package" }
            selections.enable(identity)
        } else {
            selections.disable(identity)
        }
    }

    fun repairDisabled(coordinates: Set<PluginCoordinate>) = mutateState { disabled.repair(coordinates) }

    fun select(identity: PluginPackageIdentity, source: PluginSelectionSource) = mutateState {
        val installed = requireNotNull(scanner.scan().find(identity)) {
            "cannot select a missing or invalid plugin package"
        }
        require(compatibility.accepts(installed.admitted)) { "cannot select an incompatible plugin package" }
        val previous = selections.readAll().selections[identity.coordinate]
        selections.write(
            PluginSelection(
                coordinate = identity.coordinate,
                selected = identity,
                lastKnownGood = previous?.lastKnownGood,
                source = source,
            ),
        )
    }

    fun rollbackToLastKnownGood(coordinate: PluginCoordinate): InstalledPluginPackage = mutateState {
        val current = requireNotNull(selections.readAll().selections[coordinate]) {
            "plugin has no selection state"
        }
        val identity = requireNotNull(current.lastKnownGood) { "plugin has no last-known-good identity" }
        val installed = requireNotNull(scanner.scan().find(identity)) {
            "last-known-good payload is missing or invalid"
        }
        require(compatibility.accepts(installed.admitted)) { "last-known-good payload is incompatible" }
        selections.write(current.copy(selected = identity))
        installed
    }

    fun unselect(coordinate: PluginCoordinate) = mutateState {
        val previous = selections.readAll().selections[coordinate]
        if (previous != null) selections.write(previous.copy(selected = null))
        selections.disablePlugin(coordinate)
    }

    fun requestUninstall(identity: PluginPackageIdentity): Boolean = mutateState {
        val directory = installationDirectory(identity)
        val validOccupant = scanner.scan().packages.singleOrNull { it.directory == directory }
        require(validOccupant == null || validOccupant.identity == identity) {
            "installed directory is occupied by a different exact package identity"
        }
        retention.requestDeletion(directory, identity)
    }

    internal fun putActivation(
        record: PluginActivationRecord,
        expectedRevision: Long? = null,
    ): ActivationMutationResult = mutateState {
        val current = try {
            activations.readVersioned(record.hostDomainId)
        } catch (error: Exception) {
            return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.CORRUPT_AUTHORITY,
                error.message ?: "activation authority is corrupt",
                null,
            )
        }
        if (expectedRevision != null && expectedRevision != (current?.revision ?: 0L)) {
            return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.REVISION_CONFLICT,
                "expected activation revision $expectedRevision but found ${current?.revision ?: 0L}",
                current?.revision,
            )
        }
        try {
            record.bindingPlan()
        } catch (error: IllegalArgumentException) {
            return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.BINDING_CONFLICT,
                error.message ?: "activation binding plan is invalid",
                current?.revision,
            )
        }
        val management = when (val state = selections.readFeatureManagementDiagnostic()) {
            is FeatureManagementDiagnostic.Valid -> state.state
            FeatureManagementDiagnostic.Missing -> FeatureManagementState()
            is FeatureManagementDiagnostic.Corrupt -> return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.CORRUPT_AUTHORITY, state.reason, current?.revision)
        }
        val installed = standardFeatureInstallations(distributions.inventory())
        for (identity in record.domainEnabledInstallations) {
            if (identity !in installed) return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.MISSING_INSTALLATION, "missing exact Feature installation $identity", current?.revision)
            if (identity in management.withdrawn || identity !in management.enabled) return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.GLOBALLY_DISABLED, "Feature is disabled or withdrawn: $identity", current?.revision)
        }
        val bindingIndex = try {
            CatalogBindingIndex(installed.filterKeys { it in record.domainEnabledInstallations })
        } catch (error: IllegalArgumentException) {
            return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.INVALID_INSTALLATION, error.message ?: "invalid declaration catalog", current?.revision)
        } catch (error: IllegalStateException) {
            return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.INVALID_INSTALLATION, error.message ?: "uninterpretable declaration catalog", current?.revision)
        }
        val available = bindingIndex.available
        val referenced = buildList {
            add(record.attack)
            record.operationSelections.forEach { selection ->
                add(selection.caller)
                add(selection.implementation)
            }
            record.extensionSelections.forEach { selection ->
                add(selection.caller)
                addAll(selection.contributions)
            }
        }
        val missing = referenced.firstOrNull { it !in available }
        if (missing != null || record.attack.extensionPointId != ATTACK_POINT) {
            return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.MISSING_CONTRIBUTION,
                missing?.let { "missing exact contribution $it" } ?: "selected Attack is not an Attack contribution",
                current?.revision,
            )
        }
        val extensionConflict = record.extensionSelections.firstOrNull { !bindingIndex.accepts(it) }
        if (extensionConflict != null) {
            return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.BINDING_CONFLICT,
                "invalid extension binding ${extensionConflict.extensionPointId}",
                current?.revision,
            )
        }
        val operationConflict = record.operationSelections.firstOrNull { !bindingIndex.accepts(it) }
        if (operationConflict != null) {
            return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.BINDING_CONFLICT,
                "invalid operation binding ${operationConflict.contractId}",
                current?.revision,
            )
        }
        if (!bindingIndex.isAttack(record.attack)) {
            return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.BINDING_CONFLICT,
                "selected publication is not an Attack contribution",
                current?.revision,
            )
        }
        val stored = activations.write(record, current?.revision ?: 0L)
        ActivationMutationResult.Applied(stored.record, stored.revision)
    }

    internal fun deleteActivation(
        hostDomainId: String,
        expectedRevision: Long? = null,
    ): ActivationDeletionResult = mutateState {
        val current = try {
            activations.readVersioned(hostDomainId)
        } catch (error: Exception) {
            return@mutateState ActivationDeletionResult(false, null, null, error.message)
        } ?: return@mutateState ActivationDeletionResult(false, null, null, "activation does not exist")
        if (expectedRevision != null && current.revision != expectedRevision) {
            return@mutateState ActivationDeletionResult(
                false,
                current.record,
                current.revision,
                "expected activation revision $expectedRevision but found ${current.revision}",
            )
        }
        activations.delete(hostDomainId, current.revision)
        ActivationDeletionResult(true, current.record, current.revision)
    }

    fun buildPluginSet(): PluginSetBuildResult = mutateState {
        val attempt = startup.beginStartup()
        try {
            val cleanupFailures = recoverInstallationTransactions() + installer.recoverTransactions()
            val result = PluginSetResolver(compatibility, retention).build(
                inventory = scanner.scan(),
                selections = selections.readAll(),
                disabled = disabled.read(),
                forceMinimalHostReason = listOfNotNull(
                    if (attempt.previousCrashed) "previous Host startup did not reach ready" else null,
                    cleanupFailures.takeIf { it.isNotEmpty() }?.joinToString("; "),
                ).takeIf { it.isNotEmpty() }?.joinToString("; "),
            )
            synchronized(startupAttempts) { startupAttempts[result.pluginSet] = attempt.id }
            if (attempt.previousCrashed || result.minimalHostReason != null) {
                // A completed fail-safe/minimal build consumes this attempt. A crash during it
                // still leaves its marker behind for the next process to observe.
                synchronized(startupAttempts) { startupAttempts.remove(result.pluginSet) }
                startup.finishAttempt(attempt.id)
            }
            result
        } catch (failure: Throwable) {
            startup.finishAttempt(attempt.id)
            throw failure
        }
    }

    internal fun buildRuntime(
        hostDomainId: String,
        prepare: (StandardPreparationInput) -> PluginRuntimeSet,
    ): PluginRuntimeSet {
        // Recover durable Host facts before any new plugin object can observe its data services.
        recoverDataMigrations()
        val input = captureStandardPreparation(hostDomainId)
        val runtime = prepare(input)
        try {
            require(runtime.input === input) { "Runtime was not built from the captured Host input" }
            return runtime
        } catch (failure: Throwable) {
            runCatching(runtime::close).onFailure(failure::addSuppressed)
            throw failure
        }
    }

    /** Resolves a package declaration against one exact Feature, then reuses the ordinary factory graph. */
    internal suspend fun migrateResources(
        target: InstalledFeatureIdentity,
        migrationId: String,
        prepare: (StandardPreparationInput) -> PluginRuntimeSet,
    ): PluginMigrationResult {
        val capture = mutateState {
            val distribution = requireInstalledFeature(target)
            val management = when (val diagnostic = selections.readFeatureManagementDiagnostic()) {
                FeatureManagementDiagnostic.Missing -> FeatureManagementState()
                is FeatureManagementDiagnostic.Valid -> diagnostic.state
                is FeatureManagementDiagnostic.Corrupt -> error(diagnostic.reason)
            }
            require(target !in management.withdrawn) { "Migration target is withdrawn" }
            val bundles = distribution.declarationCatalog.single { it.featureId == target.featureId.toString() }.bundles
            val facts = bundles.map { it to (it.state as? DeclarationCatalogState.Available
                ?: error("Migration target has an unreadable declaration catalog: ${it.bundleId}")) }
            val (migrationBundle, migration) = facts.flatMap { (bundle, state) ->
                state.data.resourceMigrations.filter { it.id == migrationId }.map { bundle to it }
            }.singleOrNull() ?: error("Missing or ambiguous migration: $migrationId")
            val (codecBundle, codec) = facts.flatMap { (bundle, state) ->
                state.data.canonicalCodecs.filter { it.contract == migration.targetContract }.map { bundle to it }
            }.singleOrNull() ?: error("Missing or ambiguous canonical target codec: ${migration.targetContract}")
            fun publication(bundle: org.lsposed.lsprivilege.plugin.host.distribution.BundleDeclarationCatalog, id: String): StandardPublicationRef {
                val declaration = (bundle.state as DeclarationCatalogState.Available).declarations.single {
                    it.id == id && it.publication != null
                }
                return StandardPublicationRef(target, standardId(bundle.bundleId), bundle.bundle.sha256,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            }
            val implementation = publication(migrationBundle, migration.implementation)
            val canonical = publication(codecBundle, codec.contribution)
            val identity = org.lsposed.lsprivilege.plugin.host.distribution.sha256(listOf(target.archiveSha256, target.featureId, migrationBundle.bundle.sha256,
                migration.id, migration.scope, migration.from, migration.to).joinToString("|").toByteArray())
            // A Feature explicitly supplies its bundles. Missing external class/dependency facts fail in the original preparation path.
            val input = standardPreparation(StoredStandardDomain(StandardDomainRecord("migration-$identity",
                org.lsposed.lsprivilege.plugin.api.ExecutionDomain.APP_UID, setOf(target), implementation), 0), management, requireEnabled = false)
            Triple(input, migration, canonical)
        }
        val (input, declaration, canonical) = capture
        val runtime = prepare(input)
        try {
            require(runtime.input === input) { "Migration runtime differs from its captured input" }
            val implementation = runtime.plan.caller.exactReference
            val codec = runtime.plan.providers.single { it.publication == canonical }.exactReference
            val descriptor = org.lsposed.lsprivilege.plugin.api.PluginMigrationDescriptor(
                org.lsposed.lsprivilege.plugin.api.PluginCoordinate(target.featureId.groupId, target.featureId.artifactId),
                org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.RESOURCE, declaration.scope,
                declaration.from, declaration.to, input.domain.record.hostDomainId, implementation,
                org.lsposed.lsprivilege.plugin.api.ResourceContractId(declaration.sourceContract),
                org.lsposed.lsprivilege.plugin.api.ResourceContractId(declaration.targetContract),
            )
            val library = FileResourceLibrary(root.resolve("plugin-resources").resolve(descriptor.owner.groupId)
                .resolve(descriptor.owner.pluginId), descriptor.owner)
            val authority = SelectionBoundMigrationAuthority(library.migrationAuthority(descriptor)) {
                // Called under the coordinator's Manager lock, immediately before Freeze/Commit.
                val current = selections.readFeatureManagementDiagnostic()
                val management = when (current) {
                    FeatureManagementDiagnostic.Missing -> FeatureManagementState()
                    is FeatureManagementDiagnostic.Valid -> current.state
                    is FeatureManagementDiagnostic.Corrupt -> return@SelectionBoundMigrationAuthority false
                }
                val installed = standardFeatureInstallations(distributions.inventory())
                input.features.all { feature -> feature.installation in installed && feature.installation !in management.withdrawn } &&
                    management == input.management
            }
            val coordinator = PluginMigrationCoordinator(migrationRoot(descriptor), authority,
                runtime.migrationRuntimeFactory(codec), transactionRoot = root, targetCodec = codec)
            coordinator.recover()
            return coordinator.migrate(descriptor)
        } finally {
            runtime.close()
        }
    }

    internal suspend fun migrateSettings(
        target: InstalledFeatureIdentity,
        hostDomainId: String,
        migrationId: String,
        preferencesStoreFactory: (Path, kotlinx.coroutines.CoroutineScope) -> androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>,
        migrationTimeoutMillis: Long,
        prepare: (StandardPreparationInput) -> PluginRuntimeSet,
    ): PluginMigrationResult = migrateContextData(
        target, hostDomainId, migrationId,
        org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.SETTINGS,
        preferencesStoreFactory, migrationTimeoutMillis, prepare,
    )

    internal suspend fun migrateStorage(
        target: InstalledFeatureIdentity,
        hostDomainId: String,
        migrationId: String,
        preferencesStoreFactory: (Path, kotlinx.coroutines.CoroutineScope) -> androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>,
        migrationTimeoutMillis: Long,
        prepare: (StandardPreparationInput) -> PluginRuntimeSet,
    ): PluginMigrationResult = migrateContextData(
        target, hostDomainId, migrationId,
        org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.STORAGE,
        preferencesStoreFactory, migrationTimeoutMillis, prepare,
    )

    private suspend fun migrateContextData(
        target: InstalledFeatureIdentity,
        hostDomainId: String,
        migrationId: String,
        scopeKind: org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind,
        preferencesStoreFactory: (Path, kotlinx.coroutines.CoroutineScope) -> androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>,
        migrationTimeoutMillis: Long,
        prepare: (StandardPreparationInput) -> PluginRuntimeSet,
    ): PluginMigrationResult {
        require(scopeKind in setOf(
            org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.SETTINGS,
            org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.STORAGE,
        )) { "Context migration has an unsupported scope" }
        require(migrationTimeoutMillis > 0) { "settings migration timeout must be positive" }
        data class Captured(
            val input: StandardPreparationInput,
            val domain: StoredStandardDomain,
            val migrationBundle: org.lsposed.lsprivilege.plugin.host.distribution.BundleDeclarationCatalog,
            val declarationId: String,
            val from: Long,
            val to: Long,
            val implementation: StandardPublicationRef,
        )
        data class ContextMigrationDeclaration(
            val bundle: org.lsposed.lsprivilege.plugin.host.distribution.BundleDeclarationCatalog,
            val id: String,
            val from: Long,
            val to: Long,
            val implementation: String,
        )
        val capture = mutateState {
            val distribution = requireInstalledFeature(target)
            val domain = when (val state = activations.readStandard(hostDomainId)) {
                StandardDomainDiagnostic.Missing -> throw StandardPreparationException(
                    StandardPreparationFailureCode.DOMAIN_MISSING, "standard domain is missing: $hostDomainId")
                is StandardDomainDiagnostic.Corrupt -> throw StandardPreparationException(
                    StandardPreparationFailureCode.CORRUPT_DOMAIN, state.reason)
                is StandardDomainDiagnostic.Valid -> state.stored
            }
            val management = when (val diagnostic = selections.readFeatureManagementDiagnostic()) {
                FeatureManagementDiagnostic.Missing -> FeatureManagementState()
                is FeatureManagementDiagnostic.Valid -> diagnostic.state
                is FeatureManagementDiagnostic.Corrupt -> error(diagnostic.reason)
            }
            require(target !in management.withdrawn) { "Migration target is withdrawn" }
            val bundles = distribution.declarationCatalog.single { it.featureId == target.featureId.toString() }.bundles
            val availableBundles = bundles.map { bundle ->
                bundle to (bundle.state as? DeclarationCatalogState.Available
                    ?: error("Migration target has an unreadable declaration catalog: ${bundle.bundleId}"))
            }
            val resolved = when (scopeKind) {
                org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.SETTINGS -> availableBundles.flatMap { (bundle, state) ->
                    state.data.settingsMigrations.filter { it.id == migrationId }
                        .map { ContextMigrationDeclaration(bundle, it.id, it.from, it.to, it.implementation) }
                }
                org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.STORAGE -> availableBundles.flatMap { (bundle, state) ->
                    state.data.storageMigrations.filter { it.id == migrationId }
                        .map { ContextMigrationDeclaration(bundle, it.id, it.from, it.to, it.implementation) }
                }
                else -> error("Context migration has an unsupported scope")
            }.singleOrNull() ?: error("Missing or ambiguous $scopeKind migration: $migrationId")
            val migrationBundle = resolved.bundle
            val declarationId = resolved.id
            val fromVersion = resolved.from
            val toVersion = resolved.to
            val implementationId = resolved.implementation
            val publication = (migrationBundle.state as DeclarationCatalogState.Available).declarations.single {
                it.id == implementationId && it.publication != null
            }
            val implementation = StandardPublicationRef(
                target,
                standardId(migrationBundle.bundleId),
                migrationBundle.bundle.sha256,
                publication.kind,
                publication.id,
                requireNotNull(publication.publication).publicationId,
            )
            val migrationDomain = StoredStandardDomain(
                StandardDomainRecord(hostDomainId, domain.record.executionDomain, setOf(target), implementation),
                domain.revision,
            )
            val input = standardPreparation(migrationDomain, management, requireEnabled = false)
            require(target in input.eligibleFeatures) { "Migration target is unavailable in the selected Host domain" }
            Captured(input, domain, migrationBundle, declarationId, fromVersion, toVersion, implementation)
        }
        val runtime = prepare(capture.input)
        try {
            require(runtime.input === capture.input) { "Migration runtime differs from its captured Host domain" }
            val implementation = runtime.plan.caller.exactReference
            val scopeId = PluginDataDomainPaths.scopeId(hostDomainId, runtime.plan.caller.moduleIdentity)
            val identity = org.lsposed.lsprivilege.plugin.host.distribution.sha256(listOf(
                target.archiveSha256,
                target.featureId,
                capture.migrationBundle.bundle.sha256,
                PluginDataDomainPaths.domainHash(hostDomainId),
                scopeKind.name,
                capture.declarationId,
                capture.from,
                capture.to,
                capture.implementation.publicationId,
            ).joinToString("|").toByteArray())
            val descriptor = org.lsposed.lsprivilege.plugin.api.PluginMigrationDescriptor(
                org.lsposed.lsprivilege.plugin.api.PluginCoordinate(target.featureId.groupId, target.featureId.artifactId),
                scopeKind,
                scopeId,
                capture.from,
                capture.to,
                identity,
                implementation,
            )
            val available = {
                val current = selections.readFeatureManagementDiagnostic()
                val currentManagement = when (current) {
                    FeatureManagementDiagnostic.Missing -> FeatureManagementState()
                    is FeatureManagementDiagnostic.Valid -> current.state
                    is FeatureManagementDiagnostic.Corrupt -> null
                }
                val currentDomain = (activations.readStandard(hostDomainId) as? StandardDomainDiagnostic.Valid)?.stored
                val installed = standardFeatureInstallations(distributions.inventory())
                currentManagement != null && currentManagement == capture.input.management &&
                    currentDomain != null && currentDomain.revision == capture.domain.revision &&
                    currentDomain.record.run {
                        val expected = capture.domain.record
                        hostDomainId == expected.hostDomainId && executionDomain == expected.executionDomain &&
                            visibleFeatures == expected.visibleFeatures && caller == expected.caller &&
                            configurations == expected.configurations && selections == expected.selections
                    } &&
                    target !in currentManagement.withdrawn &&
                    capture.input.features.all { feature -> feature.installation in installed && feature.installation !in currentManagement.withdrawn }
            }
            val contextRoot = root.resolve("plugin-context")
            val authority: PluginMigrationAuthority = when (scopeKind) {
                org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.SETTINGS -> SettingsDataMigrationAuthority(
                    PluginDataDomainPaths.settingsDirectory(contextRoot, scopeId), descriptor,
                    preferencesStoreFactory, migrationTimeoutMillis,
                )
                org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.STORAGE -> StorageDataMigrationAuthority(
                    PluginDataDomainPaths.storageRoot(contextRoot, scopeId), descriptor.owner,
                    PluginDataDomainPaths.storageModuleScope(scopeId), implementation.module.contentSha256, descriptor,
                    expectedScopeId = scopeId,
                )
                else -> error("Context migration has an unsupported scope")
            }
            val selectedAuthority = SelectionBoundMigrationAuthority(authority, available)
            val coordinator = PluginMigrationCoordinator(
                migrationRoot(descriptor), selectedAuthority,
                runtime.migrationRuntimeFactory(), transactionRoot = root,
                prepareTimeoutMillis = migrationTimeoutMillis,
            )
            coordinator.recover()
            return coordinator.migrate(descriptor)
        } finally {
            runtime.close()
        }
    }

    internal fun recoverDataMigrations() = PluginStoreTransactionLock.withLock(root) {
        val migrationBase = root.resolve("plugin-state/plugin-migrations")
        pendingMigrationRecoveryScopes(migrationBase).forEach { scope ->
            val authority: PluginMigrationRecoveryAuthority =
                when (scope.scopeKind) {
                    org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.RESOURCE ->
                        FileResourceLibrary(
                            root.resolve("plugin-resources")
                                .resolve(scope.owner.groupId)
                                .resolve(scope.owner.pluginId),
                            scope.owner,
                        ).migrationRecoveryAuthority()
                    org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.SETTINGS ->
                        SettingsDataMigrationRecoveryAuthority(
                            PluginDataDomainPaths.settingsDirectory(root.resolve("plugin-context"), scope.scopeId),
                        )
                    org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind.STORAGE ->
                        StorageDataMigrationRecoveryAuthority(
                            PluginDataDomainPaths.storageRoot(root.resolve("plugin-context"), scope.scopeId),
                            scope.owner,
                            PluginDataDomainPaths.storageModuleScope(scope.scopeId),
                            scope.selectionIdentity,
                        )
                }
            PluginMigrationCoordinator(
                migrationRoot(scope.owner, scope.scopeKind, scope.scopeId),
                authority,
                transactionRoot = root,
            ).recover()
        }
        recoverMigrationObjectStores()
    }

    private fun recoverMigrationObjectStores() {
        val contextDomains = root.resolve("plugin-context/domains")
        if (Files.exists(contextDomains)) {
            Files.walk(contextDomains).use { paths ->
                paths.filter { path -> path.fileName.toString() == "data-migration-objects" }
                    .sorted()
                    .forEach { objectStore ->
                        require(Files.isDirectory(objectStore) && !Files.isSymbolicLink(objectStore)) {
                            "settings migration object store is not a real directory"
                        }
                        val relative = contextDomains.relativize(objectStore)
                        if (relative.nameCount != 5 || relative.getName(1).toString() != "standard") return@forEach
                        val recovery = SettingsDataMigrationRecoveryAuthority(requireNotNull(objectStore.parent))
                        check(recovery.recoverOutputs(emptySet()).failures.isEmpty()) {
                            "settings migration object recovery failed"
                        }
                    }
            }
        }

        if (Files.exists(contextDomains)) {
            Files.walk(contextDomains).use { paths ->
                paths.filter { path -> path.fileName.toString() == "migration-objects" }
                    .sorted()
                    .forEach { objectStore ->
                        require(Files.isDirectory(objectStore) && !Files.isSymbolicLink(objectStore)) {
                            "storage migration object store is not a real directory"
                        }
                        val relative = contextDomains.relativize(objectStore)
                        if (relative.nameCount != 7 || relative.getName(1).toString() != "storage" ||
                            relative.getName(2).toString() != "authorities") return@forEach
                        val recovery = StorageDataMigrationRecoveryAuthority(
                            contextDomains.resolve(relative.getName(0)).resolve("storage"),
                            PluginCoordinate(relative.getName(3).toString(), relative.getName(4).toString()),
                            relative.getName(5).toString(),
                            "recovery",
                        )
                        check(recovery.recoverOutputs(emptySet()).failures.isEmpty()) {
                            "storage migration object recovery failed"
                        }
                    }
            }
        }

        val resourcesRoot = root.resolve("plugin-resources")
        if (Files.exists(resourcesRoot)) {
            Files.list(resourcesRoot).use { groups ->
                groups.filter { Files.isDirectory(it) && !Files.isSymbolicLink(it) }.sorted().forEach { group ->
                    Files.list(group).use { plugins ->
                        plugins.filter { Files.isDirectory(it) && !Files.isSymbolicLink(it) }.sorted().forEach { plugin ->
                            if (Files.exists(plugin.resolve("catalog/resources.db"))) {
                                FileResourceLibrary(
                                    plugin,
                                    PluginCoordinate(group.fileName.toString(), plugin.fileName.toString()),
                                ).migrationRecoveryAuthority().recoverOutputs(emptySet()).also { recovery ->
                                    check(recovery.failures.isEmpty()) { "resource migration object recovery failed" }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun migrationRoot(descriptor: PluginMigrationDescriptor): Path =
        migrationRoot(descriptor.owner, descriptor.scopeKind, descriptor.scopeId)

    private fun migrationRoot(
        owner: PluginCoordinate,
        scopeKind: org.lsposed.lsprivilege.plugin.api.PluginMigrationScopeKind,
        scopeId: String,
    ): Path =
        root.resolve("plugin-state").resolve("plugin-migrations")
            .resolve(owner.groupId)
            .resolve(owner.pluginId)
            .resolve(scopeKind.name.lowercase())
            .resolve(migrationScopeDirectory(scopeId))

    fun markReady(pluginSet: PluginSet) = mutateState {
        val snapshot = selections.readAll()
        pluginSet.plugins.forEach { loaded ->
            val current = snapshot.selections[loaded.installed.identity.coordinate] ?: return@forEach
            if (current.selected == loaded.installed.identity) {
                selections.write(current.copy(lastKnownGood = current.selected))
            }
        }
        synchronized(startupAttempts) { startupAttempts.remove(pluginSet) }
        startup.markReady()
    }

    /** Call after the failed startup's owned runtime resources have been closed. */
    internal fun markStartupFailed(pluginSet: PluginSet) = finishStartupAttempt(pluginSet)

    fun inventory(): InstalledInventory = scanner.scan()

    fun selectionSnapshot(): SelectionSnapshot = selections.readAll()

    fun disabledSnapshot(): DisabledPluginsSnapshot = disabled.read()

    internal fun refreshManagement(): PluginManagementSnapshot = managementSnapshot()

    internal fun managementSnapshot(): PluginManagementSnapshot = PluginStoreTransactionLock.withLock(root) {
        val catalog = registry.refresh()
        afterRegistryRefreshForTest?.invoke()
        val admittedInventory = scanner.scan()
        val admittedByIdentity = admittedInventory.packages.associateBy(InstalledPluginPackage::identity)
        val invalidByDirectory = admittedInventory.invalid.associateBy {
            root.resolve("plugins").relativize(it.directory).joinToString("/")
        }
        val selection = selections.readDiagnostic()
        val knownValid = catalog.valid.associateBy(PluginCatalogRecord.Valid::identity)
        val invalidDirectories = catalog.invalid.mapTo(hashSetOf(), PluginCatalogRecord.Invalid::relativeDirectory)
        val enabled = when (val state = selection.globalEnable) {
            is GlobalEnableDiagnostic.Valid -> state.installations
            GlobalEnableDiagnostic.Missing -> if (selection.hasSelectionEntries) null else emptySet()
            is GlobalEnableDiagnostic.Corrupt -> null
        }
        val installations = catalog.valid.map { installed ->
            PluginInstallationManagementRecord(
                identity = installed.identity,
                relativeDirectory = installed.relativeDirectory,
                hostCompatible = compatibility.accepts(installed.manifest),
                globallyEnabled = enabled?.let { installed.identity in it },
                selected = selection.selections.values.any { it.selected == installed.identity },
                lastKnownGood = selection.selections.values.any { it.lastKnownGood == installed.identity },
                provenance = provenance.read(installed.identity),
            )
        }
        val selectionStates = selection.selections.values.map { selected ->
            PluginSelectionManagementRecord(
                coordinate = selected.coordinate,
                selected = selected.selected,
                selectedAvailability = selected.selected?.let { identity ->
                    referenceAvailability(identity, knownValid, invalidDirectories, admittedByIdentity)
                },
                lastKnownGood = selected.lastKnownGood,
                lastKnownGoodAvailability = selected.lastKnownGood?.let { identity ->
                    referenceAvailability(identity, knownValid, invalidDirectories, admittedByIdentity)
                },
                source = selected.source,
            )
        }
        val standardInstallations = standardFeatureInstallations(distributions.inventory())
        val featureManagement = selections.readFeatureManagementDiagnostic()
        val activationRecords = activations.readDiagnostics().map { diagnostic ->
            reconcileActivation(diagnostic, standardInstallations, featureManagement)
        }
        PluginManagementSnapshot(
            registry = catalog,
            selections = selection,
            installations = installations,
            selectionStates = selectionStates,
            activations = activationRecords,
            pendingDeletions = retention.pendingDeletions(),
            actions = actionDescriptors(standardInstallations, featureManagement),
            shortcuts = shortcuts.readAll(),
            repositories = repositoryCoordinator.managementRecords(),
            updateCandidates = updateCandidates(),
            updatePolicy = updatePolicies.read(),
            updateDecisions = repositoryAudit.readDecisions(),
            repositoryAudit = updatePolicies.readAuditFacts(),
            downloads = repositoryDownloads.snapshots(),
            standardDistributions = distributions.inventory(),
            standardFeatureManagement = selections.readFeatureManagementDiagnostic(),
        )
    }

    private fun updateCandidates(): List<PluginUpdateCandidate> = repositoryCoordinator.managementRecords().flatMap { repository ->
        val catalog = repository.catalog ?: return@flatMap emptyList()
        catalog.entries.map { entry ->
            val resolution = currentFeatureResolution(entry.identity)
            val current = resolution.installations.singleOrNull()
            val kind = when {
                resolution.diagnostic != null -> PluginUpdateCandidateKind.STATE_INVALID
                resolution.installations.size > 1 -> PluginUpdateCandidateKind.AMBIGUOUS_CURRENT
                current == entry.identity.installation -> PluginUpdateCandidateKind.INSTALLED
                current == null -> PluginUpdateCandidateKind.NOT_INSTALLED
                ComparableVersion(entry.identity.featureId.version) < ComparableVersion(current.featureId.version) -> PluginUpdateCandidateKind.DOWNGRADE
                else -> PluginUpdateCandidateKind.UPDATE
            }
            PluginUpdateCandidate(repository.repositoryId, catalog.generation, entry, current, kind, resolution.diagnostic)
        }
    }.sortedWith(compareBy<PluginUpdateCandidate> { it.repositoryId }.thenBy { it.entry.identity.featureId.toString() }
        .thenBy { it.entry.identity.archiveSha256 })

    private data class CurrentFeatureResolution(val installations: List<InstalledFeatureIdentity>, val diagnostic: String? = null)

    private fun currentFeatureResolution(candidate: RepositoryFeatureIdentity): CurrentFeatureResolution {
        val diagnostic = selections.readFeatureManagementDiagnostic()
        if (diagnostic is FeatureManagementDiagnostic.Corrupt) return CurrentFeatureResolution(emptyList(),
            "Feature management state is corrupt: ${diagnostic.reason}")
        val state = (diagnostic as? FeatureManagementDiagnostic.Valid)?.state ?: FeatureManagementState()
        val installed = distributions.inventory().flatMap { distribution -> distribution.features.map { feature ->
            InstalledFeatureIdentity(distribution.archiveSha256, feature.id)
        } }.filter { sameFeatureFamily(it.featureId, candidate.featureId) && it !in state.withdrawn }.distinct()
        return CurrentFeatureResolution(installed)
    }

    internal fun resolveAction(reference: PluginActionReference): PluginActionDescriptor? =
        managementSnapshot().actions.singleOrNull { descriptor ->
            descriptor.actionId == reference.actionId &&
                descriptor.exactOwner == reference.exactOwner &&
                descriptor.kind == reference.kind &&
                descriptor.dispatchKey == reference.dispatchKey
        }

    internal fun putShortcut(record: PluginShortcutRecord): ResolvedPluginShortcut = mutateState {
        val descriptor = resolveAction(record.action)
            ?: return@mutateState ResolvedPluginShortcut(record, null, "missing exact action target")
        if (descriptor.unavailableReason != null) {
            return@mutateState ResolvedPluginShortcut(record, descriptor, descriptor.unavailableReason)
        }
        shortcuts.write(record)
        ResolvedPluginShortcut(record, descriptor, null)
    }

    internal fun deleteShortcut(shortcutId: String): Boolean = mutateState { shortcuts.delete(shortcutId) }

    internal fun resolveShortcut(shortcutId: String): ResolvedPluginShortcut? =
        PluginStoreTransactionLock.withLock(root) {
            val record = shortcuts.readAll().singleOrNull { it.shortcutId == shortcutId } ?: return@withLock null
            val descriptor = resolveAction(record.action)
            ResolvedPluginShortcut(
                record = record,
                descriptor = descriptor,
                unavailableReason = if (descriptor == null) {
                    "missing exact action target"
                } else {
                    descriptor.unavailableReason
                },
            )
        }

    internal fun repair(command: PluginRepairCommand): PluginRepairResult = mutateState {
        when (command) {
            PluginRepairCommand.RebuildRegistry -> {
                val before = registry.refresh()
                val after = registry.rebuild()
                PluginRepairResult(
                    command,
                    changed = after.cacheCondition != PluginRegistryCacheCondition.REUSED,
                    before = registrySummary(before),
                    after = registrySummary(after),
                    reason = "Registry cache was rebuilt from installation directories",
                )
            }
            is PluginRepairCommand.ClearCorruptSelection -> {
                val before = selections.readDiagnostic()
                val target = before.corruptRecords.singleOrNull { it.relativePath == command.relativePath }
                    ?: return@mutateState PluginRepairResult(
                        command, false, "absent", "absent", "named corrupt selection record was not found",
                    )
                selections.deleteCorruptRecord(command.relativePath)
                val after = selections.readDiagnostic()
                PluginRepairResult(
                    command,
                    changed = after.corruptRecords.none { it.relativePath == command.relativePath },
                    before = target.diagnostic,
                    after = after.corruptRecords.singleOrNull { it.relativePath == command.relativePath }
                        ?.diagnostic ?: "absent",
                    reason = "only the named corrupt selection record was removed",
                )
            }
            is PluginRepairCommand.ClearDanglingSelection -> {
                val before = selections.readDiagnostic()
                val current = before.selections[command.coordinate]
                    ?: return@mutateState PluginRepairResult(
                        command, false, "absent", "absent", "named selection record was not found",
                    )
                val identity = when (command.field) {
                    SelectionReferenceField.SELECTED -> current.selected
                    SelectionReferenceField.LAST_KNOWN_GOOD -> current.lastKnownGood
                } ?: return@mutateState PluginRepairResult(
                    command, false, "null", "null", "named selection reference is already clear",
                )
                if (scanner.scan().find(identity) != null) {
                    return@mutateState PluginRepairResult(
                        command, false, identity.toString(), identity.toString(),
                        "named selection reference still resolves to a fully admitted installation",
                    )
                }
                val repaired = when (command.field) {
                    SelectionReferenceField.SELECTED -> current.copy(selected = null)
                    SelectionReferenceField.LAST_KNOWN_GOOD -> current.copy(lastKnownGood = null)
                }
                selections.writeRecordOnly(repaired)
                PluginRepairResult(
                    command, true, identity.toString(), "null",
                    "only the named dangling selection reference was cleared",
                )
            }
            is PluginRepairCommand.ClearActivation -> {
                val before = managementSnapshot().activations.singleOrNull { it.storageKey == command.storageKey }
                    ?: return@mutateState PluginRepairResult(
                        command, false, "absent", "absent", "named activation record was not found",
                    )
                if (before.health == ActivationHealth.VALID) {
                    return@mutateState PluginRepairResult(
                        command, false, before.health.name, before.health.name,
                        "valid activation requires deleteActivation with revision control",
                    )
                }
                val changed = activations.deleteStorageKey(command.storageKey)
                PluginRepairResult(
                    command,
                    changed,
                    before = "${before.health}:${before.diagnostic.orEmpty()}",
                    after = if (changed) "absent" else "unchanged",
                    reason = "only the named unhealthy activation record was removed",
                )
            }
            is PluginRepairCommand.ClearCorruptProvenance -> {
                when (val before = provenance.read(command.identity)) {
                    PluginProvenanceDiagnostic.Missing -> PluginRepairResult(
                        command, false, "missing", "missing", "named provenance record was not found",
                    )
                    is PluginProvenanceDiagnostic.Valid -> PluginRepairResult(
                        command,
                        false,
                        "valid:${before.record.archiveSha256}",
                        "valid:${before.record.archiveSha256}",
                        "valid provenance is not changed by a repair command",
                    )
                    is PluginProvenanceDiagnostic.Corrupt -> {
                        val changed = provenance.delete(command.identity)
                        PluginRepairResult(
                            command,
                            changed,
                            before = "corrupt:${before.reason}",
                            after = if (changed) "missing" else "unchanged",
                            reason = "only the named corrupt provenance record was removed",
                        )
                    }
                }
            }
        }
    }

    private fun referenceAvailability(
        identity: PluginPackageIdentity,
        valid: Map<PluginPackageIdentity, PluginCatalogRecord.Valid>,
        invalidDirectories: Set<String>,
        admitted: Map<PluginPackageIdentity, InstalledPluginPackage>,
    ): ExactReferenceAvailability = when {
        identity in admitted -> ExactReferenceAvailability.PRESENT
        identity in valid -> ExactReferenceAvailability.INVALID_INSTALLATION
        listOf(identity.coordinate.groupId, identity.coordinate.pluginId, identity.directoryName)
            .joinToString("/") in invalidDirectories -> ExactReferenceAvailability.INVALID_MANIFEST
        else -> ExactReferenceAvailability.MISSING
    }

    private fun reconcileActivation(
        diagnostic: ActivationStoreDiagnostic,
        installed: Map<InstalledFeatureIdentity, InstalledPluginDistribution>,
        management: FeatureManagementDiagnostic,
    ): PluginActivationManagementRecord {
        if (diagnostic is ActivationStoreDiagnostic.Corrupt) {
            return PluginActivationManagementRecord(
                storageKey = diagnostic.storageKey,
                hostDomainId = null,
                health = ActivationHealth.CORRUPT_RECORD,
                diagnostic = diagnostic.diagnostic,
            )
        }
        diagnostic as ActivationStoreDiagnostic.Valid
        val record = diagnostic.record
        val state = when (management) {
            is FeatureManagementDiagnostic.Valid -> management.state
            FeatureManagementDiagnostic.Missing -> return activationResult(diagnostic,
                ActivationHealth.GLOBAL_ENABLE_STATE_UNAVAILABLE, "Feature enable state is missing")
            is FeatureManagementDiagnostic.Corrupt -> return activationResult(diagnostic,
                ActivationHealth.GLOBAL_ENABLE_STATE_UNAVAILABLE, management.reason)
        }
        val missing = record.domainEnabledInstallations.firstOrNull { it !in installed }
        if (missing != null) return activationResult(diagnostic, ActivationHealth.MISSING_INSTALLATION, missing.toString())
        val disabled = record.domainEnabledInstallations.firstOrNull { it !in state.enabled || it in state.withdrawn }
        if (disabled != null) return activationResult(diagnostic, ActivationHealth.GLOBALLY_DISABLED, disabled.toString())
        val bindingIndex = try {
            CatalogBindingIndex(installed.filterKeys { it in record.domainEnabledInstallations })
        } catch (error: IllegalArgumentException) {
            return activationResult(diagnostic, ActivationHealth.INVALID_INSTALLATION, error.message)
        } catch (error: IllegalStateException) {
            return activationResult(diagnostic, ActivationHealth.INVALID_INSTALLATION, error.message)
        }
        val available = bindingIndex.available
        val referenced = buildList {
            add(record.attack)
            record.operationSelections.forEach { selection ->
                add(selection.caller)
                add(selection.implementation)
            }
            record.extensionSelections.forEach { selection ->
                add(selection.caller)
                addAll(selection.contributions)
            }
        }
        val missingContribution = referenced.firstOrNull { it !in available }
        if (missingContribution != null) {
            return activationResult(
                diagnostic,
                ActivationHealth.MISSING_CONTRIBUTION,
                missingContribution.toString(),
            )
        }

        val extensionConflict = record.extensionSelections.firstOrNull { !bindingIndex.accepts(it) }
        if (extensionConflict != null) {
            return activationResult(
                diagnostic,
                ActivationHealth.BINDING_CONFLICT,
                extensionConflict.extensionPointId,
            )
        }
        val operationConflict = record.operationSelections.firstOrNull { !bindingIndex.accepts(it) }
        if (operationConflict != null) {
            return activationResult(
                diagnostic,
                ActivationHealth.BINDING_CONFLICT,
                operationConflict.contractId,
            )
        }
        if (!bindingIndex.isAttack(record.attack)) {
            return activationResult(
                diagnostic,
                ActivationHealth.BINDING_CONFLICT,
                "selected publication is not an Attack contribution",
            )
        }
        return activationResult(diagnostic, ActivationHealth.VALID, null)
    }

    private fun activationResult(
        diagnostic: ActivationStoreDiagnostic.Valid,
        health: ActivationHealth,
        reason: String?,
    ) = PluginActivationManagementRecord(
        storageKey = diagnostic.storageKey,
        hostDomainId = diagnostic.record.hostDomainId,
        health = health,
        diagnostic = reason,
        record = diagnostic.record,
        revision = diagnostic.revision,
    )

    private fun actionDescriptors(
        installations: Map<InstalledFeatureIdentity, InstalledPluginDistribution>,
        management: FeatureManagementDiagnostic,
    ): List<PluginActionDescriptor> = installations.flatMap { (identity, installed) ->
        val state = (management as? FeatureManagementDiagnostic.Valid)?.state
        val unavailable = when {
            state == null -> "Feature enable state is unavailable"
            identity in state.withdrawn -> "exact Feature installation is withdrawn"
            identity !in state.enabled -> "exact Feature installation is disabled"
            else -> null
        }
        installed.declarationCatalog.single { it.featureId == identity.featureId.toString() }.bundles.flatMap { bundle ->
            val declarations = (bundle.state as? DeclarationCatalogState.Available)?.declarations.orEmpty()
            val module = org.lsposed.lsprivilege.plugin.api.ModuleIdentity(
                org.lsposed.lsprivilege.plugin.api.PluginIdentity(identity.featureId, identity.archiveSha256),
                standardId(bundle.bundleId), bundle.bundle.sha256)
            declarations.filter { it.publication != null }.flatMap { declaration ->
                val contractId = declaration.contract?.id ?: declaration.id
                val owner = ExactExtensionRef(module, contractId, declaration.id)
                when {
                    declaration.kind == "operation" || declaration.contract?.kind == "operation" ->
                        declaration.callables.map { callable ->
                            PluginActionDescriptor(stableActionId(owner, PluginActionKind.OPERATION, callable.signature),
                                owner, PluginActionKind.OPERATION, contractId, callable.signature,
                                callable.domains.mapTo(linkedSetOf(), ExecutionDomain::valueOf), unavailable)
                        }
                    declaration.contract?.kind == "extension-point" && contractId == ATTACK_POINT ->
                        listOf(PluginActionDescriptor(stableActionId(owner, PluginActionKind.ATTACK_RUN, null),
                            owner, PluginActionKind.ATTACK_RUN, null, null, emptySet(), unavailable))
                    else -> emptyList()
                }
            }
        }
    }.sortedBy(PluginActionDescriptor::actionId)

    private fun stableActionId(owner: ExactExtensionRef, kind: PluginActionKind, callable: String?): String =
        dataSha256(kotlinx.serialization.json.JsonArray(listOf(
            owner.module.plugin.feature.toString(), owner.module.plugin.archiveSha256,
            owner.module.artifact.toString(), owner.module.contentSha256,
            owner.extensionPointId, owner.extensionId, kind.name, callable.orEmpty(),
        ).map { kotlinx.serialization.json.JsonPrimitive(it) }).toString().encodeToByteArray())

    private fun registrySummary(snapshot: PluginRegistrySnapshot): String =
        "${snapshot.cacheCondition};valid=${snapshot.valid.size};invalid=${snapshot.invalid.size}"

    private fun installationDirectory(identity: PluginPackageIdentity): Path = root.resolve("plugins")
        .resolve(identity.coordinate.groupId)
        .resolve(identity.coordinate.pluginId)
        .resolve(identity.directoryName)

    private fun installFixedArchive(fixed: FixedPluginArchive): InstalledPluginPackage {
        fixed.requireValid()
        var transactionToken: String? = null
        var newProvenance: PluginProvenanceRecord? = null
        val result = try {
            installer.installDetailed(fixed.path) { candidate ->
                val record = PluginProvenanceRecord(
                    identity = candidate.identity,
                    source = fixed.source,
                    archiveLength = fixed.length,
                    archiveSha256 = fixed.sha256,
                    installedAtEpochMillis = System.currentTimeMillis(),
                )
                newProvenance = record
                transactionToken = installTransactions.begin(record)
            }
        } catch (error: Throwable) {
            transactionToken?.let(installTransactions::complete)
            throw error
        }
        if (!result.created) {
            when (val existing = provenance.read(result.installed.identity)) {
                is PluginProvenanceDiagnostic.Valid -> require(existing.record.archiveSha256 == fixed.sha256) {
                    "exact plugin identity is already installed from a different archive digest"
                }
                PluginProvenanceDiagnostic.Missing -> error(
                    "exact plugin identity has unknown provenance; idempotent archive digest cannot be proven",
                )
                is PluginProvenanceDiagnostic.Corrupt -> error(
                    "exact plugin identity has corrupt provenance; idempotent archive digest cannot be proven",
                )
            }
            return result.installed
        }
        val record = requireNotNull(newProvenance)
        val token = requireNotNull(transactionToken)
        try {
            provenance.write(record)
        } catch (error: Throwable) {
            var rollbackComplete = true
            runCatching { provenance.delete(record.identity) }.onFailure {
                rollbackComplete = false
                error.addSuppressed(it)
            }
            runCatching {
                val destination = installationDirectory(record.identity)
                if (Files.exists(destination)) deleteTree(destination)
            }.onFailure {
                rollbackComplete = false
                error.addSuppressed(it)
            }
            if (rollbackComplete) {
                runCatching { installTransactions.complete(token) }.onFailure(error::addSuppressed)
            }
            throw error
        }
        // Provenance is the durable commit marker. A leftover transaction record is safe:
        // startup recovery recognizes the exact committed record and only removes the ledger entry.
        try {
            installTransactions.complete(token)
        } catch (_: Throwable) {
            // The committed installation/provenance pair remains authoritative; recovery owns ledger cleanup.
        }
        return result.installed
    }

    private fun recoverInstallationTransactions(): List<String> {
        archiveStager.recoverAbandoned()
        return installTransactions.recover()
    }

    private fun finishStartupAttempt(pluginSet: PluginSet) {
        val attempt = synchronized(startupAttempts) { startupAttempts.remove(pluginSet) } ?: return
        mutateState { startup.finishAttempt(attempt) }
    }

    private fun <T> mutateState(block: () -> T): T = PluginStoreTransactionLock.withLock(root) {
        Files.createDirectories(root)
        FileChannel.open(stateLock, StandardOpenOption.CREATE, StandardOpenOption.WRITE).use { channel ->
            channel.lock().use { block() }
        }
    }
}

private class CatalogBindingIndex(
    installations: Map<InstalledFeatureIdentity, InstalledPluginDistribution>,
) {
    private data class Entry(val ref: ExactExtensionRef?, val declaration: StaticPluginDeclaration)
    private val entries = installations.flatMap { (identity, distribution) ->
        distribution.declarationCatalog.single { it.featureId == identity.featureId.toString() }.bundles.flatMap { bundle ->
            val state = bundle.state as? DeclarationCatalogState.Available
                ?: error("Uninterpretable declarations for ${bundle.bundleId}")
            val module = org.lsposed.lsprivilege.plugin.api.ModuleIdentity(
                org.lsposed.lsprivilege.plugin.api.PluginIdentity(identity.featureId, identity.archiveSha256),
                standardId(bundle.bundleId), bundle.bundle.sha256)
            state.declarations.map { declaration ->
                val point = declaration.contract?.id ?: declaration.id
                Entry(declaration.publication?.let { ExactExtensionRef(module, point, declaration.id) }, declaration)
            }
        }
    }
    init {
        val refs = entries.mapNotNull { it.ref }
        require(refs.distinct().size == refs.size) { "Ambiguous exact publication references" }
    }
    val available: Set<ExactExtensionRef> = entries.mapNotNull { it.ref }.toSet()
    private fun declaration(ref: ExactExtensionRef) = entries.singleOrNull { it.ref == ref }?.declaration

    fun accepts(selection: ExtensionBindingSelection): Boolean {
        if (declaration(selection.caller) == null) return false
        val points = entries.filter { it.declaration.kind == "extension-point" && it.declaration.id == selection.extensionPointId }
        if (points.isEmpty() || points.map { it.declaration.cardinality }.distinct().size != 1 ||
            points.mapNotNull { it.declaration.shape.value }.distinct().size > 1) return false
        val members = entries.filter { it.declaration.kind == "contribution" &&
            it.declaration.contract?.kind == "extension-point" && it.declaration.contract.id == selection.extensionPointId }
            .mapNotNull { it.ref }.toSet()
        if (!members.containsAll(selection.contributions)) return false
        return when (points.first().declaration.cardinality) {
            "SINGLE" -> selection.contributions.size == 1
            "MULTIPLE" -> selection.contributions.toSet() == members
            else -> false
        }
    }

    fun accepts(selection: OperationBindingSelection): Boolean {
        if (declaration(selection.caller) == null) return false
        val implementation = declaration(selection.implementation) ?: return false
        val implementationContract = implementation.contract
        if (!(implementation.kind == "operation" && implementation.id == selection.contractId) &&
            !(implementationContract?.kind == "operation" && implementationContract.id == selection.contractId)) return false
        val contracts = entries.filter { it.declaration.kind == "operation" && it.declaration.id == selection.contractId }
        if (contracts.isEmpty()) return false
        return (contracts.map { it.declaration.shape } + implementation.shape)
            .mapNotNull { it.value }.distinct().size <= 1
    }

    fun isAttack(attack: ExactExtensionRef): Boolean {
        val declaration = declaration(attack) ?: return false
        return declaration.kind == "contribution" && declaration.contract?.kind == "extension-point" &&
            declaration.contract.id == ATTACK_POINT
    }
}

private class PluginStartupRecovery(private val root: Path) {
    private val marker = root.resolve("startup-in-progress")

    data class Attempt(val id: String, val previousCrashed: Boolean)

    fun beginStartup(): Attempt {
        val previousCrashed = Files.exists(marker)
        val id = UUID.randomUUID().toString()
        atomicWrite(marker, id.toByteArray(Charsets.UTF_8))
        return Attempt(id, previousCrashed)
    }

    fun finishAttempt(id: String) {
        if (!Files.exists(marker)) return
        if (marker.readUtf8Text() != id) return
        if (!Files.deleteIfExists(marker)) return
        FileChannel.open(root, StandardOpenOption.READ).use { it.force(true) }
    }

    fun markReady() {
        if (!Files.deleteIfExists(marker)) return
        FileChannel.open(root, StandardOpenOption.READ).use { it.force(true) }
    }
}
