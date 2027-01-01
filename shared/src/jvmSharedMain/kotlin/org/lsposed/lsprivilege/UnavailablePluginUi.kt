package org.lsposed.lsprivilege

/** Static, unverified display information; uninstall still addresses the original archive directory. */
data class UnavailablePluginUi(val reason: String, val releases: List<Release>) {
    data class Release(
        val name: String?, val versionName: String?, val versionCode: Long?,
        val author: String?, val description: String?,
    )
}
