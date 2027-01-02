package org.lsposed.lsprivilege.ui.theme

import org.lsposed.lsprivilege.plugin.ui.theme.*

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

@Composable
actual fun platformDynamicColorSeed(isDark: Boolean): Color? = null

@Composable
actual fun PlatformSystemBarAppearance(isDark: Boolean) = Unit
