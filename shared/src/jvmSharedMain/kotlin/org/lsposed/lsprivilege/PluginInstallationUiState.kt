package org.lsposed.lsprivilege

import org.lsposed.lsprivilege.plugin.api.PluginIdentity

enum class PluginInstallationPhase { Empty, Preparing, Draft, Checking, Checked, Submitting, Finished, Failed }

data class PluginInstallationExisting(
    val key: String,
    val identity: PluginIdentity,
    val versionName: String,
    val versionCode: Long,
    val enabled: Boolean,
    val withdrawn: Boolean,
)

data class PluginInstallationCandidate(
    val key: String,
    val identity: PluginIdentity,
    val name: String,
    val coordinate: String,
    val versionName: String,
    val versionCode: Long,
    val platform: String,
    val source: String,
    val bundled: Boolean,
    val alreadyInstalled: Boolean,
    val withdrawn: Boolean,
    val existing: List<PluginInstallationExisting>,
)

/** A null replacement retains every existing installation. */
data class PluginInstallationSelection(
    val candidateKey: String,
    val selected: Boolean,
    val replaceKey: String? = null,
    val enabled: Boolean,
)

data class PluginInstallationChange(
    val pluginKey: String,
    val kind: String,
    val id: String,
    val change: String,
    val before: String? = null,
    val after: String? = null,
)

enum class PluginInstallationImpactStatus { UnchangedFailure, NeedsSelection, Unavailable, Unknown, ChangedContributions, NotChecked }

data class PluginInstallationImpact(
    val pluginKey: String,
    val domainId: String,
    val entry: String,
    val contract: String?,
    val status: PluginInstallationImpactStatus,
    val before: String?,
    val after: String,
)

data class PluginInstallationCheck(
    val declarations: List<PluginInstallationChange> = emptyList(),
    val dependencies: List<PluginInstallationChange> = emptyList(),
    val impacts: List<PluginInstallationImpact> = emptyList(),
    val materialFailures: Map<String, String> = emptyMap(),
    val checkedEntries: Int = 0,
) {
    val needsRiskConfirmation: Boolean get() = impacts.any {
        it.status != PluginInstallationImpactStatus.UnchangedFailure
    }
}

data class PluginInstallationItemResult(
    val candidateKey: String,
    val completed: Boolean,
    val published: Boolean,
    val enabled: Boolean,
    val inDefaultDomain: Boolean,
    val diagnostic: String? = null,
)

data class PluginInstallationUiState(
    val phase: PluginInstallationPhase = PluginInstallationPhase.Empty,
    val candidates: List<PluginInstallationCandidate> = emptyList(),
    val selections: List<PluginInstallationSelection> = emptyList(),
    val check: PluginInstallationCheck? = null,
    val results: List<PluginInstallationItemResult> = emptyList(),
    val failure: String? = null,
) {
    val canConfirm: Boolean get() = phase == PluginInstallationPhase.Checked &&
        selections.any { it.selected } && check?.materialFailures?.isEmpty() == true
}
