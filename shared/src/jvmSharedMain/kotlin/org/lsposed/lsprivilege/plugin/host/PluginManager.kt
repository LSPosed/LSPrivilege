package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.PluginCoordinate
import org.lsposed.lsprivilege.plugin.host.PackageExtensionRef as ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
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
import org.lsposed.lsprivilege.plugin.host.distribution.DistributionReclamationResult
import org.lsposed.lsprivilege.plugin.host.distribution.DistributionReclamationStatus

private const val OPERATION_SURFACE_POINT = "lsprivilege.operationSurface"
private const val ATTACK_POINT = "lsprivilege.attack"
private const val DEFAULT_MAXIMUM_PLUGIN_ARCHIVE_LENGTH = 512L * 1024L * 1024L

internal class PluginManager(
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
        record.publicationConfigurations.keys.forEach { publication ->
            require(publication.installation in record.visibleFeatures) { "Configured publication is outside domain visibility" }
            standardCallerDeclaration(publication, installed)
        }
        record.caller?.let { caller ->
            if (caller.installation !in record.visibleFeatures) throw StandardPreparationException(StandardPreparationFailureCode.CALLER_INELIGIBLE,
                "caller is outside the domain visible Features")
            standardCallerDeclaration(caller, installed)
        }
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
        val caller = stored.record.caller ?: throw StandardPreparationException(StandardPreparationFailureCode.CALLER_NOT_SELECTED,
            "standard domain has no selected plugin caller")
        val installed = standardFeatureInstallations(distributions.inventory())
        val excluded = stored.record.visibleFeatures.mapNotNull { identity ->
            val reason = when {
                identity !in installed -> StandardFeatureExclusionReason.MISSING_INSTALLATION
                identity in management.withdrawn -> StandardFeatureExclusionReason.WITHDRAWN
                identity !in management.enabled -> StandardFeatureExclusionReason.NOT_GLOBALLY_ENABLED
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
        StandardPreparationInput(stored, management, features, eligible, excluded, declaration)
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
        return declarations.singleOrNull { it.kind == caller.kind && it.id == caller.declarationId && it.publication?.componentName == caller.componentName }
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

    /** Explicit original-material reclamation. Running preparations own independent verified copies. */
    internal fun reclaimWithdrawnDistributions(): List<DistributionReclamationResult> = mutateState {
        val state = selections.featureManagementForMutation()
        // Read the complete standard inventory before moving anything; corrupt input is never an empty set.
        val inventory = distributions.inventory()
        val results = arrayListOf<DistributionReclamationResult>()
        inventory.forEach { installed ->
            val members = installed.features.map { InstalledFeatureIdentity(installed.archiveSha256, it.id) }
            if (members.any { it !in state.withdrawn || it in state.enabled }) {
                results += DistributionReclamationResult(installed.archiveSha256,
                    installed.directory, DistributionReclamationStatus.RETAINED,
                    "Not every Feature in this archive is withdrawn")
            } else try {
                distributions.retire(installed)
            } catch (failure: Exception) {
                results += DistributionReclamationResult(installed.archiveSha256,
                    installed.directory, DistributionReclamationStatus.RETIRE_FAILED,
                    failure.message ?: failure::class.java.simpleName)
            }
        }
        results + distributions.reclaimPending()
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
        val selection = selections.readDiagnostic()
        val globallyEnabled = when (val global = selection.globalEnable) {
            is GlobalEnableDiagnostic.Valid -> global.installations
            GlobalEnableDiagnostic.Missing -> return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.CORRUPT_AUTHORITY,
                "global installation enable state is missing",
                current?.revision,
            )
            is GlobalEnableDiagnostic.Corrupt -> return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.CORRUPT_AUTHORITY,
                global.reason,
                current?.revision,
            )
        }
        val inventory = scanner.scan()
        val admitted = ArrayList<InstalledPluginPackage>(record.domainEnabledInstallations.size)
        for (identity in record.domainEnabledInstallations) {
            val installed = inventory.find(identity)
            if (installed == null) {
                val invalid = inventory.invalid.singleOrNull {
                    it.directory.toAbsolutePath().normalize() == installationDirectory(identity).toAbsolutePath().normalize()
                }
                return@mutateState ActivationMutationResult.Rejected(
                    if (invalid == null) PluginManagementFailureCode.MISSING_INSTALLATION
                    else PluginManagementFailureCode.INVALID_INSTALLATION,
                    invalid?.reason ?: "missing exact installation $identity",
                    current?.revision,
                )
            }
            if (!compatibility.accepts(installed.admitted)) {
                return@mutateState ActivationMutationResult.Rejected(
                    PluginManagementFailureCode.INCOMPATIBLE_INSTALLATION,
                    "incompatible exact installation $identity",
                    current?.revision,
                )
            }
            if (identity !in globallyEnabled) {
                return@mutateState ActivationMutationResult.Rejected(
                    PluginManagementFailureCode.GLOBALLY_DISABLED,
                    "globally disabled exact installation $identity",
                    current?.revision,
                )
            }
            admitted += installed
        }
        val available = admitted.flatMapTo(linkedSetOf()) { installed ->
            installed.admitted.manifest.modules.flatMap { module ->
                module.extensions.map { extension ->
                    ExactExtensionRef(
                        installed.identity.toPackageReferenceIdentity(),
                        module.id,
                        extension.point,
                        extension.id,
                    )
                }
            }
        }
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
        val bindingIndex = CatalogBindingIndex.fromAdmitted(admitted)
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
        if (!bindingIndex.attackSupports(record.attack, record.executionDomain)) {
            return@mutateState ActivationMutationResult.Rejected(
                PluginManagementFailureCode.BINDING_CONFLICT,
                "selected Attack does not support ${record.executionDomain}",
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
        val activationRecords = activations.readDiagnostics().map { diagnostic ->
            reconcileActivation(diagnostic, catalog, selection.globalEnable, admittedByIdentity, invalidByDirectory)
        }
        PluginManagementSnapshot(
            registry = catalog,
            selections = selection,
            installations = installations,
            selectionStates = selectionStates,
            activations = activationRecords,
            pendingDeletions = retention.pendingDeletions(),
            actions = actionDescriptors(admittedInventory.packages, enabled),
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
        catalog: PluginRegistrySnapshot,
        globalEnable: GlobalEnableDiagnostic,
        admittedByIdentity: Map<PluginPackageIdentity, InstalledPluginPackage>,
        invalidByDirectory: Map<String, InvalidInstalledPackage>,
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
        val byIdentity = catalog.valid.associateBy(PluginCatalogRecord.Valid::identity)
        val global = when (globalEnable) {
            is GlobalEnableDiagnostic.Valid -> globalEnable.installations
            GlobalEnableDiagnostic.Missing -> return activationResult(
                diagnostic,
                ActivationHealth.GLOBAL_ENABLE_STATE_UNAVAILABLE,
                "global installation enable state is missing",
            )
            is GlobalEnableDiagnostic.Corrupt -> return activationResult(
                diagnostic,
                ActivationHealth.GLOBAL_ENABLE_STATE_UNAVAILABLE,
                globalEnable.reason,
            )
        }
        val missing = record.domainEnabledInstallations.firstOrNull { it !in byIdentity }
        if (missing != null) {
            return activationResult(diagnostic, ActivationHealth.MISSING_INSTALLATION, missing.toString())
        }
        val invalid = record.domainEnabledInstallations.firstNotNullOfOrNull { identity ->
            if (identity in admittedByIdentity) null else {
                val relative = listOf(
                    identity.coordinate.groupId,
                    identity.coordinate.pluginId,
                    identity.directoryName,
                ).joinToString("/")
                invalidByDirectory[relative]?.let { identity to it.reason }
            }
        }
        if (invalid != null) {
            return activationResult(
                diagnostic,
                ActivationHealth.INVALID_INSTALLATION,
                "${invalid.first}: ${invalid.second}",
            )
        }
        val incompatible = record.domainEnabledInstallations.firstOrNull { identity ->
            !compatibility.accepts(byIdentity.getValue(identity).manifest)
        }
        if (incompatible != null) {
            return activationResult(diagnostic, ActivationHealth.INCOMPATIBLE_INSTALLATION, incompatible.toString())
        }
        val disabledIdentity = record.domainEnabledInstallations.firstOrNull { it !in global }
        if (disabledIdentity != null) {
            return activationResult(diagnostic, ActivationHealth.GLOBALLY_DISABLED, disabledIdentity.toString())
        }

        val available = buildSet {
            record.domainEnabledInstallations.forEach { identity ->
                val manifest = byIdentity.getValue(identity).manifest
                manifest.modules.forEach { module ->
                    module.extensions.forEach { extension ->
                        add(ExactExtensionRef(identity.toPackageReferenceIdentity(), module.id, extension.point, extension.id))
                    }
                }
            }
        }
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

        val bindingIndex = CatalogBindingIndex.fromAdmitted(
            record.domainEnabledInstallations.map(admittedByIdentity::getValue),
        )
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
        if (!bindingIndex.attackSupports(record.attack, record.executionDomain)) {
            return activationResult(
                diagnostic,
                ActivationHealth.BINDING_CONFLICT,
                "selected Attack does not support ${record.executionDomain}",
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
        packages: List<InstalledPluginPackage>,
        globallyEnabled: Set<PluginPackageIdentity>?,
    ): List<PluginActionDescriptor> = packages.flatMap { installed ->
        val manifest = installed.admitted.manifest
        val surfaceByContract = installed.admitted.operationSurfaces.associateBy { it.contractId }
        val unavailable = when {
            !compatibility.accepts(installed.admitted) -> "incompatible with this Host"
            globallyEnabled == null -> "global enable state is unavailable"
            installed.identity !in globallyEnabled -> "exact installation is globally disabled"
            else -> null
        }
        manifest.modules.flatMap { module ->
            module.extensions.flatMap { extension ->
                val owner = ExactExtensionRef(
                    installed.identity.toPackageReferenceIdentity(), module.id, extension.point, extension.id,
                )
                when {
                    extension.point == OPERATION_SURFACE_POINT -> {
                        val bean = extension.coreProperties as? OperationSurfaceBeanModel ?: return@flatMap emptyList()
                        val surface = surfaceByContract[bean.contractId] ?: return@flatMap emptyList()
                        surface.operations.map { operation ->
                            PluginActionDescriptor(
                                actionId = stableActionId(owner, PluginActionKind.OPERATION, operation.dispatchKey),
                                exactOwner = owner,
                                kind = PluginActionKind.OPERATION,
                                contractId = surface.contractId,
                                dispatchKey = operation.dispatchKey,
                                requiredDomains = operation.domains.mapTo(linkedSetOf()) {
                                    ExecutionDomain.valueOf(it.name)
                                },
                                unavailableReason = unavailable,
                            )
                        }
                    }
                    extension.point == ATTACK_POINT -> {
                        val contractId = extension.properties["operationContractId"]?.jsonPrimitive?.content
                            ?: return@flatMap emptyList()
                        val surface = surfaceByContract[contractId] ?: return@flatMap emptyList()
                        listOf(
                            PluginActionDescriptor(
                                actionId = stableActionId(owner, PluginActionKind.ATTACK_RUN, null),
                                exactOwner = owner,
                                kind = PluginActionKind.ATTACK_RUN,
                                contractId = contractId,
                                dispatchKey = null,
                                requiredDomains = surface.operations.flatMapTo(linkedSetOf()) { operation ->
                                    operation.domains.map { ExecutionDomain.valueOf(it.name) }
                                },
                                unavailableReason = unavailable,
                            ),
                        )
                    }
                    else -> emptyList()
                }
            }
        }
    }.sortedBy(PluginActionDescriptor::actionId)

    private fun stableActionId(
        owner: ExactExtensionRef,
        kind: PluginActionKind,
        dispatchKey: String?,
    ): String {
        val identity = owner.plugin.toPackageIdentity()
        return listOf(
            identity.coordinate.groupId,
            identity.coordinate.pluginId,
            identity.directoryName,
            owner.moduleId,
            owner.extensionPointId,
            owner.extensionId,
            kind.name,
            dispatchKey ?: "-",
        ).joinToString(":")
    }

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

private class CatalogBindingIndex private constructor(
    records: Collection<BindingCatalogPackage>,
    private val admittedPackages: Map<PluginPackageIdentity, InstalledPluginPackage>,
) {
    constructor(records: Collection<PluginCatalogRecord.Valid>) : this(
        records.map { BindingCatalogPackage(it.identity, it.manifest) },
        emptyMap(),
    )

    private val plugins = records.associateBy(BindingCatalogPackage::identity)
    private val modules = records.flatMap { record ->
        record.manifest.modules.map { module -> RuntimeModuleId(record.identity, module.id) to module }
    }.toMap()
    private val extensions = records.flatMap { record ->
        record.manifest.modules.flatMap { module ->
            module.extensions.map { extension ->
                CatalogExtension(record.identity, module, extension).let { it.ref to it }
            }
        }
    }.toMap()
    private val points = records.flatMap { record ->
        record.manifest.modules.flatMap { module ->
            module.extensionPoints.map { point -> CatalogPoint(record.identity, module, point) }
        }
    }.groupBy { it.model.id }

    fun accepts(selection: ExtensionBindingSelection): Boolean {
        val caller = extensions[selection.caller] ?: return false
        val visiblePoints = points[selection.extensionPointId].orEmpty().filter { point ->
            isVisible(caller.moduleId, point.moduleId)
        }
        if (visiblePoints.size != 1) return false
        if (selection.contributions.any { ref ->
                val contribution = extensions[ref] ?: return@any true
                contribution.model.point != selection.extensionPointId
            }) {
            return false
        }
        return when (visiblePoints.single().model.cardinality) {
            ExtensionPointCardinalityModel.ONE -> selection.contributions.size == 1
            ExtensionPointCardinalityModel.ZERO_OR_ONE -> selection.contributions.size <= 1
            ExtensionPointCardinalityModel.MANY -> true
        }
    }

    fun accepts(selection: OperationBindingSelection): Boolean {
        val caller = extensions[selection.caller] ?: return false
        val implementation = extensions[selection.implementation] ?: return false
        val operation = implementation.model.coreProperties as? OperationSurfaceBeanModel ?: return false
        if (implementation.model.point != OPERATION_SURFACE_POINT ||
            operation.contractId != selection.contractId ||
            !isVisible(caller.moduleId, implementation.moduleId)
        ) {
            return false
        }
        if (admittedPackages.isEmpty()) return true
        val selectedSurface = admittedPackages[implementation.identity]?.admitted?.operationSurfaces
            ?.singleOrNull { it.contractId == selection.contractId } ?: return false
        val shapes = admittedPackages.values.flatMap { installed ->
            installed.admitted.operationSurfaces.filter { it.contractId == selection.contractId }.map { it.shape }
        }.toSet()
        if (shapes.size != 1 || selectedSurface.shape !in shapes) return false
        val callerOperation = caller.model.coreProperties as? OperationSurfaceBeanModel ?: return true
        if (callerOperation.contractId != selection.contractId) return true
        val callerSurface = admittedPackages[caller.identity]?.admitted?.operationSurfaces
            ?.singleOrNull { it.contractId == selection.contractId } ?: return false
        return callerSurface.shape == selectedSurface.shape
    }

    fun attackSupports(attack: ExactExtensionRef, executionDomain: ExecutionDomain): Boolean {
        val contribution = extensions[attack] ?: return false
        if (contribution.model.point != ATTACK_POINT || admittedPackages.isEmpty()) return false
        val contractId = contribution.model.properties["operationContractId"]?.jsonPrimitive?.content ?: return false
        val surface = admittedPackages[contribution.identity]?.admitted?.operationSurfaces
            ?.singleOrNull { it.contractId == contractId } ?: return false
        return surface.operations.any { operation ->
            operation.domains.any { it.name == executionDomain.name }
        }
    }

    private fun isVisible(caller: RuntimeModuleId, owner: RuntimeModuleId): Boolean {
        if (caller == owner) return true
        val visited = linkedSetOf<RuntimeModuleId>()
        val pending = ArrayDeque<RuntimeModuleId>()
        pending += caller
        while (pending.isNotEmpty()) {
            val current = pending.removeFirst()
            if (!visited.add(current)) continue
            val module = modules[current] ?: return false
            module.dependencies.mapNotNull { dependency -> resolve(current.plugin, dependency) }.forEach { dependency ->
                if (dependency == owner) return true
                pending += dependency
            }
        }
        return false
    }

    private fun resolve(requester: PluginPackageIdentity, dependency: DependencyModel): RuntimeModuleId? {
        val maximum = dependency.version.maxVersionCode
        val candidates = plugins.values.asSequence()
            .filter { it.identity.coordinate == dependency.coordinate }
            .filter { it.identity.versionCode >= dependency.version.minVersionCode }
            .filter { maximum == null || it.identity.versionCode <= maximum }
            .mapNotNull { record ->
                val moduleId = dependency.moduleId ?: record.manifest.main.id
                RuntimeModuleId(record.identity, moduleId).takeIf(modules::containsKey)
            }
            .toList()
        return candidates.singleOrNull { it.plugin == requester } ?: candidates.singleOrNull()
    }

    private data class CatalogExtension(
        val identity: PluginPackageIdentity,
        val module: ModuleModel,
        val model: ExtensionModel,
    ) {
        val moduleId = RuntimeModuleId(identity, module.id)
        val ref = ExactExtensionRef(identity.toPackageReferenceIdentity(), module.id, model.point, model.id)
    }

    private data class CatalogPoint(
        val identity: PluginPackageIdentity,
        val module: ModuleModel,
        val model: ExtensionPointModel,
    ) {
        val moduleId = RuntimeModuleId(identity, module.id)
    }

    private data class BindingCatalogPackage(
        val identity: PluginPackageIdentity,
        val manifest: org.lsposed.lsprivilege.plugin.core.PluginPackageManifest,
    )

    companion object {
        fun fromAdmitted(packages: Collection<InstalledPluginPackage>): CatalogBindingIndex =
            CatalogBindingIndex(
                records = packages.map { BindingCatalogPackage(it.identity, it.admitted.manifest) },
                admittedPackages = packages.associateBy(InstalledPluginPackage::identity),
            )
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
