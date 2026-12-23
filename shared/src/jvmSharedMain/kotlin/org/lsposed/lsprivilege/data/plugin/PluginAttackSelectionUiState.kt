package org.lsposed.lsprivilege.data.plugin

import org.lsposed.lsprivilege.plugin.host.PackageExtensionRef as ExactExtensionRef
import org.lsposed.lsprivilege.plugin.host.AttackRuntimeEntry

internal fun singleAttackForFirstActivation(entries: List<AttackRuntimeEntry>): AttackRuntimeEntry? =
    entries.singleOrNull()

/** Exact candidates shown while the Host has a loaded runtime but no saved Attack activation. */
internal data class PluginAttackSelectionUiState(
    val entries: List<AttackRuntimeEntry>,
) {
    val isEmpty: Boolean get() = entries.isEmpty()

    fun requireCandidate(ref: ExactExtensionRef): AttackRuntimeEntry =
        entries.singleOrNull { it.exactRef == ref }
            ?: error("selected Attack is not one of the displayed exact candidates")

    fun label(entry: AttackRuntimeEntry): String {
        requireCandidate(entry.exactRef)
        val plugin = entry.exactRef.plugin
        return "${entry.id} · ${plugin.coordinate.groupId}:${plugin.coordinate.pluginId} v${plugin.versionCode}"
    }
}
