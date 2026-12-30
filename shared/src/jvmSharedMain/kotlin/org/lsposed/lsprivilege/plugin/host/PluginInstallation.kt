package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.host.distribution.*

internal class PreparedPluginInstallation(val distributions: List<PreparedPluginDistribution>) : AutoCloseable {
    val inventory get() = distributions.map { it.content }
    override fun close() {
        val failures = arrayListOf<Throwable>()
        distributions.asReversed().forEach { runCatching(it::close).onFailure(failures::add) }
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("Installation materials failed to close", failures)
    }
}

internal data class FeatureInstallationChoice(val target: InstalledFeatureIdentity,
    val replace: InstalledFeatureIdentity?, val enabled: Boolean)

internal data class InstallationDomainFacts(val revision: Long, val domain: String, val executionDomain: String,
    val visible: Set<InstalledFeatureIdentity>, val caller: StandardPublicationRef?,
    val configurations: Map<StandardPublicationRef, String>, val selections: List<StandardCallerSelection>)

internal data class InstallationStateFacts(val materials: Set<List<String>>, val management: FeatureManagementState,
    val domains: Map<String, InstallationDomainFacts>, val corruptDomains: Map<String, String>)

internal data class InstallationDeclarationChange(val plugin: InstalledFeatureIdentity, val kind: String, val id: String,
    val change: String, val before: String?, val after: String?)

internal data class InstallationEntryFact(val publication: StandardPublicationRef, val entry: String,
    val contract: String?, val status: String, val detail: String, val contributions: List<StandardPublicationRef> = emptyList())

internal data class InstallationImpact(val plugin: InstalledFeatureIdentity, val domain: String, val entry: String,
    val contract: String?, val status: String, val before: String?, val after: String)

internal data class CheckedPluginInstallation(
    val prepared: PreparedPluginInstallation,
    val choices: List<FeatureInstallationChoice>,
    val facts: InstallationStateFacts,
    val declarations: List<InstallationDeclarationChange>,
    val dependencies: List<InstallationDeclarationChange>,
    val impacts: List<InstallationImpact>,
    val materialFailures: Map<InstalledFeatureIdentity, String>,
    val checkedEntries: Int,
)

internal data class FeatureInstallationResult(val target: InstalledFeatureIdentity, val completed: Boolean,
    val published: Boolean, val enabled: Boolean, val inDefaultDomain: Boolean, val diagnostic: String?)

internal class InstallationStateChangedException : IllegalStateException("Plugin state changed; check installation again")

internal fun installationKey(identity: InstalledFeatureIdentity): String = "${identity.release}:${identity.archiveSha256}"

internal fun installationStateFacts(inventory: List<InstalledPluginDistribution>, management: FeatureManagementState,
    domains: Map<String, StandardDomainDiagnostic>): InstallationStateFacts = InstallationStateFacts(
    inventory.flatMap { distribution -> distribution.releases.map { release ->
        listOf(distribution.archiveSha256, distribution.archiveLength.toString(), release.identity.toString(),
            sha256(release.pluginConfBytes)) + distribution.bundles.filter { it.description.release.let { value ->
                value.group == release.identity.groupId && value.artifact == release.identity.artifactId &&
                    value.version == release.identity.version && value.variant == release.identity.variant
            } }.flatMap { listOf(it.moduleId, it.sha256, it.size.toString()) }
    } }.toSet(), management,
    domains.mapNotNull { (key, diagnostic) -> (diagnostic as? StandardDomainDiagnostic.Valid)?.stored?.let { stored ->
        val record = stored.record
        key to InstallationDomainFacts(stored.revision, record.hostDomainId, record.executionDomain.name,
            record.visibleFeatures, record.caller, record.configurations.mapValues { it.value.toString() }, record.selections)
    } }.toMap(), domains.mapNotNull { (key, value) -> (value as? StandardDomainDiagnostic.Corrupt)?.let { key to it.reason } }.toMap(),
)

internal fun installationDeclarations(distribution: InstalledPluginDistribution, identity: InstalledFeatureIdentity):
    Map<List<String>, StaticPluginDeclaration> = distribution.declarationCatalog.single { it.release == identity.release }
    .modules.flatMap { module -> (module.state as? DeclarationCatalogState.Available)?.declarations.orEmpty().map {
        listOf(module.moduleId, it.kind, it.id, it.publication?.publicationId.orEmpty()) to it
    } }.toMap()

internal fun installationDeclarationChanges(target: InstalledFeatureIdentity, before: InstalledPluginDistribution?,
    previous: InstalledFeatureIdentity?, after: InstalledPluginDistribution): List<InstallationDeclarationChange> {
    val old = if (before != null && previous != null) installationDeclarations(before, previous) else emptyMap()
    val new = installationDeclarations(after, target)
    return (old.keys + new.keys).distinct().mapNotNull { key ->
        val first = old[key]
        val last = new[key]
        if (first == last) null else InstallationDeclarationChange(target, key[1], key[2],
            if (first == null) "added" else if (last == null) "removed" else "changed", first?.toString(), last?.toString())
    }
}

/** Only entry facts already used by StandardBindingPlan are inspected; no business definitions are created. */
internal fun inspectInstallationEntries(plan: StandardBindingPlan,
    savedSelections: List<StandardCallerSelection> = emptyList()): List<InstallationEntryFact> = (plan.providers.flatMap { routes ->
    val entries = routes.operationEntries.filter { it.name != "<construction>" }
    val missing = if (entries.isEmpty()) listOf(InstallationEntryFact(routes.publication, "<entry facts>", null,
        "Unknown", "No callable entry reference facts are available")) else emptyList()
    val inspected = entries.flatMap { entry ->
        val inspection = plan.inspectEntry(routes.publication, entry.name, entry.descriptor)
        val entryName = entry.name + entry.descriptor
        val results = when (val value = inspection.preparation) {
            StandardEntryPreparation.Ready -> listOf(InstallationEntryFact(routes.publication, entryName, null, "Ready", "No known preparation failure"))
            is StandardEntryPreparation.NeedsSelection -> value.choices.map { choice -> InstallationEntryFact(routes.publication,
                entryName, "${choice.contractKind}:${choice.contractId}", "NeedsSelection", "Choose an exact plugin: ${choice.candidates}") }
            is StandardEntryPreparation.Unavailable -> value.diagnostics.map { diagnostic -> InstallationEntryFact(routes.publication,
                entryName, diagnostic.contractId?.let { "${diagnostic.contractKind}:$it" },
                when (diagnostic.code) {
                    "UnknownOperationRequirement", "ContractMetadataUnavailable", "EntryFactsUnavailable" -> "Unknown"
                    "SelectedPublicationUnavailable" -> "NeedsSelection"
                    else -> "Unavailable"
                },
                diagnostic.toString()) }
        }
        val collections = routes.collectionKeys.map { (parameter, keys) ->
            val point = routes.metadata.dependencies.single { it.parameter == parameter }.point
            InstallationEntryFact(routes.publication, entryName,
            "extension-point:$point", "Contributions", "Exact contribution set", keys.map { key ->
                plan.providers.single { it.exactKey == key }.publication
            }) }
        results + collections
    }
    missing + inspected
} + savedSelections.mapNotNull { saved ->
    if (plan.providers.none { it.publication == saved.caller }) return@mapNotNull null
    val inspected = plan.inspectSelection(saved.caller, saved.contractKind, saved.contractId)
    val failure = inspected?.selectionFailure
    val status = when (failure?.code) {
        null -> if (inspected == null) "Unknown" else "Ready"
        "SelectedPublicationUnavailable" -> "NeedsSelection"
        "UnknownOperationRequirement", "ContractMetadataUnavailable", "EntryFactsUnavailable" -> "Unknown"
        else -> "Unavailable"
    }
    InstallationEntryFact(saved.caller, "<saved selection>", "${saved.contractKind}:${saved.contractId}", status,
        failure?.toString() ?: if (inspected == null) "Saved contract has no inspectable selection facts" else "Exact selected publication: ${saved.implementation}")
}).distinct()
