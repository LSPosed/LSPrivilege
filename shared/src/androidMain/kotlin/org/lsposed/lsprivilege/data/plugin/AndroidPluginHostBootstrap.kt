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
    suspend fun closeAndJoin() = kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) { close() }

    override fun close() {
        org.lsposed.lsprivilege.plugin.host.requireBackgroundAttackClose()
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
                previous.visibleFeatures, selected.publication, previous.selections),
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
            installed.declarationCatalog.filter { catalog -> snapshot.standardPlugins[org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(catalog.release)]?.directory == installed.directory }.flatMap { catalog ->
                val identity = org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity( catalog.release)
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
                                org.lsposed.lsprivilege.plugin.host.projectIdentity(catalog.release), module.moduleId),
                            "lsprivilege.attack", declaration.id), declaration.name.ifBlank { declaration.id }, declaration.description) }
                }
            }
        }
    }

    internal fun prepareAttack(runtime: PluginHostRuntime?, exactRef: ExactExtensionRef): PluginHostRuntime {
        require(exactRef.extensionPointId == "lsprivilege.attack") { "Selected publication is not an Attack" }
        val hostDomainId = runtime?.runtime?.input?.domain?.record?.hostDomainId ?: "default-app-uid"
        // A new selection captures the current domain; commit still checks that captured revision.
        return openPreparedRuntime(prepareCaller(hostDomainId, exactCaller = exactRef))
    }

    internal fun openPluginUi(exactRef: ExactExtensionRef): PluginUiOpenResult {
        require(exactRef.extensionPointId == "lsprivilege.pluginUi") { "Selected publication is not a PluginUi" }
        val prepared = prepareCaller("default-app-uid", exactCaller = exactRef)
        try {
            prepared.runtime.openDataRuntime(documentIo)
            return try {
                PluginUiOpenResult.Ready(PreparedPluginUi(
                    PluginUiEntry(exactRef, exactRef.extensionId),
                    prepared.create(org.lsposed.lsprivilege.plugin.api.host.extensionpoint.pluginui.PluginUi::class.java),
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
            installed.declarationCatalog.filter { catalog -> snapshot.management.standardPlugins[org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(catalog.release)]?.directory == installed.directory }.flatMap { catalog -> catalog.modules.flatMap { module ->
                val state = module.state as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available
                state?.declarations.orEmpty().mapNotNull { declaration -> declaration.publication?.let { publication ->
                    val reference = StandardPublicationRef(
                        org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity( catalog.release),
                        module.moduleId, declaration.kind, declaration.id, publication.publicationId)
                    val presentation = installed.bundleFor(catalog.release, "main").description.presentation
                    Triple(reference, declaration, publicationView(reference, declaration.contract?.id,
                        presentation.displayName, presentation.versionName, presentation.versionCode))
                } }
            } }
        }
        val byPublication = facts.distinctBy { it.first }.groupBy { it.first }
        diagnostics += management?.diagnostics.orEmpty().values
        diagnostics += management?.unavailableEntries.orEmpty().map { "${it.section}: ${it.detail}" }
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
            diagnostics += domain.unavailableEntries.map { "$storageKey/${it.section}: ${it.detail}" }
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
            domain.selections.groupBy { Triple(it.caller, it.contractKind, it.contractId) }.forEach { (_, selections) ->
                val selection = selections.first()
                val requester = selection.caller
                val identity = org.lsposed.lsprivilege.plugin.host.projectIdentity(requester.release)
                val installed = snapshot.management.standardPlugins[requester]
                val presentation = installed?.bundleFor(requester.release, "main")?.description?.presentation
                val contractPresent = facts.any { (reference, declaration, _) ->
                    unavailable(reference) == null && (declaration.contract?.kind ?: declaration.kind) == selection.contractKind &&
                        (declaration.contract?.id ?: declaration.id) == selection.contractId
                }
                val implementations = selections.map { it.implementation }.distinct()
                val reason = when {
                    requester !in domain.visibleFeatures -> "Exact plugin is outside this domain"
                    management == null -> "Feature management state is unavailable"
                    requester in management.withdrawn -> "Exact plugin installation was withdrawn"
                    requester !in management.enabled -> "Exact plugin installation is disabled"
                    installed == null -> "Exact plugin installation is unavailable"
                    implementations.size > 1 -> "Conflicting previous choices require one selection for this plugin"
                    !contractPresent -> "The saved contract is unavailable in this domain"
                    else -> unavailable(implementations.single())
                }
                saved += PluginEntrySavedSelection(
                    PluginEntrySelectionTarget(PluginEntrySelectionTargetKind.SAVED_SELECTION, domainId,
                        requester.release.authorPackage, requester.release.groupPackage, requester.release.id, requester.release.versionCode, requester.release.contractHash,
                        contractKind = selection.contractKind, contractId = selection.contractId),
                    org.lsposed.lsprivilege.PluginEntryPlugin(identity, presentation?.displayName ?: requester.release.id,
                        presentation?.versionName ?: requester.release.versionCode.toString(), presentation?.versionCode),
                    selection.contractKind, selection.contractId, implementations.map(::display), domain.executionDomain, reason)
            }
        }
        return PluginEntrySelectionDirectory(entries, saved, diagnostics)
    }

    internal fun preparePluginEntrySelection(target: PluginEntrySelectionTarget): PluginEntrySelectionInspection {
        val anchor = if (target.kind == PluginEntrySelectionTargetKind.SAVED_SELECTION) savedSelectionPreparationAnchor(target) else null
        val prepared = prepareCaller(target.domainId,
            caller = anchor?.first ?: target.publication(), expectedRevision = anchor?.second)
        val runtime = prepared.runtime
        try {
            val plan = prepared.plan
            var reference = plan.caller.publication
            val localSelectionDiagnostics = arrayListOf<String>()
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
                val saved = runtime.input.domain.record.selections.filter {
                    it.caller == target.installation() && it.contractKind == kind && it.contractId == id
                }
                require(saved.isNotEmpty()) { "The saved plugin/contract selection no longer exists" }
                val inspected = plan.providers.filter { it.publication.installation == target.installation() }
                    .sortedByDescending { it.hasKnownUse(kind, id) }
                    .mapNotNull { plan.inspectSelection(it.publication, kind, id) }
                inspected.forEach { consumer ->
                    listOfNotNull(consumer.unavailable, consumer.selectionFailure).forEach { diagnostic ->
                        localSelectionDiagnostics += "${consumer.choice.caller}: $diagnostic"
                    }
                }
                val valid = inspected.filter { it.unavailable == null && it.choice.candidates.isNotEmpty() }
                val first = valid.firstOrNull()?.let { selected ->
                    if (valid.any { it.choice.candidates.toSet() != selected.choice.candidates.toSet() }) selected.copy(
                        unavailable = StandardBindingDiagnostic("ClassSpaceMismatch", target.installation().toString(),
                            "Available module contract views have different exact candidate sets")) else selected
                } ?: inspected.firstOrNull()
                first?.let { reference = it.choice.caller }
                listOf(first
                    ?: StandardSelectionChoice(StandardOperationChoice(reference, kind, id, emptyList()),
                        saved.map { it.implementation }.distinct().singleOrNull(), null,
                        StandardBindingDiagnostic("ContractUnavailable", target.installation().toString(), "The saved contract has no current module view")))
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
                .map { it.toString() }.plus(localSelectionDiagnostics).distinct()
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

    private fun savedSelectionPreparationAnchor(target: PluginEntrySelectionTarget): Pair<StandardPublicationRef, Long> {
        val snapshot = PluginManager(runtimeRoot()).selectionManagementSnapshot()
        val stored = (snapshot.domains["${target.domainId}.json"] as? org.lsposed.lsprivilege.plugin.host.StandardDomainDiagnostic.Valid)?.stored
            ?: error("The saved selection domain is unavailable")
        val requester = target.installation()
        require(stored.record.selections.any { it.caller == requester && it.contractKind == target.contractKind &&
            it.contractId == target.contractId }) { "The saved plugin/contract selection no longer exists" }
        val state = (snapshot.management.standardFeatureManagement as? org.lsposed.lsprivilege.plugin.host.FeatureManagementDiagnostic.Valid)?.state
            ?: error("The saved selection management state is unavailable")
        require(requester in stored.record.visibleFeatures && requester in state.enabled && requester !in state.withdrawn) {
            "The saved selection requester is not eligible in this domain"
        }
        val declarations = snapshot.management.standardDistributions.flatMap { distribution ->
            distribution.declarationCatalog.filter { catalog -> snapshot.management.standardPlugins[org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity(catalog.release)]?.directory == distribution.directory }.flatMap { catalog -> catalog.modules.flatMap { module ->
                (module.state as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available)
                    ?.declarations.orEmpty().map { declaration ->
                        Triple(org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity( catalog.release), module, declaration)
                    }
            } }
        }
        val types = declarations.map { it.third }.filter {
            (it.contract?.kind ?: it.kind) == target.contractKind && (it.contract?.id ?: it.id) == target.contractId
        }.map { it.contract?.type ?: it.type }.toSet()
        val own = declarations.filter { it.first == requester && it.third.publication != null &&
            (it.third.contract?.kind == "extension-point" || stored.record.executionDomain.name in it.third.domains ||
                it.third.callables.any { callable -> stored.record.executionDomain.name in callable.domains }) }
        val referenced = own.filter { (_, _, declaration) -> declaration.operationEntries.any { entry ->
            entry.requests.any { it.type in types }
        } }
        // Opening exact metadata has no business construction; constructor consumers are confirmed in the prepared plan.
        val (_, module, declaration) = referenced.ifEmpty { own }.minByOrNull {
            listOf(it.second.moduleId, it.third.kind, it.third.id, it.third.publication!!.publicationId).joinToString("|")
        } ?: error("The saved selection requester has no current publication")
        return StandardPublicationRef(requester, module.moduleId, declaration.kind, declaration.id,
            requireNotNull(declaration.publication).publicationId) to stored.revision
    }

    private fun selectionTarget(domainId: String, reference: StandardPublicationRef, kind: String? = null, id: String? = null): PluginEntrySelectionTarget {
        val release = reference.installation.release
        return PluginEntrySelectionTarget(if (kind == null) PluginEntrySelectionTargetKind.FUNCTION else PluginEntrySelectionTargetKind.SAVED_SELECTION,
            domainId, release.authorPackage, release.groupPackage, release.id, release.versionCode, release.contractHash,
            reference.bundleId, reference.kind, reference.declarationId, reference.publicationId, kind, id)
    }

    private fun capturedPublication(runtime: PluginRuntimeSet, reference: StandardPublicationRef): PluginEntryPublication {
        val feature = runtime.input.features.singleOrNull { it.installation == reference.installation }
        val bundle = feature?.bundles?.singleOrNull { it.id == reference.bundleId }
        val declaration = (bundle?.declarationState as? org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available)
            ?.declarations?.singleOrNull { it.kind == reference.kind && it.id == reference.declarationId &&
                it.publication?.publicationId == reference.publicationId }
        val presentation = feature?.bundles?.singleOrNull { it.id == "main" }?.description?.presentation
        return publicationView(reference, declaration?.contract?.id, presentation?.displayName, presentation?.versionName, presentation?.versionCode)
    }

    private fun publicationView(reference: StandardPublicationRef, contractId: String? = null,
        displayName: String? = null, versionName: String? = null, versionCode: Long? = null): PluginEntryPublication {
        val identity = org.lsposed.lsprivilege.plugin.host.projectIdentity(reference.installation.release)
        return PluginEntryPublication(reference.snapshot(), ExactExtensionRef(
            org.lsposed.lsprivilege.plugin.host.projectModuleIdentity(identity, reference.bundleId),
            contractId ?: reference.declarationId, reference.declarationId), displayName ?: identity.release.id,
            "${identity.release.authorPackage}:${identity.release.groupPackage}:${identity.release.id}", versionName ?: identity.release.versionCode.toString(), versionCode)
    }

    internal fun selectEntryImplementations(request: PluginEntrySelectionRequest, selections: List<PluginEntrySelection>) {
        require(request.choices.all { it.readOnlyReason == null }) { "Read-only relations cannot be submitted" }
        require(selections.all { selected -> request.choices.any { it === selected.choice } }) {
            "Selection belongs to another entry request"
        }
        PluginManager(runtimeRoot()).selectEntryImplementations(request.preparation, selections.map { selected ->
            val choice = selected.choice.source
            org.lsposed.lsprivilege.plugin.host.StandardCallerSelection(choice.caller.installation, choice.contractKind,
                choice.contractId, selected.implementation.publication)
        })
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
        val installed = snapshot.standardPlugins
        return prepared.inventory.flatMap { distribution -> distribution.releases.map { release ->
            val identity = org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity( release.identity)
            val model = description(distribution, identity)
            val existing = installed.filter { (old, archive) ->
                val incompleteReplacement = identity in installed && identity !in state.withdrawn && defaultDomain?.let { domain ->
                    old in domain.visibleFeatures || domain.caller?.installation == old ||
                        domain.selections.any { it.caller == old || it.implementation.installation == old }
                } == true
                (old !in state.withdrawn || incompleteReplacement) &&
                old.release.groupPackage == identity.release.groupPackage && old.release.id == identity.release.id &&
                old.release.authorPackage == identity.release.authorPackage && description(archive, old).target.platform == model.target.platform
            }.map { (old, archive) ->
                val previous = description(archive, old)
                org.lsposed.lsprivilege.PluginInstallationExisting(org.lsposed.lsprivilege.plugin.host.installationKey(old),
                    org.lsposed.lsprivilege.plugin.host.projectIdentity(old.release),
                    previous.presentation.versionName ?: old.release.versionCode.toString(), previous.presentation.versionCode,
                    if (old in state.withdrawn) identity in state.enabled else old in state.enabled, old in state.withdrawn)
            }.sortedBy { it.key }
            org.lsposed.lsprivilege.PluginInstallationCandidate(org.lsposed.lsprivilege.plugin.host.installationKey(identity),
                org.lsposed.lsprivilege.plugin.host.projectIdentity(identity.release),
                model.presentation.displayName ?: identity.release.id, "${identity.release.authorPackage}:${identity.release.groupPackage}:${identity.release.id}",
                model.presentation.versionName ?: identity.release.versionCode.toString(), model.presentation.versionCode, model.target.platform,
                distribution.source?.kind?.name ?: "UNKNOWN", distribution.source?.kind == PluginArchiveSourceKind.BUNDLED,
                identity in installed && identity !in state.withdrawn, identity in state.withdrawn, existing)
        } }.distinctBy { it.key }
    }

    internal fun checkInstallation(prepared: org.lsposed.lsprivilege.plugin.host.PreparedPluginInstallation,
        choices: List<org.lsposed.lsprivilege.PluginInstallationSelection>, isCanceled: () -> Boolean):
        org.lsposed.lsprivilege.plugin.host.CheckedPluginInstallation {
        val all = (prepared.inventory + PluginManager(runtimeRoot()).distributionInventory()).flatMap { distribution -> distribution.releases.map {
            org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity( it.identity)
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
        if (key.startsWith("invalid:")) manager.removeRejectedDistribution(key.removePrefix("invalid:"))
        else manager.requestFeatureUninstall(manager.identityForUiKey(key))
    }

    private fun PluginManager.identityForUiKey(key: String): org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity =
        managementSnapshot().standardDistributions.flatMap { installed ->
            installed.releases.map { org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity( it.identity) }
        }.distinct().singleOrNull { org.lsposed.lsprivilege.plugin.host.installationKey(it) == key }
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
        exactCaller: ExactExtensionRef? = null,
    ): PluginRuntimeSet.Companion.PreparedCaller {
        val manager = PluginManager(runtimeRoot())
        val input = manager.captureStandardPreparation(hostDomainId, expectedRevision, caller, exactCaller)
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
