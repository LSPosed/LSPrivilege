package org.lsposed.lsprivilege

/** Host runtime readiness and action projected to the shared Run button. */
data class PluginRunController(
    val readiness: PluginRunReadiness,
    val phase: PluginRunPhase,
    val reason: String? = null,
    val requestRun: (() -> Unit)? = null,
) {
    /** Whether the Host's single run action may submit the current request now. */
    val canRequestRun: Boolean
        get() = readiness == PluginRunReadiness.Ready && phase == PluginRunPhase.Idle && requestRun != null

    /** Submits only the run action represented by a ready, idle controller. */
    fun requestRunIfReady(): Boolean {
        if (!canRequestRun) return false
        requireNotNull(requestRun).invoke()
        return true
    }
}

enum class PluginRunReadiness { Loading, NoAttackSelected, NeedsSelection, UiProfileRequired, Ready, Unavailable }
enum class PluginRunPhase { Idle, Running, Outcome, InfrastructureFailure }
