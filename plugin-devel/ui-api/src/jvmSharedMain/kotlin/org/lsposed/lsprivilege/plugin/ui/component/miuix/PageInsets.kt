package org.lsposed.lsprivilege.plugin.ui.component.miuix

import top.yukonga.miuix.kmp.glass.GlassNavigationRailDefaults

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

val LocalRailInsets = compositionLocalOf<RailInsets?> { null }

@Composable
fun miuixSafeInsets(): WindowInsets {
    val systemBars = WindowInsets.systemBars
    val captionBar = WindowInsets.captionBar
    val displayCutout = WindowInsets.displayCutout
    return remember(systemBars, captionBar, displayCutout) {
        systemBars.union(captionBar).union(displayCutout)
            .union(WindowInsets(top = GlassNavigationRailDefaults.MinTopInset))
    }
}

@Composable
fun miuixPageHorizontalInsets(): WindowInsets {
    val safeInsets = miuixSafeInsets().only(WindowInsetsSides.Horizontal)
    return LocalRailInsets.current?.let { safeInsets.add(it) } ?: safeInsets
}

@Composable
fun Modifier.miuixPageTopBarInsets(): Modifier = windowInsetsPadding(miuixPageHorizontalInsets())
    .windowInsetsPadding(miuixSafeInsets().only(WindowInsetsSides.Top))

@Composable
fun WithMiuixPageRailInsets(freeze: () -> Boolean, content: @Composable () -> Unit) {
    val railInsets = LocalRailInsets.current
    if (railInsets == null) {
        content()
        return
    }

    val pageInsets = remember(railInsets, freeze) { railInsets.freezeWhile(freeze) }
    CompositionLocalProvider(LocalRailInsets provides pageInsets, content = content)
}

class RailInsets(private val start: () -> Dp) : WindowInsets {
    // Cached in dp so density and layout direction still apply to frozen pages.
    fun freezeWhile(freeze: () -> Boolean): RailInsets {
        var lastStart = Dp.Unspecified
        return RailInsets {
            if (freeze() && lastStart != Dp.Unspecified) lastStart else start().also { lastStart = it }
        }
    }

    override fun getLeft(density: Density, layoutDirection: LayoutDirection): Int =
        if (layoutDirection == LayoutDirection.Ltr) with(density) { start().roundToPx() } else 0

    override fun getRight(density: Density, layoutDirection: LayoutDirection): Int =
        if (layoutDirection == LayoutDirection.Rtl) with(density) { start().roundToPx() } else 0

    override fun getTop(density: Density) = 0
    override fun getBottom(density: Density) = 0
}
