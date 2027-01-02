package org.lsposed.lsprivilege.ui.component

import org.lsposed.lsprivilege.plugin.ui.component.*

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.material3.LargeFlexibleTopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.Res
import org.lsposed.lsprivilege.shared.generated.resources.action_back
import org.lsposed.lsprivilege.plugin.ui.theme.LocalEnableBlur
import org.lsposed.lsprivilege.plugin.ui.util.rememberBlurBackdrop
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.component.material.ExpressiveScaffold
import org.lsposed.lsprivilege.plugin.ui.component.material.ExpressiveTabRow
import org.lsposed.lsprivilege.plugin.ui.component.material.expressiveTopAppBarColors
import org.lsposed.lsprivilege.plugin.ui.icon.Icons
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.glass.GlassSegmentedTabRow
import top.yukonga.miuix.kmp.glass.GlassTopAppBar

/** ModuleRepoDetail's native collapsing title and tabs; callers own page data and reading positions. */
@Composable
fun TabbedDetailPage(
    title: String,
    tabs: List<String>,
    pagerState: PagerState,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    bottomBar: @Composable () -> Unit = {},
    content: @Composable (Int) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val select: (Int) -> Unit = { scope.launch { pagerState.animateScrollToPage(it) } }
    val back: @Composable () -> Unit = {
        TopBarAction(Icons.AutoMirrored.Filled.ArrowBack.material, stringResource(Res.string.action_back), onBack)
    }
    when (LocalUiMode.current) {
        UiMode.Material -> {
            val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
            ExpressiveScaffold(
                modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
                topBar = {
                    Column {
                        LargeFlexibleTopAppBar(
                            title = { androidx.compose.material3.Text(title) },
                            navigationIcon = back,
                            scrollBehavior = scroll,
                            colors = expressiveTopAppBarColors(),
                        )
                        ExpressiveTabRow(pagerState.currentPage, tabs, select)
                    }
                },
                bottomBar = bottomBar,
                contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
            ) { padding ->
                HorizontalPager(pagerState, Modifier.fillMaxSize().padding(padding),
                    beyondViewportPageCount = 2, overscrollEffect = null) { content(it) }
            }
        }
        UiMode.Miuix -> {
            val scroll = MiuixScrollBehavior()
            val backdrop = rememberBlurBackdrop(org.lsposed.lsprivilege.plugin.ui.theme.LocalEnableBlur.current)
            val tabBackdrop = backdrop ?: rememberLayerBackdrop()
            top.yukonga.miuix.kmp.basic.Scaffold(
                modifier = modifier.nestedScroll(scroll.nestedScrollConnection),
                topBar = {
                    GlassTopAppBar(
                        title = title,
                        backdrop = backdrop,
                        scrollBehavior = scroll,
                        navigationIcon = back,
                        bottomContent = {
                            GlassSegmentedTabRow(
                                backdrop = tabBackdrop,
                                surfaceAlpha = if (backdrop != null) 1f else 0f,
                                tabs = tabs,
                                selectedIndex = pagerState.targetPage,
                                onSelect = select,
                                modifier = Modifier.padding(horizontal = 12.dp).padding(top = 6.dp, bottom = 12.dp),
                            )
                        },
                    )
                },
                bottomBar = bottomBar,
                contentWindowInsets = WindowInsets.systemBars.only(WindowInsetsSides.Horizontal),
            ) { padding ->
                HorizontalPager(pagerState, Modifier.fillMaxSize().padding(padding).then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier),
                    beyondViewportPageCount = 2, overscrollEffect = null) { content(it) }
            }
        }
    }
}
