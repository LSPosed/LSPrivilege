package org.lsposed.lsprivilege.ui

import org.lsposed.lsprivilege.plugin.ui.*

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import org.lsposed.lsprivilege.ui.component.bottombar.NavigationRailMiuix
import org.lsposed.lsprivilege.plugin.ui.component.miuix.miuixPageHorizontalInsets
import org.lsposed.lsprivilege.plugin.ui.component.miuix.WithMiuixPageRailInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults.flingBehavior
import androidx.compose.foundation.pager.PagerDefaults.pageNestedScrollConnection
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import kotlinx.coroutines.flow.collect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import org.lsposed.lsprivilege.AppBuildInfo
import org.lsposed.lsprivilege.ui.component.bottombar.BottomBar
import org.lsposed.lsprivilege.ui.component.bottombar.MainNavigationDestination
import org.lsposed.lsprivilege.ui.component.bottombar.MainPagerState
import org.lsposed.lsprivilege.ui.component.bottombar.NavigationBadgeState
import org.lsposed.lsprivilege.ui.component.bottombar.SideRail
import org.lsposed.lsprivilege.ui.component.bottombar.rememberMainPagerState
import org.lsposed.lsprivilege.ui.component.bottombar.useNavigationRail
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator
import org.lsposed.lsprivilege.ui.navigation3.Navigator
import org.lsposed.lsprivilege.ui.navigation3.Route
import org.lsposed.lsprivilege.ui.navigation3.rememberNavigator
import org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.plugin.ui.kit.MaterialKit
import org.lsposed.lsprivilege.plugin.ui.kit.MiuixKit
import org.lsposed.lsprivilege.ui.screen.about.AboutScreen
import org.lsposed.lsprivilege.ui.screen.colorpalette.ColorPaletteScreen
import org.lsposed.lsprivilege.ui.screen.home.HomePager
import org.lsposed.lsprivilege.ui.screen.module.BackendPager
import org.lsposed.lsprivilege.ui.screen.settings.SettingPager
import org.lsposed.lsprivilege.ui.theme.LSPrivilegeAppTheme
import org.lsposed.lsprivilege.ui.theme.AppSettings
import org.lsposed.lsprivilege.ui.theme.ColorMode
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import org.lsposed.lsprivilege.plugin.ui.theme.LocalColorMode
import org.lsposed.lsprivilege.plugin.ui.theme.LocalEnableBlur
import org.lsposed.lsprivilege.plugin.ui.theme.LocalEnableFloatingBottomBar
import org.lsposed.lsprivilege.plugin.ui.theme.LocalEnableFloatingBottomBarBlur
import org.lsposed.lsprivilege.plugin.ui.util.rememberBlurBackdrop
import org.lsposed.lsprivilege.ui.util.rememberContentReady
import org.lsposed.lsprivilege.ui.viewmodel.MainScreenViewModel
import org.lsposed.lsprivilege.ui.viewmodel.MainPagerConfig
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.blur.rememberLayerBackdrop
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.utils.PagerGestureNestedScrollConnection
import top.yukonga.miuix.kmp.utils.PagerInterceptionMode
import top.yukonga.miuix.kmp.utils.PagerNavigationSpringSpec
import top.yukonga.miuix.kmp.utils.pagerGestureOverride


val LocalMainPagerState = staticCompositionLocalOf<MainPagerState> { error("LocalMainPagerState not provided") }

/** Main-screen-owned full-page overlay; no process-global Compose state participates. */
private enum class MainOverlay {
    NONE,
    PAYLOAD,
    FINISH_SETTINGS,
}

@Composable
fun MainScreen(
    appBuildInfo: AppBuildInfo,
    initialPage: Int = 0,
    pagerInterceptionMode: Int = PagerInterceptionMode.CrossAxis.ordinal,
    navigationRailExpanded: Boolean = false,
    onPageChanged: (Int) -> Unit = {},
    onNavigationRailExpandedChanged: (Boolean) -> Unit = {},
) {
    val navController = LocalNavigator.current
    val enableBlur = LocalEnableBlur.current
    val enableFloatingBottomBar = LocalEnableFloatingBottomBar.current
    val enableFloatingBottomBarBlur = LocalEnableFloatingBottomBarBlur.current
    val useNavigationRail = useNavigationRail(enableFloatingBottomBar)
    val pagerState = rememberPagerState(initialPage = initialPage, pageCount = { MainPagerConfig.PAGE_COUNT })
    val mainPagerState = rememberMainPagerState(
        pagerState = pagerState,
        animatePageChanges = !useNavigationRail,
    )
    val pagerMode = PagerInterceptionMode.entries.getOrElse(pagerInterceptionMode) {
        PagerInterceptionMode.Native
    }
    val interceptPagerGestures = pagerMode == PagerInterceptionMode.CrossAxis
    var userScrollEnabled by remember { mutableStateOf(true) }
    var overlay by rememberSaveable { mutableStateOf(MainOverlay.NONE) }

    /* 当前四页固定为主页/路径/插件/设置；索引保持不变以兼容已保存的页码。 */
    val navigationBadge = NavigationBadgeState()
    val navigationDestinations = MainNavigationDestination.entries
    val uiMode = LocalUiMode.current
    val surfaceColor = when (uiMode) {
        UiMode.Material -> MaterialTheme.colorScheme.surface // Blur is not used in Material, this is just a placeholder
        UiMode.Miuix -> MiuixTheme.colorScheme.surface
    }
    val blurBackdrop = rememberBlurBackdrop(enableBlur)

    val backdrop = rememberLayerBackdrop(backgroundColor = surfaceColor)

    LaunchedEffect(navController) {
        navController.observeResult<Int>("plugin-action-main-page").collect { page ->
            navController.clearResult("plugin-action-main-page")
            onPageChanged(page)
            mainPagerState.animateToPage(page)
        }
    }

    val settledPage = mainPagerState.pagerState.settledPage
    LaunchedEffect(settledPage) {
        onPageChanged(settledPage)
    }

    val currentPage = mainPagerState.pagerState.currentPage
    LaunchedEffect(currentPage) {
        mainPagerState.syncPage()
    }

    MainScreenBackHandler(mainPagerState, navController)

    CompositionLocalProvider(
        LocalAppBuildInfo provides appBuildInfo,
        LocalMainPagerState provides mainPagerState
    ) {
        val contentReady = rememberContentReady()
        val pagerFlingBehavior = flingBehavior(
            state = mainPagerState.pagerState,
            snapAnimationSpec = PagerNavigationSpringSpec,
        )
        val pagerContent = @Composable { bottomInnerPadding: Dp ->
            Box(modifier = if (blurBackdrop != null) Modifier.layerBackdrop(blurBackdrop) else Modifier) {
                HorizontalPager(
                    modifier = Modifier
                        .pagerGestureOverride(
                            pagerState = mainPagerState.pagerState,
                            flingBehavior = pagerFlingBehavior,
                            mode = pagerMode,
                            enabled = userScrollEnabled,
                        )
                        .then(if (enableFloatingBottomBar && enableFloatingBottomBarBlur) Modifier.layerBackdrop(backdrop) else Modifier),
                    state = mainPagerState.pagerState,
                    beyondViewportPageCount = if (contentReady) 3 else 0,
                    overscrollEffect = null,
                    userScrollEnabled = userScrollEnabled && !interceptPagerGestures,
                    pageNestedScrollConnection = if (interceptPagerGestures) {
                        PagerGestureNestedScrollConnection
                    } else {
                        pageNestedScrollConnection(
                            state = mainPagerState.pagerState,
                            orientation = androidx.compose.foundation.gestures.Orientation.Horizontal,
                        )
                    },
                    flingBehavior = pagerFlingBehavior,
                ) { page ->
                    val isCurrentPage = page == settledPage
                    WithMiuixPageRailInsets(freeze = { !isCurrentPage }) {
                    Box(Modifier.testTag("main.page.$page").then(if (uiMode == UiMode.Miuix && page == 1) Modifier.windowInsetsPadding(miuixPageHorizontalInsets()) else Modifier)) {
                    when (page) {
                        0 -> if (contentReady || isCurrentPage) HomePager(navController, bottomInnerPadding, isCurrentPage,
                            onOpenRun = { onPageChanged(1); mainPagerState.animateToPage(1) })
                        /* 2026-10-18 用户裁定：路径页与执行页互换位置（路径在前）。 */
                        1 -> if (contentReady || isCurrentPage) {
                            BackendPager(
                                bottomInnerPadding = bottomInnerPadding,
                                isCurrentPage = isCurrentPage,
                                onOpenPayload = { overlay = MainOverlay.PAYLOAD },
                                onOpenFinishSettings = { overlay = MainOverlay.FINISH_SETTINGS },
                            )
                        }
                        2 -> if (contentReady || isCurrentPage) {
                            org.lsposed.lsprivilege.ui.screen.plugin.PluginPage(
                                bottomInnerPadding = bottomInnerPadding,
                                isCurrentPage = isCurrentPage,
                                onOpenRun = { onPageChanged(1); mainPagerState.animateToPage(1) },
                            )
                        }
                        3 -> if (contentReady || isCurrentPage) SettingPager(navController, bottomInnerPadding, isCurrentPage)
                    }
                    }
                    }
                }
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            if (useNavigationRail) {
                val startInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Start)
                val navBarBottomPadding = WindowInsets.systemBars.asPaddingValues().calculateBottomPadding()

                when (uiMode) {
                    UiMode.Material -> androidx.compose.material3.Scaffold(
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    ) {
                        Row {
                            SideRail(
                                navigationBadge = navigationBadge,
                                destinations = navigationDestinations,
                                pageCount = MainPagerConfig.PAGE_COUNT,
                                fullFeatured = true,
                                expanded = navigationRailExpanded,
                                onExpandedChanged = onNavigationRailExpandedChanged,
                            )
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .consumeWindowInsets(startInsets)
                            ) {
                                pagerContent(navBarBottomPadding)
                            }
                        }
                    }

                    UiMode.Miuix -> NavigationRailMiuix(
                        navigationBadge = navigationBadge,
                        destinations = navigationDestinations,
                        pageCount = MainPagerConfig.PAGE_COUNT,
                        fullFeatured = true,
                        expanded = navigationRailExpanded,
                        onExpandedChanged = onNavigationRailExpandedChanged,
                    ) {
                        pagerContent(navBarBottomPadding)
                    }
                }
            } else {
                val bottomBar = @Composable {
                    /* 子页面（收尾等）隐藏底栏（2026-10-18 用户裁定）。 */
                    if (overlay == MainOverlay.NONE) {
                        Box(modifier = Modifier.fillMaxWidth()) {
                            BottomBar(
                                blurBackdrop = blurBackdrop,
                                backdrop = backdrop,
                                navigationBadge = navigationBadge,
                                destinations = navigationDestinations,
                                pageCount = MainPagerConfig.PAGE_COUNT,
                                fullFeatured = true,
                                modifier = Modifier.align(Alignment.BottomCenter),
                            )
                        }
                    }
                }

                when (uiMode) {
                    UiMode.Material -> androidx.compose.material3.Scaffold(
                        bottomBar = bottomBar,
                        containerColor = MaterialTheme.colorScheme.surfaceContainer
                    ) { innerPadding ->
                        pagerContent(innerPadding.calculateBottomPadding())
                    }

                    UiMode.Miuix -> Scaffold(bottomBar = bottomBar) { innerPadding ->
                        pagerContent(innerPadding.calculateBottomPadding())
                    }
                }
            }

            MainPageOverlays(
                overlay = overlay,
                onClose = { overlay = MainOverlay.NONE },
            )
        }
    }
}

/**
 * 在手机底栏与宽屏侧栏布局之上统一承载全屏子页面。
 *
 * @note 两个页面互斥；设置页优先，避免同时注册两个返回处理器。
 */
@Composable
private fun MainPageOverlays(
    overlay: MainOverlay,
    onClose: () -> Unit,
) {
    FullScreenPageOverlay(
        visible = overlay == MainOverlay.PAYLOAD,
        onBack = onClose,
    ) {
        org.lsposed.lsprivilege.ui.screen.module.payload.PayloadPage(
            bottomInnerPadding = 0.dp,
            onBack = onClose,
        )
    }
    FullScreenPageOverlay(
        visible = overlay == MainOverlay.FINISH_SETTINGS,
        onBack = onClose,
    ) {
        org.lsposed.lsprivilege.ui.screen.module.finish.FinishSettingsPage(
            bottomInnerPadding = 0.dp,
            onBack = onClose,
        )
    }
}

/**
 * 以统一动画和返回语义显示覆盖 pager 的全屏页面。
 *
 * @param visible 页面是否可见。
 * @param onBack 返回操作。
 * @param content 页面内容。
 */
@Composable
private fun FullScreenPageOverlay(
    visible: Boolean,
    onBack: () -> Unit,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = slideInHorizontally(animationSpec = tween(260)) { it } +
            fadeIn(animationSpec = tween(200)),
        exit = slideOutHorizontally(animationSpec = tween(240)) { it } +
            fadeOut(animationSpec = tween(180)),
    ) {
        val backState = rememberNavigationEventState(NavigationEventInfo.None)
        NavigationBackHandler(
            state = backState,
            isBackEnabled = visible,
            onBackCompleted = onBack,
        )
        content()
    }
}


@Composable
private fun MainScreenBackHandler(
    mainState: MainPagerState,
    navController: Navigator,
) {
    val isPagerBackHandlerEnabled by remember {
        derivedStateOf {
            navController.current() is Route.Main && navController.backStackSize() == 1 && mainState.selectedPage != 0
        }
    }

    val navEventState = rememberNavigationEventState(NavigationEventInfo.None)

    NavigationBackHandler(
        state = navEventState,
        isBackEnabled = isPagerBackHandlerEnabled,
        onBackCompleted = {
            mainState.animateToPage(0)
        }
    )
}

/**
 * 在不启动导航、ViewModel 或执行层的条件下预览主界面的 Material 外壳。
 *
 * @note 预览只验证主题与基础容器；完整页面仍由运行时的 [MainScreen] 组合。
 */
@Preview(name = "Main shell", showBackground = true)
@Composable
private fun MainScreenPreview() {
    val uiMode = UiMode.Material
    val appSettings = AppSettings(
        colorMode = ColorMode.LIGHT,
        keyColor = 0,
        paletteStyle = PaletteStyle.TonalSpot,
        colorSpec = ColorSpec.SpecVersion.SPEC_2025,
    )
    CompositionLocalProvider(
        LocalUiMode provides uiMode,
        LocalUiKit provides MaterialKit,
    ) {
        LSPrivilegeAppTheme(appSettings = appSettings, uiMode = uiMode) {
            Surface(modifier = Modifier.fillMaxSize()) {
                Box(contentAlignment = Alignment.Center) {
                    Text(text = "LSPrivilege")
                }
            }
        }
    }
}
