package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.UUID
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSource
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveStager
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
import org.lsposed.lsprivilege.plugin.host.distribution.RepositoryReleaseIdentity
import org.lsposed.lsprivilege.plugin.host.distribution.StaticPluginDeclaration
import org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState
import org.lsposed.lsprivilege.plugin.host.distribution.DeclarationShape
import org.lsposed.lsprivilege.plugin.host.distribution.PreparedPluginDistribution

private const val OPERATION_SURFACE_POINT = "lsprivilege.operationSurface"
private const val ATTACK_POINT = "lsprivilege.attack"
private const val DEFAULT_MAXIMUM_PLUGIN_ARCHIVE_LENGTH = 512L * 1024L * 1024L

internal sealed interface BundledDistributionImportResult {
    data class Imported(val distribution: InstalledPluginDistribution) : BundledDistributionImportResult
    data object SkippedWithdrawn : BundledDistributionImportResult
}

class PluginManager(
    private val root: Path,
    maximumConcurrentPluginDownloads: Int = 2,
    private val maximumPluginArchiveLength: Long = DEFAULT_MAXIMUM_PLUGIN_ARCHIVE_LENGTH,
) {
    private val distributions = PluginDistributionStorage(root)
    private val selections = PluginSelectionStore(root)
    private val activations = PluginActivationStore(root)
    private val shortcuts = PluginShortcutStore(root)
    private val archiveStager = PluginArchiveStager(root)
    private val repositoryConfigs = PluginRepositoryConfigStore(root)
    private val repositoryCatalogs = PluginRepositoryCatalogStore(root)
    private val repositoryCoordinator = PluginRepositoryCatalogCoordinator(repositoryConfigs, repositoryCatalogs)
    private val repositoryDownloads = PluginRepositoryDownloadCoordinator(
        repositoryCoordinator,
        maximumConcurrentPluginDownloads,
    )
    private val updatePolicies = PluginUpdatePolicyStore(root)
    private val repositoryAudit = PluginRepositoryAuditStore(root)
    private val stateLock = root.resolve("plugin-state.lock")

    init {
        require(maximumPluginArchiveLength >= 0) { "plugin archive byte limit must not be negative" }
    }

    internal fun installDistribution(
        source: PluginArchiveSource,
        maximumLength: Long = maximumPluginArchiveLength,
        isCanceled: () -> Boolean = { false },
        onProgress: (Long) -> Unit = {},
    ): InstalledPluginDistribution = mutateState {
        selections.featureManagementForMutation()
        val installed = prepareDistributionContent(source, maximumLength, isCanceled, onProgress)
        val restored = installed.releases.mapTo(hashSetOf()) { installed.installation(it.identity) }
        selections.updateFeatureManagement { state -> state.copy(withdrawn = state.withdrawn - restored,
            materials = selectedMaterials(state, restored.associateWith { installed }), diagnostics = state.diagnostics - restored) }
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
            val previous = standardFeatureInstallations(distributions.inventory(), management)
            val installed = distributions.importBundled(archive, withdrawn)
            if (installed == null) {
                BundledDistributionImportResult.SkippedWithdrawn
            } else {
                val absent = installed.releases.map { installed.installation(it.identity) }.filter { it !in previous && it !in management.materials }
                selections.updateFeatureManagement { state -> state.copy(materials = selectedMaterials(state, absent.associateWith { installed })) }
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
        validate: (InstalledPluginDistribution) -> Unit = {},
    ): InstalledPluginDistribution = archiveStager.stage(source, maximumLength, isCanceled, onProgress).use { archive ->
        require(expectedSha256 == null || archive.sha256 == expectedSha256) { "replacement archive content identity differs" }
        distributions.install(archive, validate)
    }

    internal fun distributionInventory(): List<InstalledPluginDistribution> =
        PluginStoreTransactionLock.withLock(root) { distributions.inventory() }

    internal fun prepareInstallation(source: PluginArchiveSource,
        isCanceled: () -> Boolean = { false }): PreparedPluginDistribution =
        archiveStager.stage(source, maximumPluginArchiveLength, isCanceled).use(distributions::prepare)

    internal fun checkInstallation(prepared: PreparedPluginInstallation, choicesInput: List<FeatureInstallationChoice>,
        validateMaterials: (StandardPreparationInput) -> Unit,
        inspect: (StandardPreparationInput) -> List<InstallationEntryFact>): CheckedPluginInstallation {
        val captured = PluginStoreTransactionLock.withLock(root) {
            val inventory = distributions.inventory()
            val management = selections.featureManagementForMutation()
            val domains = activations.standardDomains()
            Triple(inventory, management, domains)
        }
        val (before, management, domains) = captured
        val candidates = prepared.inventory
        val installed = standardFeatureInstallations(before, management)
        val choices = choicesInput.map { choice ->
            if (choice.replace == null && choice.target in installed && choice.target !in management.withdrawn)
                choice.copy(replace = choice.target) else choice
        }
        val proposed = (before + candidates).distinctBy { it.archiveSha256 }
        val candidatePlugins = pluginInstallations(candidates, FeatureManagementState())
        require(candidatePlugins.keys.size == candidates.flatMap { source -> source.releases.map { source.installation(it.identity) } }.distinct().size) {
            "Installation contains conflicting products for the same plugin.conf release"
        }
        val afterManagement = installationManagement(management, before, candidates, choices)
        val proposedInstalled = standardFeatureInstallations(proposed, afterManagement)
        require(choices.isNotEmpty() && choices.map { it.target }.distinct().size == choices.size) { "Choose at least one unique Feature" }
        require(choices.mapNotNull { it.replace }.distinct().size == choices.mapNotNull { it.replace }.size) { "An installation cannot be replaced twice" }
        choices.forEach { choice ->
            require(candidates.any { it.releases.any { release -> it.installation(release.identity) == choice.target } }) {
                "Selected Feature is not in the fixed installation materials"
            }
            choice.replace?.let { previous ->
                val old = requireNotNull(installed[previous]) { "Exact replacement installation is missing" }
                val completing = previous in management.withdrawn && choice.target in installed && choice.target !in management.withdrawn
                require((previous !in management.withdrawn || completing) && sameFeatureFamily(previous.release, choice.target.release)) { "Exact replacement is withdrawn or belongs to another family" }
                require(old.bundleFor(previous.release, old.releases.single { it.identity == previous.release }.moduleIds.first()).description.target.platform ==
                    proposedInstalled.getValue(choice.target).bundleFor(choice.target.release,
                        proposedInstalled.getValue(choice.target).releases.single { it.identity == choice.target.release }.moduleIds.first()).description.target.platform) {
                    "Replacement platform differs"
                }
                require(previous == choice.target || choices.none { it.target == previous }) { "A selected target cannot also be withdrawn by this batch" }
            }
        }
        val afterDomains = domains.toMutableMap()
        val default = (domains["default-app-uid.json"] as? StandardDomainDiagnostic.Valid)?.stored
        require(domains["default-app-uid.json"] !is StandardDomainDiagnostic.Corrupt) { "Default App domain is corrupt" }
        afterDomains["default-app-uid.json"] = StandardDomainDiagnostic.Valid(StoredStandardDomain(
            installationDefaultDomain(default?.record, choices), default?.revision ?: 0L))
        val materialFailures = linkedMapOf<InstalledFeatureIdentity, String>()
        choices.groupBy { proposedInstalled.getValue(it.target) }.forEach { (candidate, group) ->
            try { validateMaterials(installationMaterialInput(candidate, proposed, afterManagement, group.mapTo(linkedSetOf()) { it.target })) }
            catch (failure: Exception) {
                if (failure is java.util.concurrent.CancellationException) throw failure
                group.forEach { materialFailures[it.target] = failure.message ?: failure.javaClass.simpleName }
            }
        }
        val declarations = choices.flatMap { choice -> installationDeclarationChanges(choice.target,
            choice.replace?.let(installed::get), choice.replace, proposedInstalled.getValue(choice.target)) }
        val dependencies = choices.flatMap { choice ->
            val old = choice.replace?.let(installed::get)?.let { distribution ->
                distribution.bundles.filter { it.description.release.let { value ->
                    value == choice.replace.release
                } }.associate { it.moduleId to "${it.description.dependencies}; type source=${it.sha256}; API=${it.module.apiTypes}" }
            }.orEmpty()
            val new = proposedInstalled.getValue(choice.target).releases.single { it.identity == choice.target.release }.moduleIds.associateWith { id ->
                val bundle = proposedInstalled.getValue(choice.target).bundleFor(choice.target.release, id)
                "${bundle.description.dependencies}; type source=${bundle.sha256}; API=${bundle.module.apiTypes}"
            }
            (old.keys + new.keys).distinct().mapNotNull { id -> if (old[id] == new[id]) null else InstallationDeclarationChange(
                choice.target, "material", id, if (old[id] == null) "added" else if (new[id] == null) "removed" else "changed", old[id], new[id]) }
        }
        val impacts = arrayListOf<InstallationImpact>()
        var checked = 0
        (domains.keys + afterDomains.keys).distinct().forEach { key ->
            fun inspectDomain(value: StandardDomainDiagnostic?, inventory: List<InstalledPluginDistribution>, state: FeatureManagementState): List<InstallationEntryFact> {
                val stored = (value as? StandardDomainDiagnostic.Valid)?.stored ?: return emptyList()
                val eligible = stored.record.visibleFeatures.filter { it in standardFeatureInstallations(inventory, state) && it in state.enabled && it !in state.withdrawn }
                val publications = eligible.flatMap { identity ->
                    val distribution = standardFeatureInstallations(inventory, state).getValue(identity)
                    distribution.declarationCatalog.single { it.release == identity.release }.modules.flatMap { module ->
                        (module.state as? DeclarationCatalogState.Available)?.declarations.orEmpty().mapNotNull { declaration -> declaration.publication?.let {
                            StandardPublicationRef(identity, module.moduleId, declaration.kind, declaration.id, it.publicationId)
                        } }
                    }
                }
                val caller = stored.record.caller?.takeIf { it in publications } ?: publications.firstOrNull() ?: return emptyList()
                val record = stored.record
                val capturedDomain = StoredStandardDomain(StandardDomainRecord(record.hostDomainId, record.executionDomain,
                    record.visibleFeatures, caller, record.selections), stored.revision)
                // An exact saved target leaving this domain is known even when its contract is no longer published.
                val unavailableSelections = record.selections.filter {
                    it.caller in eligible && it.implementation.installation !in eligible
                }.flatMap { saved -> publications.filter { it.installation == saved.caller }.map { publication ->
                    InstallationEntryFact(publication, "<saved selection>", "${saved.contractKind}:${saved.contractId}", "NeedsSelection",
                        "Exact selected publication is no longer eligible: ${saved.implementation}") } }
                val inspected = try { inspect(standardPreparation(capturedDomain, state, inventory = inventory)) }
                catch (failure: Exception) {
                    if (failure is java.util.concurrent.CancellationException) throw failure
                    publications.map { InstallationEntryFact(it, "<preparation>", null, "Unknown", failure.message ?: failure.javaClass.simpleName) }
                }
                return inspected.filterNot { fact -> unavailableSelections.any {
                    it.publication == fact.publication && it.entry == fact.entry && it.contract == fact.contract
                } } + unavailableSelections
            }
            val old = inspectDomain(domains[key], before, management)
            val new = inspectDomain(afterDomains[key], proposed, afterManagement)
            checked += new.filter { it.status !in setOf("Unknown", "Contributions") && it.entry != "<saved selection>" }
                .map { it.publication to it.entry }.distinct().size
            fun entryKey(fact: InstallationEntryFact) = Triple(fact.publication, fact.entry, fact.contract)
            val oldByKey = old.groupBy(::entryKey)
            val newByKey = new.groupBy(::entryKey)
            (oldByKey.keys + newByKey.keys).distinct().forEach { identity ->
                val first = oldByKey[identity].orEmpty()
                val last = newByKey[identity].orEmpty()
                if (first == last && last.none { it.status !in setOf("Ready", "Contributions") }) return@forEach
                val status = when {
                    first == last -> "UnchangedFailure"
                    last.isEmpty() && identity.second == "<saved selection>" -> "NeedsSelection"
                    last.isEmpty() -> "Unavailable"
                    last.any { it.status == "Unavailable" } -> "Unavailable"
                    last.any { it.status == "NeedsSelection" } -> "NeedsSelection"
                    last.any { it.status == "Unknown" } -> "Unknown"
                    last.any { it.status == "Contributions" } -> "ChangedContributions"
                    else -> return@forEach
                }
                impacts += InstallationImpact(identity.first.installation, key.removeSuffix(".json"), identity.second,
                    identity.third, status, first.takeIf { it.isNotEmpty() }?.joinToString { it.detail + it.contributions },
                    last.takeIf { it.isNotEmpty() }?.joinToString { it.detail + it.contributions } ?: "Exact caller installation is no longer eligible for new preparation")
            }
            val previousCaller = (domains[key] as? StandardDomainDiagnostic.Valid)?.stored?.record?.caller
            val nextCaller = (afterDomains[key] as? StandardDomainDiagnostic.Valid)?.stored?.record?.caller
            if (previousCaller != null && (previousCaller != nextCaller || previousCaller.installation !in afterManagement.enabled || previousCaller.installation in afterManagement.withdrawn)) {
                val previouslyUnavailable = previousCaller.installation !in management.enabled || previousCaller.installation in management.withdrawn ||
                    previousCaller.installation !in installed
                impacts += InstallationImpact(previousCaller.installation, key.removeSuffix(".json"), "<selected caller>", null,
                    if (previouslyUnavailable && previousCaller == nextCaller) "UnchangedFailure" else "NeedsSelection",
                    previousCaller.toString(), "The exact selected caller cannot be migrated; choose an entry again")
            }
            (afterDomains[key] as? StandardDomainDiagnostic.Corrupt)?.let { corrupt ->
                choices.forEach { impacts += InstallationImpact(it.target, key, "<domain>", null, "Unknown", null, corrupt.reason) }
            }
        }
        choices.forEach { choice ->
            val visible = afterDomains.values.filterIsInstance<StandardDomainDiagnostic.Valid>().any { choice.target in it.stored.record.visibleFeatures }
            if (!visible || choice.target !in afterManagement.enabled) impacts += InstallationImpact(choice.target, "", "<not checked>", null,
                "NotChecked", null, "Feature is disabled or outside every saved usage domain")
            proposedInstalled.getValue(choice.target).declarationCatalog.single { it.release == choice.target.release }.modules.forEach { module ->
                if (module.state !is DeclarationCatalogState.Available) impacts += InstallationImpact(choice.target, "", module.moduleId,
                    null, "Unknown", null, "Declaration metadata is unavailable: ${module.state}")
            }
        }
        return CheckedPluginInstallation(prepared, choices.toList(), installationStateFacts(before, management, domains),
            declarations, dependencies, impacts.distinct(), materialFailures, checked)
    }

    private fun installationManagement(state: FeatureManagementState, before: List<InstalledPluginDistribution>,
        candidates: List<InstalledPluginDistribution>, choices: List<FeatureInstallationChoice>): FeatureManagementState {
        val candidatesByPlugin = pluginInstallations(candidates, FeatureManagementState())
        val new = candidatesByPlugin.keys - standardFeatureInstallations(before, state).keys
        var result = state.copy(enabled = state.enabled - new, withdrawn = state.withdrawn + new)
        choices.forEach { choice ->
            val enabled = installationEnabled(choice, state)
            result = result.copy(enabled = (result.enabled - setOfNotNull(choice.replace) - choice.target) + if (enabled) setOf(choice.target) else emptySet(),
                withdrawn = (result.withdrawn + setOfNotNull(choice.replace)) - choice.target,
                materials = selectedMaterials(result, mapOf(choice.target to candidatesByPlugin.getValue(choice.target))),
                diagnostics = result.diagnostics - choice.target)
        }
        return result
    }

    private fun installationEnabled(choice: FeatureInstallationChoice, state: FeatureManagementState): Boolean =
        choice.replace?.let { if (it in state.withdrawn) choice.target in state.enabled else it in state.enabled } ?: choice.enabled

    private fun installationDefaultDomain(previous: StandardDomainRecord?, choices: List<FeatureInstallationChoice>): StandardDomainRecord {
        val old = previous ?: StandardDomainRecord("default-app-uid", org.lsposed.lsprivilege.plugin.api.ExecutionDomain.APP_UID, emptySet())
        val removed = choices.mapNotNull { it.replace?.takeIf { old -> old != it.target } }.toSet()
        var visible = old.visibleFeatures
        choices.forEach { choice -> visible = if (choice.replace == null) visible + choice.target
            else if (choice.replace in visible) visible - choice.replace + choice.target else visible }
        return StandardDomainRecord(old.hostDomainId, old.executionDomain, visible, old.caller?.takeIf { it.installation !in removed },
            old.selections.filter { it.caller !in removed && it.implementation.installation !in removed })
    }

    private fun installationMaterialInput(candidate: InstalledPluginDistribution,
        inventory: List<InstalledPluginDistribution>, state: FeatureManagementState,
        required: Set<InstalledFeatureIdentity>): StandardPreparationInput {
        val installed = standardFeatureInstallations(inventory, state)
        val features = capturedMaterialFeatures(standardPreparationFeatures(installed.keys, installed), required)
        val dummy = StaticPluginDeclaration("operation", "installation-material", "java.lang.Object", null, emptyList(), null, null,
            DeclarationShape("canonical-callable-v1", "UNAVAILABLE", null, listOf("material validation only")), null, emptyList())
        return StandardPreparationInput(StoredStandardDomain(StandardDomainRecord("installation-materials",
            org.lsposed.lsprivilege.plugin.api.ExecutionDomain.APP_UID, required), 0), FeatureManagementState(required),
            features, features.mapTo(linkedSetOf()) { it.installation }, emptyList(), dummy)
    }

    internal fun commitInstallation(checked: CheckedPluginInstallation, isCanceled: () -> Boolean = { false }): List<FeatureInstallationResult> = mutateState {
        require(checked.materialFailures.isEmpty()) { "Installation material checks failed" }
        val before = distributions.inventory()
        val state = selections.featureManagementForMutation()
        val domains = activations.standardDomains()
        if (installationStateFacts(before, state, domains) != checked.facts) throw InstallationStateChangedException()
        val results = arrayListOf<FeatureInstallationResult>()
        var stopped: String? = null
        checked.choices.forEach { choice ->
            var failure = stopped ?: if (isCanceled()) "Installation canceled before this Feature was committed" else null
            if (failure == null) try {
                val prepared = checked.prepared.distributions.filter { source -> source.content.releases.any { source.content.installation(it.identity) == choice.target } }
                    .minBy { it.content.archiveSha256 }
                verifyPreparationFile(prepared.content.directory.resolve("archive.zip"), prepared.content.archiveLength, prepared.content.archiveSha256)
                val all = standardFeatureInstallations(listOf(prepared.content)).keys - standardFeatureInstallations(distributions.inventory()).keys
                if (all.isNotEmpty()) {
                    selections.updateFeatureManagement { it.copy(enabled = it.enabled - all, withdrawn = it.withdrawn + all) }
                }
                distributions.publish(prepared)
                val enabled = installationEnabled(choice, state)
                selections.updateFeatureManagement { previous -> previous.copy(
                    enabled = (previous.enabled - setOfNotNull(choice.replace) - choice.target) + if (enabled) setOf(choice.target) else emptySet(),
                    withdrawn = (previous.withdrawn + setOfNotNull(choice.replace)) - choice.target,
                    materials = selectedMaterials(previous, mapOf(choice.target to prepared.content)),
                    diagnostics = previous.diagnostics - choice.target) }
                val current = activations.readStandard("default-app-uid")
                val stored = (current as? StandardDomainDiagnostic.Valid)?.stored
                require(current !is StandardDomainDiagnostic.Corrupt) { "Default App domain is corrupt" }
                val next = installationDefaultDomain(stored?.record, listOf(choice))
                if (stored == null || installationStateFacts(emptyList(), FeatureManagementState(), mapOf("d" to current)).domains !=
                    installationStateFacts(emptyList(), FeatureManagementState(), mapOf("d" to StandardDomainDiagnostic.Valid(StoredStandardDomain(next, stored.revision)))).domains)
                    activations.writeStandard(next, stored?.revision ?: 0)
            } catch (error: Exception) { failure = error.message ?: error.javaClass.simpleName; stopped = failure }
            val currentInventory = standardFeatureInstallations(distributions.inventory())
            val currentState = selections.featureManagementForMutation()
            val currentDomain = (activations.readStandard("default-app-uid") as? StandardDomainDiagnostic.Valid)?.stored?.record
            results += FeatureInstallationResult(choice.target, failure == null, choice.target in currentInventory,
                choice.target in currentState.enabled && choice.target !in currentState.withdrawn,
                currentDomain?.visibleFeatures?.contains(choice.target) == true, failure)
        }
        results
    }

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
        activations.writeStandard(record, expectedRevision)
    }

    /** Commit a Host choice only while the displayed caller and candidate set are still current. */
    internal fun selectEntryImplementations(request: StandardEntryPreparation.NeedsSelection,
        selected: List<StandardCallerSelection>): StoredStandardDomain = mutateState {
        val input = captureStandardPreparationLocked(request.hostDomainId, request.revision, request.publication)
        // The entry is temporary; committing its choices must preserve the persisted Attack caller.
        val persisted = (activations.readStandard(request.hostDomainId) as StandardDomainDiagnostic.Valid).stored.record
        val keys = request.choices.map { Triple(it.caller.installation, it.contractKind, it.contractId) }.toSet()
        require(selected.map { Triple(it.caller, it.contractKind, it.contractId) }.toSet() == keys && selected.size == keys.size) {
            "Select one exact implementation for each requested conflict"
        }
        val facts = input.features.filter { it.installation in input.eligibleFeatures }.flatMap { feature ->
            feature.bundles.flatMap { bundle ->
                val declarations = (bundle.declarationState as? DeclarationCatalogState.Available)?.declarations
                    ?: error("Entry candidate catalog changed; prepare again")
                declarations.mapNotNull { declaration -> declaration.publication?.let {
                    declaration to StandardPublicationRef(feature.installation, bundle.id,
                        declaration.kind, declaration.id, it.publicationId)
                } }
            }
        }
        require(facts.any { it.second == request.publication }) { "Entry caller changed; prepare again" }
        request.choices.forEach { choice ->
            require(facts.any { it.second == choice.caller }) { "Dependent caller changed; prepare again" }
            val current = facts.filter { (declaration, _) ->
                val kind = declaration.contract?.kind ?: declaration.kind
                val id = declaration.contract?.id ?: declaration.id
                kind == choice.contractKind && id == choice.contractId &&
                    (kind == "extension-point" || input.domain.record.executionDomain.name in declaration.domains ||
                        declaration.callables.any { input.domain.record.executionDomain.name in it.domains })
            }.map { it.second }.toSet()
            require(current == choice.candidates.toSet()) { "Entry candidates changed; prepare again" }
            require(selected.single { it.caller == choice.caller.installation && it.contractKind == choice.contractKind && it.contractId == choice.contractId }
                .implementation in current) { "Implementation was not offered by this preparation" }
        }
        val previous = persisted
        val retained = previous.selections.filter { Triple(it.caller, it.contractKind, it.contractId) !in keys }
        activations.writeStandard(StandardDomainRecord(previous.hostDomainId, previous.executionDomain, previous.visibleFeatures,
            previous.caller, retained + selected), request.revision)
    }

    internal fun standardDomain(hostDomainId: String): StandardDomainDiagnostic =
        PluginStoreTransactionLock.withLock(root) { activations.readStandard(hostDomainId) }

    internal fun selectionManagementSnapshot(): StandardSelectionManagementSnapshot = PluginStoreTransactionLock.withLock(root) {
        StandardSelectionManagementSnapshot(activations.standardDomains(), managementSnapshot())
    }

    internal fun copyStandardPreparation(input: StandardPreparationInput, destination: Path, register: (StandardBundleCopy) -> Unit) = mutateState {
        copyStandardPreparationInputs(root, input, destination, register)
    }

    internal fun captureStandardPreparation(hostDomainId: String, expectedRevision: Long? = null,
        caller: StandardPublicationRef? = null, exactCaller: ExactExtensionRef? = null): StandardPreparationInput = mutateState {
        require(caller == null || exactCaller == null) { "Choose one caller identity" }
        captureStandardPreparationLocked(hostDomainId, expectedRevision, caller, exactCaller)
    }

    private fun captureStandardPreparationLocked(hostDomainId: String, expectedRevision: Long?,
        caller: StandardPublicationRef? = null, exactCaller: ExactExtensionRef? = null): StandardPreparationInput {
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
        // Resolve the entry from the same inventory captured for preparation, not a full management refresh.
        val inventory = distributions.inventory()
        val selectedCaller = exactCaller?.let { publicationFor(it, inventory) } ?: caller
        val captured = if (selectedCaller == null) stored else stored.record.let { record ->
            StoredStandardDomain(StandardDomainRecord(record.hostDomainId, record.executionDomain,
                record.visibleFeatures, selectedCaller, record.selections), stored.revision)
        }
        return standardPreparation(captured, management, inventory = inventory)
    }

    private fun publicationFor(exactRef: ExactExtensionRef, inventory: List<InstalledPluginDistribution>): StandardPublicationRef {
        val identity = exactRef.module.plugin
        val installed = standardFeatureInstallations(inventory).getValue(identity.toFeatureInstallation())
        val module = installed.declarationCatalog.single { it.release == identity.release }.modules.single {
            it.moduleId == exactRef.module.moduleId
        }
        val declaration = (module.state as? DeclarationCatalogState.Available)
            ?.declarations.orEmpty().single {
                it.kind == "contribution" && it.id == exactRef.extensionId && it.contract?.id == exactRef.extensionPointId && it.publication != null
            }
        return StandardPublicationRef(
            InstalledFeatureIdentity( identity.release),
            module.moduleId, declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId,
        )
    }

    private fun standardPreparation(stored: StoredStandardDomain, management: FeatureManagementState,
        requireEnabled: Boolean = true,
        inventory: List<InstalledPluginDistribution> = distributions.inventory()): StandardPreparationInput {
        val caller = stored.record.caller ?: throw StandardPreparationException(StandardPreparationFailureCode.CALLER_NOT_SELECTED,
            "standard domain has no selected plugin caller")
        val installed = standardFeatureInstallations(inventory, management)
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
        val allFeatures = standardPreparationFeatures(installed.keys, installed)
        val material = capturedMaterialFeatures(allFeatures, eligible)
        val features = allFeatures.filter { it.installation in stored.record.visibleFeatures || it in material }
        return StandardPreparationInput(stored, management, features, eligible, excluded, declaration)
    }

    private fun standardPreparationFeatures(identities: Set<InstalledFeatureIdentity>,
        installed: Map<InstalledFeatureIdentity, InstalledPluginDistribution>): List<StandardPreparationFeature> = identities
            .sortedWith(compareBy<InstalledFeatureIdentity> { it.release.toString() }).map { identity ->
            val distribution = installed.getValue(identity)
            val release = distribution.releases.single { it.identity == identity.release }
            val catalog = distribution.declarationCatalog.single { it.release == identity.release }
            StandardPreparationFeature(identity, distribution.archiveLength, distribution.directory.resolve("archive.zip"),
                distributions.releaseContent(distribution, identity.release), release.moduleIds.map { moduleId ->
                    val bundle = catalog.modules.single { it.moduleId == moduleId }
                    StandardPreparationBundle(moduleId, bundle.bundle.sha256, bundle.bundle.size, bundle.bundle.path,
                        distribution.bundleFile(bundle.bundle), bundle.state, bundle.bundle.description, bundle.bundle.module)
                }, distribution.origin, distribution.archiveSha256)
        }

    private fun standardFeatureInstallations(inventory: List<InstalledPluginDistribution>,
        state: FeatureManagementState = selections.featureManagementForMutation()): Map<InstalledFeatureIdentity, InstalledPluginDistribution> =
        pluginInstallations(inventory, state)

    private fun selectedMaterials(state: FeatureManagementState,
        chosen: Map<InstalledFeatureIdentity, InstalledPluginDistribution>): Map<InstalledFeatureIdentity, PluginMaterialSource> =
        state.materials + chosen.mapValues { (identity, source) ->
            val proposed = source.materialSource(identity.release)
            state.materials[identity]?.takeIf { it.sha256 == proposed.sha256 && it.size == proposed.size } ?: proposed
        }


    private fun standardCallerDeclaration(caller: StandardPublicationRef,
        installed: Map<InstalledFeatureIdentity, InstalledPluginDistribution>): StaticPluginDeclaration {
        val distribution = installed[caller.installation] ?: throw StandardPreparationException(
            StandardPreparationFailureCode.CALLER_DECLARATION_UNAVAILABLE, "caller Feature installation is missing")
        val catalog = distribution.declarationCatalog.single { it.release == caller.installation.release }
        val bundle = catalog.modules.singleOrNull { it.moduleId == caller.bundleId }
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

    internal fun removeRejectedDistribution(address: String) = mutateState {
        distributions.removeRejected(address)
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
        require(sameFeatureFamily(from.release, to.release)) { "replacement must have the same project release family" }
        val replacement = prepareDistributionContent(source, maximumLength, isCanceled, onProgress)
        require(replacement.releases.any { replacement.installation(it.identity) == to }) { "replacement archive does not contain the exact target release" }
        selections.updateFeatureManagement { previous ->
            previous.copy(
                enabled = (previous.enabled - from) + if (from in previous.enabled) setOf(to) else emptySet(),
                withdrawn = (previous.withdrawn + from) - to,
                materials = selectedMaterials(previous, mapOf(to to replacement)), diagnostics = previous.diagnostics - to,
            )
        }
        replacement
    }

    private fun requireInstalledFeature(identity: InstalledFeatureIdentity): InstalledPluginDistribution =
        requireNotNull(standardFeatureInstallations(distributions.inventory())[identity]) { "missing or invalid exact Feature installation" }

    private fun sameFeatureFamily(first: org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity,
        second: org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity): Boolean =
        first.authorPackage == second.authorPackage && first.groupPackage == second.groupPackage && first.id == second.id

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
            require(sameFeatureFamily(request.replaceFrom.release, request.identity.release)) { "replacement release family differs" }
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
            current != null && entry.presentation.versionCode < installedPresentation(current).versionCode &&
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
                isCanceled, onProgress, candidate.archiveSha256) { prepared ->
                distributions.requireReleaseContent(prepared, candidate.release, candidate.descriptionSha256)
                require(prepared.bundleFor(candidate.release, "main").description.raw.getValue("presentation") == ticket.entry.rawPresentation) {
                    "Downloaded plugin presentation differs from the verified catalog entry"
                }
            }
            val target = installed.installation(candidate.release)
            val from = ticket.replaceFrom
            if (from != null) {
                requireInstalledFeature(from)
                require(sameFeatureFamily(from.release, candidate.release)) { "replacement release family differs" }
            }
            selections.updateFeatureManagement { state ->
                if (from == null) state.copy(withdrawn = state.withdrawn - target,
                    materials = selectedMaterials(state, mapOf(target to installed)), diagnostics = state.diagnostics - target) else {
                    require(from !in state.withdrawn) { "cannot replace a withdrawn Feature installation" }
                    state.copy(
                        enabled = (state.enabled - from) + if (from in state.enabled) setOf(target) else emptySet(),
                        withdrawn = (state.withdrawn + from) - target,
                        materials = selectedMaterials(state, mapOf(target to installed)), diagnostics = state.diagnostics - target,
                    )
                }
            }
            installed
        }
    }

    internal fun cancelRepositoryDownload(downloadId: String): Boolean = repositoryDownloads.cancel(downloadId)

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

    internal fun buildRuntime(
        hostDomainId: String,
        prepare: (StandardPreparationInput) -> PluginRuntimeSet,
    ): PluginRuntimeSet {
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

    internal fun refreshManagement(): PluginManagementSnapshot = managementSnapshot()

    internal fun repositorySnapshot(): PluginRepositoryLocalSnapshot = PluginStoreTransactionLock.withLock(root) {
        val records = repositoryCoordinator.managementRecords()
        val inventory = distributions.inventory()
        val verified = records.flatMap { it.catalog?.entries.orEmpty() }.mapNotNull { entry ->
            inventory.singleOrNull { source -> source.archiveSha256 == entry.archiveSha256 }?.releases
                ?.singleOrNull { it.identity == entry.identity.release }?.let { release ->
                    entry.identity to InstalledFeatureIdentity( release.identity)
                }
        }.toMap()
        PluginRepositoryLocalSnapshot(records, repositoryDownloads.snapshots(), verified)
    }

    internal fun managementSnapshot(): PluginManagementSnapshot = PluginStoreTransactionLock.withLock(root) {
        val inventory = distributions.inventoryDiagnostic()
        val persistedManagement = selections.readFeatureManagementDiagnostic()
        val featureManagement = if (persistedManagement is FeatureManagementDiagnostic.Valid) FeatureManagementDiagnostic.Valid(
            persistedManagement.state.copy(diagnostics = persistedManagement.state.diagnostics + pluginMaterialDiagnostics(inventory.installed, persistedManagement.state),
                unavailableEntries = persistedManagement.state.unavailableEntries + shortcuts.unavailableEntries()))
            else if (persistedManagement is FeatureManagementDiagnostic.Missing) FeatureManagementDiagnostic.Valid(FeatureManagementState(
                diagnostics = pluginMaterialDiagnostics(inventory.installed, FeatureManagementState()), unavailableEntries = shortcuts.unavailableEntries())) else persistedManagement
        val standardInstallations = standardFeatureInstallations(inventory.installed,
            (featureManagement as? FeatureManagementDiagnostic.Valid)?.state ?: FeatureManagementState())
        val activationRecords = activations.readDiagnostics().map { diagnostic ->
            reconcileActivation(diagnostic, standardInstallations, featureManagement)
        }
        val decisions = repositoryAudit.readDecisionsDiagnostic()
        PluginManagementSnapshot(
            activations = activationRecords,
            actions = actionDescriptors(standardInstallations, featureManagement),
            shortcuts = shortcuts.readAll(),
            repositories = repositoryCoordinator.managementRecords(),
            updateCandidates = updateCandidates(),
            updatePolicy = updatePolicies.read(),
            updateDecisions = decisions.first,
            repositoryAudit = updatePolicies.readAuditFacts() + decisions.second,
            downloads = repositoryDownloads.snapshots(),
            standardDistributions = inventory.installed,
            standardFeatureManagement = featureManagement,
            standardPlugins = standardInstallations,
            invalidDistributions = inventory.invalid,
        )
    }

    private fun updateCandidates(): List<PluginUpdateCandidate> = repositoryCoordinator.managementRecords().flatMap { repository ->
        val catalog = repository.catalog ?: return@flatMap emptyList()
        catalog.entries.map { entry ->
            val resolution = currentFeatureResolution(entry.identity)
            val current = resolution.installations.singleOrNull()
            val currentVersionCode = current?.let { installedPresentation(it).versionCode }
            val kind = when {
                resolution.diagnostic != null -> PluginUpdateCandidateKind.STATE_INVALID
                resolution.installations.size > 1 -> PluginUpdateCandidateKind.AMBIGUOUS_CURRENT
                current != null && distributions.inventory().any { source -> source.archiveSha256 == entry.archiveSha256 && source.releases.any { source.installation(it.identity) == current } } -> PluginUpdateCandidateKind.INSTALLED
                current == null -> PluginUpdateCandidateKind.NOT_INSTALLED
                entry.presentation.versionCode < requireNotNull(currentVersionCode) -> PluginUpdateCandidateKind.DOWNGRADE
                entry.presentation.versionCode == currentVersionCode -> PluginUpdateCandidateKind.SAME_VERSION
                else -> PluginUpdateCandidateKind.UPDATE
            }
            PluginUpdateCandidate(repository.repositoryId, catalog.generation, entry, current, kind, resolution.diagnostic)
        }
    }.sortedWith(compareBy<PluginUpdateCandidate> { it.repositoryId }
        .thenBy { it.entry.identity.release.groupPackage }.thenBy { it.entry.identity.release.id }
        .thenBy { it.entry.identity.release.contractHash }.thenBy { it.entry.presentation.versionCode }
        .thenBy { it.entry.identity.release.versionCode }
        .thenBy { it.entry.identity.archiveSha256 })

    private data class CurrentFeatureResolution(val installations: List<InstalledFeatureIdentity>, val diagnostic: String? = null)

    private fun installedPresentation(identity: InstalledFeatureIdentity) =
        requireInstalledFeature(identity).bundleFor(identity.release, "main").description.presentation

    private fun currentFeatureResolution(candidate: RepositoryReleaseIdentity): CurrentFeatureResolution {
        val diagnostic = selections.readFeatureManagementDiagnostic()
        if (diagnostic is FeatureManagementDiagnostic.Corrupt) return CurrentFeatureResolution(emptyList(),
            "Feature management state is corrupt: ${diagnostic.reason}")
        val state = (diagnostic as? FeatureManagementDiagnostic.Valid)?.state ?: FeatureManagementState()
        val installed = standardFeatureInstallations(distributions.inventory()).keys.filter { sameFeatureFamily(it.release, candidate.release) && it !in state.withdrawn }.distinct()
        return CurrentFeatureResolution(installed)
    }

    internal fun resolveAction(reference: PluginActionReference): PluginActionDescriptor? =
        managementSnapshot().actions.singleOrNull { descriptor ->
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
        installed.declarationCatalog.single { it.release == identity.release }.modules.flatMap { bundle ->
            val declarations = (bundle.state as? DeclarationCatalogState.Available)?.declarations.orEmpty()
            val module = projectModuleIdentity(projectIdentity(identity.release),
                bundle.moduleId)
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
            owner.module.plugin.storedReleaseKey(), owner.module.storedModuleKey(),
            owner.extensionPointId, owner.extensionId, kind.name, callable.orEmpty(),
        ).map { kotlinx.serialization.json.JsonPrimitive(it) }).toString().encodeToByteArray())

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
        distribution.declarationCatalog.single { it.release == identity.release }.modules.flatMap { bundle ->
            val state = bundle.state as? DeclarationCatalogState.Available
                ?: error("Uninterpretable declarations for ${bundle.moduleId}")
            val module = projectModuleIdentity(projectIdentity(identity.release),
                bundle.moduleId)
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
