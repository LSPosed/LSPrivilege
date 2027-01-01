package org.lsposed.lsprivilege.data.plugin

import android.content.Context
import android.os.Build
import org.lsposed.lsprivilege.PluginEntryChoice
import org.lsposed.lsprivilege.PluginEntryPublication
import org.lsposed.lsprivilege.PluginEntrySelection
import org.lsposed.lsprivilege.PluginEntrySelectionRequest
import org.lsposed.lsprivilege.PluginEntrySelectionDirectory
import org.lsposed.lsprivilege.PluginEntrySelectionInspection
import org.lsposed.lsprivilege.PluginEntrySelectionTarget
import org.lsposed.lsprivilege.PluginEntrySelectionTargetKind
import org.lsposed.lsprivilege.PluginEntryManagementEntry
import org.lsposed.lsprivilege.PluginEntrySavedSelection
import org.lsposed.lsprivilege.PluginEntryInspectionStatus
import org.lsposed.lsprivilege.PluginUiEntry
import org.lsposed.lsprivilege.PluginUiOpenResult
import org.lsposed.lsprivilege.PreparedPluginUi
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.PluginApi
import org.lsposed.lsprivilege.plugin.host.prepareAndroidCaller
import org.lsposed.lsprivilege.plugin.host.ActivationMutationResult
import org.lsposed.lsprivilege.plugin.host.AttackRuntimeHost
import org.lsposed.lsprivilege.plugin.host.AttackRuntimeEntry
import org.lsposed.lsprivilege.plugin.host.HostCompatibility
import org.lsposed.lsprivilege.plugin.host.PluginActivationRecord
import org.lsposed.lsprivilege.plugin.host.PluginActivationStore
import org.lsposed.lsprivilege.plugin.host.PluginDataRuntime
import org.lsposed.lsprivilege.plugin.host.PluginManager
import org.lsposed.lsprivilege.plugin.host.PluginRunCoordinator
import org.lsposed.lsprivilege.plugin.host.PluginRunLauncher
import org.lsposed.lsprivilege.plugin.host.PluginRuntimeEnvironment
import org.lsposed.lsprivilege.plugin.host.PluginRuntimeSet
import org.lsposed.lsprivilege.plugin.host.StandardPublicationRef
import org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation
import org.lsposed.lsprivilege.plugin.host.StandardSelectionChoice
import org.lsposed.lsprivilege.plugin.host.StandardOperationChoice
import org.lsposed.lsprivilege.plugin.host.StandardBindingDiagnostic
import org.lsposed.lsprivilege.plugin.host.BundledPluginArchiveIndex
import org.lsposed.lsprivilege.plugin.host.distribution.PathPluginArchiveSource
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.requireAvailableAttack
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import java.nio.file.Files
import java.nio.file.Path
import org.apache.logging.log4j.LogManager

internal sealed interface PluginHostBootstrapState {
    data object Loading : PluginHostBootstrapState
    data object NoCallerSelected : PluginHostBootstrapState
    data class NoAttackSelected(val runtime: PluginHostRuntime) : PluginHostBootstrapState
    data class Ready(val runtime: PluginHostRuntime) : PluginHostBootstrapState
    data class Unavailable(val reason: String) : PluginHostBootstrapState
}

internal data class PluginHostRuntime(
    val runtime: PluginRuntimeSet,
    val dataRuntime: PluginDataRuntime,
    val coordinator: PluginRunCoordinator,
    val attacks: AttackRuntimeHost,
    val activation: PluginActivationRecord?,
    val documentRequests: AndroidPluginDocumentRequests,
    val selectionRevision: Long = runtime.input.domain.revision,
) : AutoCloseable {
    override fun close() {
        // Data services remain usable by ordinary objects from this captured graph.
        // Physical Attack owners still cancel/join their work before management closes.
        closePluginHostRuntimeOwners(attacks, runtime)
    }
}

internal fun closePluginHostRuntimeOwners(vararg owners: AutoCloseable) {
    val failures = ArrayList<Throwable>()
    owners.forEach { owner ->
        try {
            owner.close()
        } catch (error: Throwable) {
            failures += error
        }
    }
    if (failures.isNotEmpty()) {
        throw org.lsposed.lsprivilege.plugin.host.PluginRuntimeCloseException(
            "one or more Android plugin Host owners failed to close",
            failures,
        )
    }
}

internal class AndroidPluginHostBootstrap(
    private val context: Context,
    private val runLauncher: PluginRunLauncher,
) {
    private val localeSource = AndroidPluginLocaleSource(context)
    private val documentIo = AndroidPluginDocumentIo(context.contentResolver)

    fun selectAttack(runtime: PluginHostRuntime, exactRef: ExactExtensionRef): PluginHostRuntime {
        val captured = runtime.runtime.input.domain
        val selected = runtime.runtime.plan.providers.single { it.exactReference == exactRef }
        require(selected.metadata.extensionPointId == "lsprivilege.attack") { "Selected publication is not an Attack" }
        val previous = captured.record
        val activation = runtime.attacks.defaultActivationRecord(exactRef, previous.hostDomainId, previous.executionDomain)
        val stored = PluginManager(runtimeRoot()).putStandardDomain(
            org.lsposed.lsprivilege.plugin.host.StandardDomainRecord(previous.hostDomainId, previous.executionDomain,
                previous.visibleFeatures, selected.publication, previous.configurations, previous.selections),
            runtime.selectionRevision,
        )
        return runtime.copy(
            activation = activation,
            selectionRevision = stored.revision,
        )
    }

    internal fun attackEntries(snapshot: org.lsposed.lsprivilege.plugin.host.PluginManagementSnapshot = managementSnapshot()): List<AttackRuntimeEntry> {
        val domain = when (val diagnostic = PluginManager(runtimeRoot()).standardDomain("default-app-uid")) {
            is org.lsposed.lsprivilege.plugin.host.StandardDomainDiagnostic.Valid -> diagnostic.stored.record
            org.lsposed.lsprivilege.plugin.host.StandardDomainDiagnostic.Missing -> return emptyList()
            is org.lsposed.lsprivilege.plugin.host.StandardDomainDiagnostic.Corrupt -> error(diagnostic.reason)
        }
        val management = when (val diagnostic = snapshot.standardFeatureManagement) {
            is org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic.Valid -> diagnostic.state
            org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic.Missing -> org.lsposed.lsprivilege.plugin.host.FeatureManagementState()
            is org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic.Corrupt -> error(diagnostic.reason)
        }
        return snapshot.standardDistributions.flatMap { installed ->
            installed.declarationCatalog.flatMap { catalog ->
                val identity = org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(installed.archiveSha256, catalog.release)
                if (identity !in domain.visibleFeatures || identity !in management.enabled || identity in management.withdrawn) emptyList() else catalog.modules.flatMap { module ->
                    (module.state as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available)
                        ?.declarations.orEmpty().filter { declaration ->
                            declaration.kind == "contribution" && declaration.contract?.id == "lsprivilege.attack" &&
                                declaration.publication != null && (declaration.contract?.kind == "extension-point" ||
                                domain.executionDomain.name in declaration.domains ||
                                declaration.callables.any { domain.executionDomain.name in it.domains })
                        }
                        .map { declaration -> AttackRuntimeEntry(declaration.id, ExactExtensionRef(
                            org.lsposed.lsprivilege.plugin.host.projectModuleIdentity(
                                org.lsposed.lsprivilege.plugin.host.projectIdentity(catalog.release, installed.archiveSha256), module.moduleId, module.bundle.sha256),
                            "lsprivilege.attack", declaration.id), declaration.name.ifBlank { declaration.id }, declaration.description) }
                }
            }
        }
    }

    internal fun prepareAttack(runtime: PluginHostRuntime?, exactRef: ExactExtensionRef): PluginHostRuntime {
        require(exactRef.extensionPointId == "lsprivilege.attack") { "Selected publication is not an Attack" }
        val caller = publicationFor(exactRef)
        val hostDomainId = runtime?.runtime?.input?.domain?.record?.hostDomainId ?: "default-app-uid"
        // A new selection captures the current domain; commit still checks that captured revision.
        return openPreparedRuntime(prepareCaller(hostDomainId, caller = caller))
    }

    internal fun openPluginUi(exactRef: ExactExtensionRef): PluginUiOpenResult {
        require(exactRef.extensionPointId == "lsprivilege.pluginUi") { "Selected publication is not a PluginUi" }
        val prepared = prepareCaller("default-app-uid", caller = publicationFor(exactRef))
        try {
            prepared.runtime.openDataRuntime(documentIo)
            return try {
                PluginUiOpenResult.Ready(PreparedPluginUi(
                    PluginUiEntry(exactRef, exactRef.extensionId),
                    prepared.create(org.lsposed.lsprivilege.plugin.ui.PluginUi::class.java),
                    localeSource.locale,
                ))
            } catch (failure: org.lsposed.lsprivilege.plugin.host.StandardEntryPreparationException) {
                val request = failure.preparation as? org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.NeedsSelection
                    ?: throw failure
                PluginUiOpenResult.NeedsSelection(entrySelectionRequest(prepared.runtime, request))
            }
        } finally {
            // The created page and its ordinary Context/classes retain the frozen material.
            prepared.runtime.close()
        }
    }

    internal fun entrySelectionRequest(
        runtime: PluginRuntimeSet,
        request: org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.NeedsSelection,
    ): PluginEntrySelectionRequest {
        fun publication(reference: StandardPublicationRef) = capturedPublication(runtime, reference)
        require(request.hostDomainId == runtime.plan.hostDomainId && request.revision == runtime.plan.revision) {
            "Entry selection request differs from its captured runtime"
        }
        return PluginEntrySelectionRequest(request, publication(runtime.plan.caller.publication), request.choices.map { choice ->
            PluginEntryChoice(choice, publication(choice.caller), choice.candidates.map(::publication))
        })
    }

    internal fun pluginEntrySelectionDirectory(): PluginEntrySelectionDirectory {
        val snapshot = PluginManager(runtimeRoot()).selectionManagementSnapshot()
        val diagnostics = arrayListOf<String>()
        val management = when (val state = snapshot.management.standardFeatureManagement) {
            is org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic.Valid -> state.state
            org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic.Missing -> org.lsposed.lsprivilege.plugin.host.FeatureManagementState()
            is org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic.Corrupt -> {
                diagnostics += state.reason
                null
            }
        }
        val facts = snapshot.management.standardDistributions.flatMap { installed ->
            installed.declarationCatalog.flatMap { catalog -> catalog.modules.flatMap { module ->
                val state = module.state as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available
                state?.declarations.orEmpty().mapNotNull { declaration -> declaration.publication?.let { publication ->
                    val reference = StandardPublicationRef(
                        org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(installed.archiveSha256, catalog.release),
                        module.moduleId, module.bundle.sha256, declaration.kind, declaration.id, publication.publicationId)
                    val presentation = installed.bundleFor(catalog.release, "main").description.presentation
                    Triple(reference, declaration, publicationView(reference, declaration.contract?.id,
                        presentation.displayName, presentation.versionName, presentation.versionCode))
                } }
            } }
        }
        val byPublication = facts.groupBy { it.first }
        fun display(reference: StandardPublicationRef): PluginEntryPublication =
            byPublication[reference]?.singleOrNull()?.third ?: publicationView(reference)
        val entries = arrayListOf<PluginEntryManagementEntry>()
        val saved = arrayListOf<PluginEntrySavedSelection>()
        snapshot.domains.forEach { (storageKey, diagnostic) ->
            if (diagnostic !is org.lsposed.lsprivilege.plugin.host.StandardDomainDiagnostic.Valid) {
                diagnostics += "$storageKey: $diagnostic"
                return@forEach
            }
            val domain = diagnostic.stored.record
            val domainId = domain.hostDomainId
            fun unavailable(reference: StandardPublicationRef): String? = when {
                reference.installation !in domain.visibleFeatures -> "Exact publication is outside this domain"
                management == null -> "Feature management state is unavailable"
                reference.installation in management.withdrawn -> "Exact plugin installation was withdrawn"
                reference.installation !in management.enabled -> "Exact plugin installation is disabled"
                byPublication[reference]?.size != 1 -> "Exact publication or its declaration metadata is unavailable"
                else -> null
            }
            facts.filter { (reference, declaration, _) ->
                unavailable(reference) == null && declaration.kind == "contribution" &&
                    declaration.contract?.id in setOf("lsprivilege.attack", "lsprivilege.pluginUi")
            }.forEach { (reference, _, publication) ->
                entries += PluginEntryManagementEntry(selectionTarget(domainId, reference), publication, domain.executionDomain)
            }
            domain.selections.distinctBy { Triple(it.caller, it.contractKind, it.contractId) }.forEach { selection ->
                val contractPresent = facts.any { (reference, declaration, _) ->
                    unavailable(reference) == null && (declaration.contract?.kind ?: declaration.kind) == selection.contractKind &&
                        (declaration.contract?.id ?: declaration.id) == selection.contractId
                }
                val reason = unavailable(selection.caller) ?: if (!contractPresent) "The saved contract is unavailable in this domain"
                    else unavailable(selection.implementation)
                saved += PluginEntrySavedSelection(
                    selectionTarget(domainId, selection.caller, selection.contractKind, selection.contractId),
                    display(selection.caller), selection.contractKind, selection.contractId, display(selection.implementation), domain.executionDomain, reason)
            }
        }
        return PluginEntrySelectionDirectory(entries, saved, diagnostics)
    }

    internal fun preparePluginEntrySelection(target: PluginEntrySelectionTarget): PluginEntrySelectionInspection {
        val reference = target.publication()
        val prepared = prepareCaller(target.domainId, caller = reference)
        val runtime = prepared.runtime
        try {
            val plan = prepared.plan
            val inspection = if (target.kind == PluginEntrySelectionTargetKind.FUNCTION) {
                require(plan.caller.metadata.extensionPointId in setOf("lsprivilege.attack", "lsprivilege.pluginUi")) {
                    "The requested function is not a known Attack or PluginUi entry"
                }
                plan.inspectEntry(reference)
            } else null
            val audited = if (inspection != null) inspection.choices.filter {
                it.unavailable?.code != "MultipleSelectionNotEditable"
            } else {
                val kind = requireNotNull(target.contractKind)
                val id = requireNotNull(target.contractId)
                val saved = runtime.input.domain.record.selections.singleOrNull {
                    it.caller == reference && it.contractKind == kind && it.contractId == id
                } ?: error("The saved caller/contract selection no longer exists")
                listOf(plan.inspectSelection(reference, kind, id) ?: StandardSelectionChoice(
                    StandardOperationChoice(reference, kind, id, emptyList()), saved.implementation, null,
                    StandardBindingDiagnostic("ContractUnavailable", reference.toString(), "The saved contract has no current declaration")))
            }
            val choices = audited.map { audit -> PluginEntryChoice(audit.choice, capturedPublication(runtime, audit.choice.caller),
                audit.choice.candidates.map { capturedPublication(runtime, it) },
                audit.selected?.let { capturedPublication(runtime, it) },
                audit.selectionFailure?.takeIf { audit.selected != null }?.toString(), audit.unavailable?.toString()) }
            val editable = choices.filter { it.readOnlyReason == null && it.candidates.isNotEmpty() }
            val request = editable.takeIf { it.isNotEmpty() }?.let {
                PluginEntrySelectionRequest(StandardEntryPreparation.NeedsSelection(plan.hostDomainId, plan.revision, reference,
                    null, null, it.map { choice -> choice.source }), capturedPublication(runtime, reference), it)
            }
            val diagnostics = ((inspection?.preparation as? StandardEntryPreparation.Unavailable)?.diagnostics.orEmpty() +
                audited.mapNotNull { it.unavailable } + audited.mapNotNull { it.selectionFailure?.takeIf { _ -> it.selected != null } })
                .map { it.toString() }.distinct()
            val status = when (inspection?.preparation) {
                StandardEntryPreparation.Ready -> PluginEntryInspectionStatus.Ready
                is StandardEntryPreparation.NeedsSelection -> PluginEntryInspectionStatus.NeedsSelection
                is StandardEntryPreparation.Unavailable -> PluginEntryInspectionStatus.Unavailable
                null -> when {
                    audited.any { it.unavailable != null || it.selectionFailure != null && it.selected != null } -> PluginEntryInspectionStatus.Unavailable
                    audited.any { it.selected == null } -> PluginEntryInspectionStatus.NeedsSelection
                    else -> PluginEntryInspectionStatus.Ready
                }
            }
            return PluginEntrySelectionInspection(target, status, choices, request, diagnostics)
        } finally {
            runtime.close()
        }
    }

    private fun selectionTarget(domainId: String, reference: StandardPublicationRef, kind: String? = null, id: String? = null): PluginEntrySelectionTarget {
        val release = reference.installation.release
        return PluginEntrySelectionTarget(if (kind == null) PluginEntrySelectionTargetKind.FUNCTION else PluginEntrySelectionTargetKind.SAVED_SELECTION,
            domainId, release.groupId, release.artifactId, release.version, release.variant, reference.installation.archiveSha256,
            reference.bundleId, reference.bundleSha256, reference.kind, reference.declarationId, reference.publicationId, kind, id)
    }

    private fun capturedPublication(runtime: PluginRuntimeSet, reference: StandardPublicationRef): PluginEntryPublication {
        val feature = runtime.input.features.singleOrNull { it.installation == reference.installation }
        val bundle = feature?.bundles?.singleOrNull { it.id == reference.bundleId && it.sha256 == reference.bundleSha256 }
        val declaration = (bundle?.declarationState as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available)
            ?.declarations?.singleOrNull { it.kind == reference.kind && it.id == reference.declarationId &&
                it.publication?.publicationId == reference.publicationId }
        val presentation = feature?.bundles?.singleOrNull { it.id == "main" }?.description?.presentation
        return publicationView(reference, declaration?.contract?.id, presentation?.displayName, presentation?.versionName, presentation?.versionCode)
    }

    private fun publicationView(reference: StandardPublicationRef, contractId: String? = null,
        displayName: String? = null, versionName: String? = null, versionCode: Long? = null): PluginEntryPublication {
        val identity = org.lsposed.lsprivilege.plugin.host.projectIdentity(reference.installation.release, reference.installation.archiveSha256)
        return PluginEntryPublication(reference.snapshot(), ExactExtensionRef(
            org.lsposed.lsprivilege.plugin.host.projectModuleIdentity(identity, reference.bundleId, reference.bundleSha256),
            contractId ?: reference.declarationId, reference.declarationId), displayName ?: identity.release.artifactId,
            "${identity.release.groupId}:${identity.release.artifactId}", versionName ?: identity.release.version, versionCode)
    }

    internal fun selectEntryImplementations(request: PluginEntrySelectionRequest, selections: List<PluginEntrySelection>) {
        require(request.choices.all { it.readOnlyReason == null }) { "Read-only relations cannot be submitted" }
        require(selections.all { selected -> request.choices.any { it === selected.choice } }) {
            "Selection belongs to another entry request"
        }
        PluginManager(runtimeRoot()).selectEntryImplementations(request.preparation, selections.map { selected ->
            val choice = selected.choice.source
            org.lsposed.lsprivilege.plugin.host.StandardCallerSelection(choice.caller, choice.contractKind,
                choice.contractId, selected.implementation.publication)
        })
    }

    private fun publicationFor(exactRef: ExactExtensionRef): org.lsposed.lsprivilege.plugin.host.StandardPublicationRef {
        val identity = exactRef.module.plugin
        val installed = managementSnapshot().standardDistributions.single {
            it.archiveSha256 == identity.archiveSha256 && it.releases.any { release -> release.identity == identity.release }
        }
        val module = installed.declarationCatalog.single { it.release == identity.release }.modules.single {
            it.moduleId == exactRef.module.moduleId && it.bundle.sha256 == exactRef.module.contentSha256
        }
        val declaration = (module.state as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available)
            ?.declarations.orEmpty().single {
                it.kind == "contribution" && it.id == exactRef.extensionId && it.contract?.id == exactRef.extensionPointId && it.publication != null
            }
        return org.lsposed.lsprivilege.plugin.host.StandardPublicationRef(
            org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(identity.archiveSha256, identity.release),
            module.moduleId, module.bundle.sha256, declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId,
        )
    }

    fun reloadAfterActivationChange(runtime: PluginHostRuntime): PluginHostBootstrapState {
        runtime.close()
        return open()
    }

    fun open(): PluginHostBootstrapState {
        return openPreparedHost()
    }

    internal fun managementSnapshot(): org.lsposed.lsprivilege.plugin.host.PluginManagementSnapshot =
        PluginManager(runtimeRoot()).managementSnapshot()

    internal fun saveRepositoryConfig(input: org.lsposed.lsprivilege.PluginRepositoryConfigInput) {
        val manager = PluginManager(runtimeRoot())
        val current = manager.repositorySnapshot().repositories.singleOrNull { it.repositoryId == input.repositoryId }?.config
        val valid = current as? org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfigDiagnostic.Valid
        require(current == null || valid != null) { "Remove the invalid repository configuration before adding this source again" }
        require(input.expectedRevision != null || current == null) { "Repository ID already exists; open its configuration to edit it" }
        require(input.expectedRevision == valid?.revision) { "Repository configuration changed; reopen it before saving" }
        val keys = input.pinnedKeys.map { key ->
            org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryPinnedKey(key.keyId, key.publicKeyBase64)
        }
        val config = valid?.config?.copy(baseUrl = input.baseUrl, enabled = input.enabled, pinnedKeys = keys)
            ?: org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfig(
                repositoryId = input.repositoryId, baseUrl = input.baseUrl, enabled = input.enabled, pinnedKeys = keys,
            )
        val saved = manager.putRepositoryConfig(config, input.expectedRevision ?: 0L)
        require(saved is org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfigDiagnostic.Valid) {
            (saved as org.lsposed.lsprivilege.plugin.host.distribution.PluginRepositoryConfigDiagnostic.Invalid).diagnostic
        }
    }

    internal fun repositorySnapshot(): org.lsposed.lsprivilege.plugin.host.PluginRepositoryLocalSnapshot =
        PluginManager(runtimeRoot()).repositorySnapshot()

    internal fun deleteRepositoryConfig(repositoryId: String, expectedRevision: Long?) {
        PluginManager(runtimeRoot()).deleteRepositoryConfig(repositoryId, expectedRevision ?: 0L)
    }

    internal fun preparePluginInstallation(uri: String, isCanceled: () -> Boolean): org.lsposed.lsprivilege.plugin.host.PreparedPluginInstallation =
        org.lsposed.lsprivilege.plugin.host.PreparedPluginInstallation(listOf(PluginManager(runtimeRoot()).prepareInstallation(
            AndroidContentUriPluginArchiveSource(context.contentResolver, android.net.Uri.parse(uri)), isCanceled)))

    internal fun prepareBundledInstallation(isCanceled: () -> Boolean): org.lsposed.lsprivilege.plugin.host.PreparedPluginInstallation {
        val manager = PluginManager(runtimeRoot())
        val prepared = arrayListOf<org.lsposed.lsprivilege.plugin.host.distribution.PreparedPluginDistribution>()
        try {
            BundledPluginArchiveIndex.parse(context.assets.open("lsprivilege-plugins/index.json").bufferedReader().use { it.readText() })
                .forEach { asset ->
                    val source = object : org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSource {
                        override val fact = PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)
                        override val expectedLength: Long? = null
                        override val expectedSha256: String? = null
                        override fun openStream() = context.assets.open(asset)
                    }
                    prepared += manager.prepareInstallation(source, isCanceled)
                }
            return org.lsposed.lsprivilege.plugin.host.PreparedPluginInstallation(prepared)
        } catch (failure: Throwable) {
            prepared.asReversed().forEach { runCatching(it::close).onFailure(failure::addSuppressed) }
            throw failure
        }
    }

    internal fun installationCandidates(prepared: org.lsposed.lsprivilege.plugin.host.PreparedPluginInstallation):
        List<org.lsposed.lsprivilege.PluginInstallationCandidate> {
        val snapshot = managementSnapshot()
        val defaultDomain = (PluginManager(runtimeRoot()).standardDomain("default-app-uid") as?
            org.lsposed.lsprivilege.plugin.host.StandardDomainDiagnostic.Valid)?.stored?.record
        val state = when (val value = snapshot.standardFeatureManagement) {
            org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic.Missing -> org.lsposed.lsprivilege.plugin.host.FeatureManagementState()
            is org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic.Valid -> value.state
            is org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic.Corrupt -> error(value.reason)
        }
        fun description(distribution: org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution,
            identity: org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity) = distribution.bundleFor(identity.release,
                distribution.releases.single { it.identity == identity.release }.moduleIds.first()).description
        val installed = snapshot.standardDistributions.flatMap { distribution -> distribution.releases.map { release ->
            org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(distribution.archiveSha256, release.identity) to distribution
        } }.toMap()
        return prepared.inventory.flatMap { distribution -> distribution.releases.map { release ->
            val identity = org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(distribution.archiveSha256, release.identity)
            val model = description(distribution, identity)
            val existing = installed.filter { (old, archive) ->
                val incompleteReplacement = identity in installed && identity !in state.withdrawn && defaultDomain?.let { domain ->
                    old in domain.visibleFeatures || domain.caller?.installation == old || domain.configurations.keys.any { it.installation == old } ||
                        domain.selections.any { it.caller.installation == old || it.implementation.installation == old }
                } == true
                old != identity && (old !in state.withdrawn || incompleteReplacement) &&
                old.release.groupId == identity.release.groupId && old.release.artifactId == identity.release.artifactId &&
                old.release.variant == identity.release.variant && description(archive, old).target.platform == model.target.platform
            }.map { (old, archive) ->
                val previous = description(archive, old)
                org.lsposed.lsprivilege.PluginInstallationExisting(org.lsposed.lsprivilege.plugin.host.installationKey(old),
                    org.lsposed.lsprivilege.plugin.host.projectIdentity(old.release, old.archiveSha256),
                    previous.presentation.versionName ?: old.release.version, previous.presentation.versionCode,
                    if (old in state.withdrawn) identity in state.enabled else old in state.enabled, old in state.withdrawn)
            }.sortedBy { it.key }
            org.lsposed.lsprivilege.PluginInstallationCandidate(org.lsposed.lsprivilege.plugin.host.installationKey(identity),
                org.lsposed.lsprivilege.plugin.host.projectIdentity(identity.release, identity.archiveSha256),
                model.presentation.displayName ?: identity.release.artifactId, "${identity.release.groupId}:${identity.release.artifactId}",
                model.presentation.versionName ?: identity.release.version, model.presentation.versionCode, model.target.platform,
                distribution.source?.kind?.name ?: "UNKNOWN", distribution.source?.kind == PluginArchiveSourceKind.BUNDLED,
                identity in installed && identity !in state.withdrawn, identity in state.withdrawn, existing)
        } }
    }

    internal fun checkInstallation(prepared: org.lsposed.lsprivilege.plugin.host.PreparedPluginInstallation,
        choices: List<org.lsposed.lsprivilege.PluginInstallationSelection>, isCanceled: () -> Boolean):
        org.lsposed.lsprivilege.plugin.host.CheckedPluginInstallation {
        val all = (prepared.inventory + PluginManager(runtimeRoot()).distributionInventory()).flatMap { distribution -> distribution.releases.map {
            org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(distribution.archiveSha256, it.identity)
        } }.associateBy { org.lsposed.lsprivilege.plugin.host.installationKey(it) }
        val selected = choices.filter { it.selected }.map { choice -> org.lsposed.lsprivilege.plugin.host.FeatureInstallationChoice(
            all.getValue(choice.candidateKey), choice.replaceKey?.let(all::getValue), choice.enabled) }
        val parent = runtimeRoot().resolve("installation-checks")
        Files.createDirectories(parent)
        fun directory(): Path {
            if (isCanceled()) throw java.util.concurrent.CancellationException("Installation check canceled")
            return Files.createTempDirectory(parent, "check-")
        }
        return PluginManager(runtimeRoot()).checkInstallation(prepared, selected,
            validateMaterials = { input -> org.lsposed.lsprivilege.plugin.host.validateAndroidInstallationMaterials(input,
                directory(), context.codeCacheDir.toPath().resolve("plugin-dex"), androidPluginHostAbi()) },
            inspect = { input ->
                var result = emptyList<org.lsposed.lsprivilege.plugin.host.InstallationEntryFact>()
                org.lsposed.lsprivilege.plugin.host.inspectAndroidInstallation(input, directory(),
                    context.codeCacheDir.toPath().resolve("plugin-dex"), androidPluginHostAbi()) { plan ->
                    result = org.lsposed.lsprivilege.plugin.host.inspectInstallationEntries(plan, input.domain.record.selections)
                }
                result
            })
    }

    internal fun commitInstallation(checked: org.lsposed.lsprivilege.plugin.host.CheckedPluginInstallation,
        isCanceled: () -> Boolean) = PluginManager(runtimeRoot()).commitInstallation(checked, isCanceled)

    internal fun setPluginEnabled(key: String, enabled: Boolean) {
        val manager = PluginManager(runtimeRoot())
        manager.setFeatureGloballyEnabled(manager.identityForUiKey(key), enabled)
    }

    internal fun uninstallPlugin(key: String) {
        val manager = PluginManager(runtimeRoot())
        manager.requestFeatureUninstall(manager.identityForUiKey(key))
    }

    private fun PluginManager.identityForUiKey(key: String): org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity =
        managementSnapshot().standardDistributions.flatMap { installed ->
            installed.releases.map { org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(installed.archiveSha256, it.identity) }
        }.singleOrNull { "${it.release}:${it.archiveSha256}" == key }
            ?: error("The exact plugin installation is no longer available")

    internal fun importBundled() {
        val root = runtimeRoot()
        val manager = PluginManager(root)
        val archivePaths = BundledPluginArchiveIndex.parse(
            context.assets.open("lsprivilege-plugins/index.json").bufferedReader().use { it.readText() },
        )
        val archiveDirectory = context.cacheDir.toPath().resolve("plugin-bundle-imports")
        Files.createDirectories(archiveDirectory)
        val archives = mutableListOf<Path>()
        try {
            archivePaths.forEachIndexed { index, assetPath ->
                val destination = Files.createTempFile(archiveDirectory, "bundle-$index-", ".zip")
                try {
                    context.assets.open(assetPath).use { input ->
                        Files.newOutputStream(destination).use(input::copyTo)
                    }
                    archives.add(destination)
                    manager.importBundledDistribution(
                        PathPluginArchiveSource(destination, PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)),
                    )
                } catch (failure: Throwable) {
                    Files.deleteIfExists(destination)
                    throw failure
                }
            }
        } finally {
            archives.forEach(Files::deleteIfExists)
        }
    }

    internal fun openPreparedHost(): PluginHostBootstrapState {
        val prepared = try {
            prepareCaller("default-app-uid")
        } catch (error: org.lsposed.lsprivilege.plugin.host.StandardPreparationException) {
            if (error.code in setOf(org.lsposed.lsprivilege.plugin.host.StandardPreparationFailureCode.CALLER_NOT_SELECTED,
                    org.lsposed.lsprivilege.plugin.host.StandardPreparationFailureCode.DOMAIN_MISSING))
                return PluginHostBootstrapState.NoCallerSelected
            return PluginHostBootstrapState.Unavailable("${error.code}: ${error.message}")
        }
        val opened = openPreparedRuntime(prepared)
        return if (opened.activation == null) PluginHostBootstrapState.NoAttackSelected(opened) else PluginHostBootstrapState.Ready(opened)
    }

    private fun openPreparedRuntime(prepared: PluginRuntimeSet.Companion.PreparedCaller): PluginHostRuntime {
        val runtime = prepared.runtime
        var data: PluginDataRuntime? = null
        var attacks: AttackRuntimeHost? = null
        try {
            val openedData = runtime.openDataRuntime(documentIo).also { data = it }
            val coordinator = runtime.runCoordinator(openedData, runtimeRoot().resolve("runs"), runLauncher)
            val domain = runtime.input.domain.record
            val openedAttacks = runtime.openAttackHost(openedData, coordinator, domain.hostDomainId, domain.executionDomain).also { attacks = it }
            val selected = prepared.plan.caller.takeIf { it.metadata.extensionPointId == "lsprivilege.attack" }
            val activation = selected?.let { openedAttacks.defaultActivationRecord(it.exactReference, domain.hostDomainId, domain.executionDomain) }
            val opened = PluginHostRuntime(runtime, openedData, coordinator, openedAttacks, activation, documentIo.requests)
            return opened
        } catch (error: Throwable) {
            listOfNotNull(attacks, data, runtime).forEach { owner -> runCatching(owner::close).onFailure(error::addSuppressed) }
            throw error
        }
    }

    /** Capture and loading use the same installed Host store as management and bundled import. */
    internal fun prepareCaller(
        hostDomainId: String,
        environment: PluginRuntimeEnvironment = PluginRuntimeEnvironment(
            localeSource.locale, { name -> LogManager.getLogger(name) },
            contextRoot = runtimeRoot().resolve("plugin-context"),
            preferencesStoreFactory = ::androidPluginPreferencesStore,
            settingsStorageRoot = requireNotNull(context.getExternalFilesDir(null)) {
                "Plugin Settings/Storage directory is unavailable"
            }.toPath().resolve("plugin-state"),
        ),
        caller: org.lsposed.lsprivilege.plugin.host.StandardPublicationRef? = null,
        expectedRevision: Long? = null,
    ): PluginRuntimeSet.Companion.PreparedCaller {
        val manager = PluginManager(runtimeRoot())
        val input = manager.captureStandardPreparation(hostDomainId, expectedRevision, caller)
        return prepareCaptured(manager, input, environment)
    }

    private fun prepareCaptured(
        manager: PluginManager,
        input: org.lsposed.lsprivilege.plugin.host.StandardPreparationInput,
        environment: PluginRuntimeEnvironment,
    ): PluginRuntimeSet.Companion.PreparedCaller {
        val parent = runtimeRoot().resolve("prepared")
        Files.createDirectories(parent)
        val directory = Files.createTempDirectory(parent, "caller-")
        val retention = org.lsposed.lsprivilege.plugin.host.PluginMaterialRetention(directory.toFile())
        try {
            val temporaryRoot = environment.settingsStorageRoot?.let { root ->
                val temporary = root.resolve("temporary")
                org.lsposed.lsprivilege.plugin.host.createNoFollowDirectories(
                    requireNotNull(root.parent), root.fileName.resolve("temporary"))
                Files.createDirectory(temporary.resolve(java.util.UUID.randomUUID().toString())).also {
                    retention.retainDirectory(it.toFile())
                }
            }
            val copies = arrayListOf<org.lsposed.lsprivilege.plugin.host.StandardBundleCopy>()
            manager.copyStandardPreparation(input, directory, copies::add)
            return prepareAndroidCaller(input, copies, directory.resolve("archives"), retention,
                context.codeCacheDir.toPath().resolve("plugin-dex"), androidPluginHostAbi(),
                environment.copy(temporaryRoot = temporaryRoot ?: environment.temporaryRoot), compatibility())
        } catch (failure: Throwable) {
            runCatching(retention::close).onFailure(failure::addSuppressed)
            throw failure
        }
    }

    private fun compatibility(): HostCompatibility = androidPluginHostCompatibility()

    private fun runtimeRoot(): Path = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
}

internal fun androidPluginHostCompatibility(): HostCompatibility = HostCompatibility(
    PlatformModel.ANDROID,
    when (androidPluginHostAbi()) {
        "arm64-v8a" -> ArchitectureModel.ARM64
        "x86_64" -> ArchitectureModel.X86_64
        "armeabi-v7a" -> ArchitectureModel.ARMV7
        "x86" -> ArchitectureModel.X86
        else -> error("Android runtime exposes no supported plugin architecture")
    },
    Build.VERSION.SDK_INT,
    PluginApi.MAJOR,
    PluginApi.MINOR,
)

/** Native selection follows this process, not the device's preferred 64-bit ABI. */
internal fun androidPluginHostAbi(): String =
    (if (android.os.Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS)
        .firstOrNull() ?: error("Android process exposes no supported plugin ABI")
