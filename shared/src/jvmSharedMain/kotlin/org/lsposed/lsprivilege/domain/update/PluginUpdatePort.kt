package org.lsposed.lsprivilege.domain.update

internal interface PluginUpdatePort {
    /** Checks one exact installed key without introducing a second version-selection policy. */
    suspend fun check(installedKey: String): PluginUpdateStatus
}

enum class PluginUpdateStatus {
    /** Temporary no-update policy; does not claim that a remote source was checked. */
    NO_UPDATE,
    UPDATE_AVAILABLE,
}
