package org.lsposed.lsprivilege.ui

import org.lsposed.lsprivilege.plugin.ui.*

import androidx.compose.runtime.staticCompositionLocalOf
import org.lsposed.lsprivilege.AppBuildInfo

/** APK identity supplied at the Android UI entry and shared with presentation adapters. */
val LocalAppBuildInfo = staticCompositionLocalOf<AppBuildInfo> {
    error("LocalAppBuildInfo was not provided by the application UI entry")
}
