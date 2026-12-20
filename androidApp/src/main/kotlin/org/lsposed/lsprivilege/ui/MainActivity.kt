package org.lsposed.lsprivilege.ui

import android.annotation.SuppressLint
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.tooling.preview.Preview
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import org.lsposed.lsprivilege.LSPrivilegeApp
import org.lsposed.lsprivilege.logging.runtime.Log4jRuntime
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
import org.lsposed.lsprivilege.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.ui.kit.MaterialKit
import org.lsposed.lsprivilege.ui.kit.MiuixKit
import org.lsposed.lsprivilege.ui.screen.about.AboutScreen
import org.lsposed.lsprivilege.ui.screen.colorpalette.ColorPaletteScreen
import org.lsposed.lsprivilege.ui.screen.home.HomePager
import org.lsposed.lsprivilege.ui.screen.module.BackendPager
import org.lsposed.lsprivilege.ui.screen.settings.SettingPager
import org.lsposed.lsprivilege.ui.theme.LSPrivilegeAppTheme
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.ui.theme.AppSettings
import org.lsposed.lsprivilege.ui.theme.ColorMode
import com.materialkolor.PaletteStyle
import com.materialkolor.dynamiccolor.ColorSpec
import org.lsposed.lsprivilege.ui.theme.LocalColorMode
import org.lsposed.lsprivilege.ui.theme.LocalEnableBlur
import org.lsposed.lsprivilege.ui.theme.LocalEnableFloatingBottomBar
import org.lsposed.lsprivilege.ui.theme.LocalEnableFloatingBottomBarBlur
import org.lsposed.lsprivilege.ui.util.rememberBlurBackdrop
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
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private var contentReady = false
    private val mainActivityViewModel by viewModels<MainScreenViewModel> {
        (application as LSPrivilegeApp).container.viewModelFactory
    }


    @SuppressLint("UnusedMaterial3ScaffoldPaddingParameter")
    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        /* 图标动画已移除（2026-10-19）：只等首帧内容，不再固定停留 500ms。 */
        splashScreen.setKeepOnScreenCondition { !contentReady }

        lifecycleScope.launch {
            try {
                (application as LSPrivilegeApp).container.initialize()
                if (isFinishing) return@launch
                setContent {
            val viewModel = mainActivityViewModel
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val selectedMainPage by viewModel.selectedMainPage.collectAsStateWithLifecycle()
            val appSettings = uiState.appSettings
            val uiMode = uiState.uiMode
            val darkMode = appSettings.colorMode.isDark || (appSettings.colorMode.isSystem && isSystemInDarkTheme())

            DisposableEffect(darkMode) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    ) { darkMode },
                    navigationBarStyle = SystemBarStyle.auto(
                        android.graphics.Color.TRANSPARENT,
                        android.graphics.Color.TRANSPARENT
                    ) { darkMode },
                )
                window.isNavigationBarContrastEnforced = false
                onDispose { }
            }

            val navigator = rememberNavigator(Route.Main)
            val systemDensity = LocalDensity.current
            val density = remember(systemDensity, uiState.pageScale) {
                Density(systemDensity.density * uiState.pageScale, systemDensity.fontScale)
            }

            CompositionLocalProvider(
                LocalUiCompositionOwner provides (application as LSPrivilegeApp),
                LocalNavigator provides navigator,
                LocalDensity provides density,
                LocalColorMode provides appSettings.colorMode.value,
                LocalEnableBlur provides uiState.enableBlur,
                LocalEnableFloatingBottomBar provides uiState.enableFloatingBottomBar,
                LocalEnableFloatingBottomBarBlur provides uiState.enableFloatingBottomBarBlur,
                LocalUiMode provides uiMode,
                LocalUiKit provides if (uiMode == UiMode.Miuix) MiuixKit else MaterialKit,
            ) {
                LSPrivilegeAppTheme(appSettings = appSettings, uiMode = uiMode) {
                    val swipeDismiss = if (uiState.enableSwipeDismiss) {
                        if (LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) {
                            NavSwipeDirection.RightToLeft
                        } else {
                            NavSwipeDirection.LeftToRight
                        }
                    } else {
                        NavSwipeDirection.None
                    }
                    val mainScreenEntry = @Composable {
                        MainScreen(
                            appBuildInfo = (application as LSPrivilegeApp).buildInfo,
                            initialPage = selectedMainPage,
                            pagerInterceptionMode = uiState.pagerInterceptionMode,
                            navigationRailExpanded = uiState.navigationRailExpanded,
                            onPageChanged = viewModel::setSelectedMainPage,
                            onNavigationRailExpandedChanged = viewModel::updateNavigationRailExpanded,
                        )
                    }

                    val navDisplay = @Composable {
                        NavDisplay(
                            backStack = navigator.backStack,
                            effects = NavDisplayEffects(cornerClipRadius = rememberNavSystemCornerRadius()),
                            onBack = { navigator.pop() },
                        ) {
                            entry<Route.Main>(swipeDismiss = swipeDismiss) { mainScreenEntry() }
                            entry<Route.About>(swipeDismiss = swipeDismiss) { AboutScreen() }
                            entry<Route.ColorPalette>(swipeDismiss = swipeDismiss) { ColorPaletteScreen() }
                        }
                    }

                    when (uiMode) {
                        UiMode.Material -> androidx.compose.material3.Scaffold(
                            containerColor = MaterialTheme.colorScheme.surfaceContainer
                        ) { navDisplay() }

                        UiMode.Miuix -> Scaffold { navDisplay() }
                    }
                    SideEffect { contentReady = true }
                }
            }
                }
            } catch (problem: Throwable) {
                Log4jRuntime.getLogger("lsprivilege.ui.startup").error("application initialization failed", problem)
                contentReady = true
                finish()
            }
        }
    }

}
