package org.lsposed.lsprivilege

import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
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
) {
    val declarationId: String get() = publication.declarationId
    val publicationId: String get() = publication.publicationId
}

/** One draft decision; only the explicit whole-request submit writes Host selections. */
data class PluginEntrySelection(val choice: PluginEntryChoice, val implementation: PluginEntryPublication)
