package org.lsposed.lsprivilege.domain.update

/** Storage- and transport-neutral application update result. */
data class AppUpdateInfo(
    val versionCode: Long = 0L,
    val downloadUrl: String = "",
    val changelog: String = "",
    val status: AppUpdateStatus = AppUpdateStatus.NOT_CHECKED,
    val releasePageUrl: String = "",
    val releaseName: String = "",
    val detail: String = "",
    val retryAfterSeconds: Long? = null,
)

enum class AppUpdateStatus {
    NOT_CHECKED,
    /** Temporary no-update policy; does not claim that a remote source was checked. */
    NO_UPDATE,
    NOT_CONFIGURED,
    NO_APPLICABLE_RELEASE,
    UP_TO_DATE,
    UPDATE_AVAILABLE,
    RELEASE_UNDETERMINED,
    RATE_LIMITED,
    NETWORK_ERROR,
    SOURCE_ERROR,
}
