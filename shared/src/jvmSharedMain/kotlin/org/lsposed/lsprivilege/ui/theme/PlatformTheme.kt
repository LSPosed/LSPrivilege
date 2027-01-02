package org.lsposed.lsprivilege.ui.theme

import org.lsposed.lsprivilege.plugin.ui.theme.*

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Returns the platform's dynamic accent color, or null when that concept is unavailable. */
@Composable
expect fun platformDynamicColorSeed(isDark: Boolean): Color?

/** Applies light/dark icon appearance to platform-owned system bars when the platform has them. */
@Composable
expect fun PlatformSystemBarAppearance(isDark: Boolean)
