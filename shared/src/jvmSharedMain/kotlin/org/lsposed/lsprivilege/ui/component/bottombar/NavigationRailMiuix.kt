package org.lsposed.lsprivilege.ui.component.bottombar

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
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.*
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.ui.LocalMainPagerState
import org.lsposed.lsprivilege.ui.component.miuix.GlassSearchHost
import org.lsposed.lsprivilege.ui.component.miuix.LocalSearchTopPadding
import org.lsposed.lsprivilege.ui.theme.LocalEnableBlur
import org.lsposed.lsprivilege.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassNavigationItem
import top.yukonga.miuix.kmp.glass.GlassNavigationRail
import top.yukonga.miuix.kmp.glass.GlassNavigationRailDefaults
import top.yukonga.miuix.kmp.glass.GlassNavigationRailState
import top.yukonga.miuix.kmp.glass.rememberGlassNavigationRailState

internal val LocalRailTitleAlpha = compositionLocalOf<() -> Float> { { 1f } }
internal val LocalRailCenterObstructionStart = compositionLocalOf<() -> Dp> { { Dp.Unspecified } }
private val LocalRailInsets = compositionLocalOf<RailInsets?> { null }

@Composable
internal fun miuixSafeInsets(): WindowInsets {
    val systemBars = WindowInsets.systemBars
    val captionBar = WindowInsets.captionBar
    val displayCutout = WindowInsets.displayCutout
    return remember(systemBars, captionBar, displayCutout) {
        systemBars.union(captionBar).union(displayCutout)
            .union(WindowInsets(top = GlassNavigationRailDefaults.MinTopInset))
    }
}

@Composable
internal fun miuixPageHorizontalInsets(): WindowInsets {
    val safeInsets = miuixSafeInsets().only(WindowInsetsSides.Horizontal)
    return LocalRailInsets.current?.let { safeInsets.add(it) } ?: safeInsets
}

@Composable
internal fun Modifier.miuixPageTopBarInsets(): Modifier = windowInsetsPadding(miuixPageHorizontalInsets())
    .windowInsetsPadding(miuixSafeInsets().only(WindowInsetsSides.Top))

@Composable
internal fun WithMiuixPageRailInsets(freeze: () -> Boolean, content: @Composable () -> Unit) {
    val railInsets = LocalRailInsets.current
    if (railInsets == null) {
        content()
        return
    }

    val pageInsets = remember(railInsets, freeze) { railInsets.freezeWhile(freeze) }
    CompositionLocalProvider(LocalRailInsets provides pageInsets, content = content)
}

private class RailInsets(private val start: () -> Dp) : WindowInsets {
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

/** Upstream glass rail; expansion persistence remains owned by the Host preferences. */
@Composable
fun NavigationRailMiuix(
    navigationBadge: NavigationBadgeState,
    destinations: List<MainNavigationDestination>,
    pageCount: Int,
    fullFeatured: Boolean,
    expanded: Boolean,
    onExpandedChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit = {},
) {
    if (!fullFeatured) { content(); return }
    val state = rememberGlassNavigationRailState(initialExpanded = expanded)
    LaunchedEffect(state.expanded) { onExpandedChanged(state.expanded) }
    val mainState = LocalMainPagerState.current
    val titleAlpha: () -> Float = remember(state) { { state.progress } }
    val centerObstructionStart: () -> Dp = remember(state) {
        { if (!state.expanded && state.collapsedWidth > 0.dp) state.collapsedStart else Dp.Unspecified }
    }
    val searchTopPadding = remember(state) {
        { (GlassNavigationRailDefaults.CollapsedTop + GlassNavigationRailDefaults.CollapsedHeight + 4.dp) * (1f - state.progress) }
    }
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    val railInsets = remember(state) {
        RailInsets { (GlassNavigationRailDefaults.Margin + GlassNavigationRailDefaults.ExpandedWidth) * state.progress }
    }
    Box(modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)) {
            CompositionLocalProvider(
                LocalRailTitleAlpha provides titleAlpha,
                LocalRailCenterObstructionStart provides centerObstructionStart,
                LocalRailInsets provides railInsets,
                LocalSearchTopPadding provides searchTopPadding,
            ) {
                GlassSearchHost(content)
            }
        }
        GlassNavigationRail(
            items = destinations.take(pageCount).mapIndexed { index, destination ->
                GlassNavigationItem(
                    icon = if (mainState.selectedPage == index) destination.selectedIcon else destination.unselectedIcon,
                    label = stringResource(destination.label),
                    badge = navigationBadgeFor(index, navigationBadge),
                )
            },
            selectedIndex = mainState.selectedPage,
            onSelect = { mainState.animateToPage(it) },
            backdrop = backdrop,
            state = state,
            expandContentDescription = stringResource(Res.string.nav_rail_expand),
            collapseContentDescription = stringResource(Res.string.nav_rail_collapse),
        )
    }
}
