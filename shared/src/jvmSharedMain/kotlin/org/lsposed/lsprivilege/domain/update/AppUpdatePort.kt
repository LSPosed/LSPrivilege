package org.lsposed.lsprivilege.domain.update

/** Domain boundary for obtaining the latest published LSPrivilege application version. */
interface AppUpdatePort {
    /**
     * Checks application releases under the configured source or temporary no-update policy.
     *
     * @return Explicit source, compatibility or version-comparison outcome. Cancellation propagates.
     */
    suspend fun check(): AppUpdateInfo
}
