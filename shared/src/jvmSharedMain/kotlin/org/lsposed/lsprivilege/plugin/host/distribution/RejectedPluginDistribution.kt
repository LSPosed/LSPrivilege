package org.lsposed.lsprivilege.plugin.host.distribution

/** Unverified display fields from a rejected archive; never a loadable release identity. */
internal data class RejectedPluginDistribution(val reason: String, val releases: List<Release> = emptyList()) {
    data class Release(
        val name: String?, val versionName: String?, val versionCode: Long?,
        val author: String?, val description: String?,
    )
}
