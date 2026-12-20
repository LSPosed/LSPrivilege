package org.lsposed.lsprivilege

/** Immutable APK identity captured once by the Android application composition root. */
data class AppBuildInfo(
    val applicationId: String,
    val versionName: String,
    val versionCode: Long,
    val isPrBuild: Boolean,
    val fileProviderAuthority: String,
)
