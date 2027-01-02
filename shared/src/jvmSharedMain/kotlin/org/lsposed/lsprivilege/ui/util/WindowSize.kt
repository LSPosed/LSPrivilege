package org.lsposed.lsprivilege.ui.util

import org.lsposed.lsprivilege.plugin.ui.util.*

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo

@Composable
fun shouldShowSplitPane(): Boolean {
    val windowInfo = LocalWindowInfo.current
    val density = LocalDensity.current
    val widthDp = with(density) { windowInfo.containerSize.width.toDp().value }
    val heightDp = with(density) { windowInfo.containerSize.height.toDp().value }
    return widthDp >= 840f || (widthDp >= 600f && heightDp / widthDp < 1.2f)
}

/** Returns the current Compose window width-to-height ratio without Android configuration APIs. */
@Composable
fun currentWindowAspectRatio(): Float {
    val size = LocalWindowInfo.current.containerSize
    return if (size.height == 0) 1f else size.width.toFloat() / size.height.toFloat()
}
