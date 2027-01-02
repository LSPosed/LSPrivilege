package org.lsposed.lsprivilege

import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.PluginReleaseIdentity
import org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity
import org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation
import org.lsposed.lsprivilege.plugin.host.StandardOperationChoice
import org.lsposed.lsprivilege.plugin.host.StandardPublicationRef

/** A presentation of the original Host request, with no UI-owned selection keys. */
class PluginEntrySelectionRequest internal constructor(
    internal val preparation: StandardEntryPreparation.NeedsSelection,
    val entry: PluginEntryPublication,
    choices: List<PluginEntryChoice>,
) {
    val choices: List<PluginEntryChoice> = java.util.Collections.unmodifiableList(choices.toList())
    val domainId: String get() = preparation.hostDomainId
    val revision: Long get() = preparation.revision
}

class PluginEntryChoice internal constructor(
    internal val source: StandardOperationChoice,
    val caller: PluginEntryPublication,
    candidates: List<PluginEntryPublication>,
    val selected: PluginEntryPublication? = null,
    val selectionUnavailableReason: String? = null,
    val readOnlyReason: String? = null,
) {
    val candidates: List<PluginEntryPublication> = java.util.Collections.unmodifiableList(candidates.toList())
    val contractKind: String get() = source.contractKind
    val contractId: String get() = source.contractId
}

class PluginEntryPublication internal constructor(
    internal val publication: StandardPublicationRef,
    val exactRef: ExactExtensionRef,
    val pluginName: String,
    val coordinate: String,
    val versionName: String,
    val versionCode: Long?,
) {
    val declarationId: String get() = publication.declarationId
    val publicationId: String get() = publication.publicationId
}

/** One draft decision; only the explicit whole-request submit writes Host selections. */
data class PluginEntrySelection(val choice: PluginEntryChoice, val implementation: PluginEntryPublication)

@kotlinx.serialization.Serializable
enum class PluginEntrySelectionTargetKind { FUNCTION, SAVED_SELECTION }

/** Exact scalar navigation identity; no runtime, Class or pending request is persisted. */
@kotlinx.serialization.Serializable
data class PluginEntrySelectionTarget(
    val kind: PluginEntrySelectionTargetKind,
    val domainId: String,
    val authorPackage: String,
    val groupPackage: String,
    val id: String,
    val versionCode: Long,
    val contractHash: String,
    val moduleId: String = "",
    val declarationKind: String = "",
    val declarationId: String = "",
    val publicationId: String = "",
    val contractKind: String? = null,
    val contractId: String? = null,
) {
    internal fun installation() = InstalledFeatureIdentity( PluginReleaseIdentity(authorPackage, groupPackage, id, versionCode, contractHash))
    internal fun publication() = StandardPublicationRef(
        installation(),
        moduleId, declarationKind, declarationId, publicationId,
    )
}

data class PluginEntryManagementEntry(
    val target: PluginEntrySelectionTarget,
    val entry: PluginEntryPublication,
    val executionDomain: ExecutionDomain,
)

data class PluginEntrySavedSelection(
    val target: PluginEntrySelectionTarget,
    val caller: PluginEntryPlugin,
    val contractKind: String,
    val contractId: String,
    val implementations: List<PluginEntryPublication>,
    val executionDomain: ExecutionDomain,
    val unavailableReason: String? = null,
)

data class PluginEntryPlugin(
    val identity: org.lsposed.lsprivilege.plugin.api.PluginIdentity,
    val pluginName: String,
    val versionName: String,
    val versionCode: Long?,
) {
    val coordinate: String get() = "${identity.release.authorPackage}:${identity.release.groupPackage}:${identity.release.id}"
}

data class PluginEntrySelectionDirectory(
    val knownEntries: List<PluginEntryManagementEntry> = emptyList(),
    val savedSelections: List<PluginEntrySavedSelection> = emptyList(),
    val diagnostics: List<String> = emptyList(),
)

enum class PluginEntryInspectionStatus { Ready, NeedsSelection, Unavailable }

data class PluginEntrySelectionInspection(
    val target: PluginEntrySelectionTarget,
    val status: PluginEntryInspectionStatus,
    val choices: List<PluginEntryChoice> = emptyList(),
    val request: PluginEntrySelectionRequest? = null,
    val diagnostics: List<String> = emptyList(),
)
