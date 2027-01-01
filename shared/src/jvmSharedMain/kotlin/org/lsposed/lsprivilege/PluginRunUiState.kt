package org.lsposed.lsprivilege

import org.lsposed.lsprivilege.plugin.api.AttackStatus
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef

data class PluginRunUiState(
    val controller: PluginRunController = PluginRunController(PluginRunReadiness.Loading, PluginRunPhase.Idle),
    val attacks: List<PluginAttackUiEntry> = emptyList(),
    val selectedAttack: ExactExtensionRef? = null,
    val selectedEntry: PluginAttackUiEntry? = null,
    val uiProfiles: List<PluginAttackUiProfileEntry> = emptyList(),
    val selectedUiProfile: ExactExtensionRef? = null,
    val status: AttackStatus = AttackStatus(),
    val preparing: Boolean = false,
    val selectionError: String? = null,
    val entrySelection: PluginEntrySelectionRequest? = null,
)

data class PluginAttackUiEntry(
    val exactRef: ExactExtensionRef,
    val name: String,
    val pluginName: String,
    val coordinate: String,
    val versionName: String,
    val versionCode: Long?,
    val description: String = "",
)

data class PluginAttackUiProfileEntry(val exactRef: ExactExtensionRef, val name: String, val description: String = "")

sealed interface PluginAttackSelectionResult {
    data object Selected : PluginAttackSelectionResult
    data object Busy : PluginAttackSelectionResult
    data object Superseded : PluginAttackSelectionResult
    data class NeedsSelection(val request: PluginEntrySelectionRequest, val reason: String = "Select a plugin implementation before preparing this Attack") : PluginAttackSelectionResult
    data class Failed(val reason: String) : PluginAttackSelectionResult
}
