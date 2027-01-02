package org.lsposed.lsprivilege.ui

import org.lsposed.lsprivilege.plugin.ui.*

import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.Modifier
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.movableContentOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.lsposed.lsprivilege.AppBuildInfo
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.UiCompositionOwner
import org.lsposed.lsprivilege.plugin.ui.component.miuix.GlassMenuHost
import org.lsposed.lsprivilege.plugin.ui.util.LocalPageBackdrop
import org.lsposed.lsprivilege.plugin.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.plugin.ui.kit.MaterialKit
import org.lsposed.lsprivilege.plugin.ui.kit.MiuixKit
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator
import org.lsposed.lsprivilege.ui.navigation3.Route
import org.lsposed.lsprivilege.ui.navigation3.rememberNavigator
import org.lsposed.lsprivilege.ui.screen.about.AboutScreen
import org.lsposed.lsprivilege.ui.screen.colorpalette.ColorPaletteScreen
import org.lsposed.lsprivilege.ui.theme.LSPrivilegeAppTheme
import org.lsposed.lsprivilege.plugin.ui.theme.LocalColorMode
import org.lsposed.lsprivilege.plugin.ui.theme.LocalEnableBlur
import org.lsposed.lsprivilege.plugin.ui.theme.LocalEnableFloatingBottomBar
import org.lsposed.lsprivilege.plugin.ui.theme.LocalEnableFloatingBottomBarBlur
import org.lsposed.lsprivilege.ui.viewmodel.MainScreenViewModel
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavDisplayEffects
import top.yukonga.miuix.kmp.nav.core.rememberNavSystemCornerRadius
import top.yukonga.miuix.kmp.nav.transition.NavSwipeDirection

/** Platform-neutral Compose root; platform entry points only provide ownership and lifecycle. */
@Composable
fun LSPrivilegeAppRoot(
    uiCompositionOwner: UiCompositionOwner,
    appBuildInfo: AppBuildInfo,
    viewModel: MainScreenViewModel,
    onContentReady: () -> Unit = {},
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val selectedMainPage by viewModel.selectedMainPage.collectAsStateWithLifecycle()
    val appSettings = uiState.appSettings
    val uiMode = uiState.uiMode
    val navigator = rememberNavigator(Route.Main)
    val installation by uiCompositionOwner.pluginInstallationState.collectAsStateWithLifecycle()
    LaunchedEffect(installation.phase) {
        if (installation.phase == org.lsposed.lsprivilege.PluginInstallationPhase.Draft ||
            installation.phase == org.lsposed.lsprivilege.PluginInstallationPhase.Failed) {
            navigator.push(Route.PluginInstallation)
        }
    }
    val renderNavigation = remember {
        movableContentOf<@Composable () -> Unit> { content -> content() }
    }
    val systemDensity = LocalDensity.current
    val density = remember(systemDensity, uiState.pageScale) {
        Density(systemDensity.density * uiState.pageScale, systemDensity.fontScale)
    }

    CompositionLocalProvider(
        LocalUiCompositionOwner provides uiCompositionOwner,
        LocalAppBuildInfo provides appBuildInfo,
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
                    appBuildInfo = appBuildInfo,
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
                    onBack = {
                        if (navigator.current() == Route.PluginInstallation &&
                            installation.phase != org.lsposed.lsprivilege.PluginInstallationPhase.Submitting) {
                            uiCompositionOwner.cancelPluginInstallation()
                        }
                        navigator.pop()
                    },
                ) {
                    entry<Route.Main>(swipeDismiss = swipeDismiss) { mainScreenEntry() }
                    entry<Route.About>(swipeDismiss = swipeDismiss) { AboutScreen() }
                    entry<Route.PluginDetails>(swipeDismiss = swipeDismiss) { route ->
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginDetailsScreen(route.pluginKey, onOpenRun = {
                            navigator.setResult("plugin-action-main-page", 1)
                            navigator.popUntil { it == Route.Main }
                        })
                    }
                    entry<Route.PluginUi>(swipeDismiss = NavSwipeDirection.None) { route ->
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginEntryScreen(route.entry, ordinaryPage = true)
                    }
                    entry<Route.PluginEntrySelection>(swipeDismiss = NavSwipeDirection.None) { route ->
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginEntryScreen(route.entry, ordinaryPage = false)
                    }
                    entry<Route.PluginLoadIssues>(swipeDismiss = swipeDismiss) {
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginLoadIssuesScreen()
                    }
                    entry<Route.PluginSelectionDirectory>(swipeDismiss = swipeDismiss) {
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginSelectionDirectoryScreen()
                    }
                    entry<Route.PluginSelectionManagement>(swipeDismiss = NavSwipeDirection.None) { route ->
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginEntryScreen(ordinaryPage = false, managementTarget = route.target)
                    }
                    entry<Route.PluginInstallation>(swipeDismiss = NavSwipeDirection.None) {
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginInstallationScreen()
                    }
                    entry<Route.PluginInstallationDetails>(swipeDismiss = NavSwipeDirection.None) { route ->
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginInstallationScreen(detail = route.kind)
                    }
                    entry<Route.PluginRepository>(swipeDismiss = swipeDismiss) {
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginRepositoryScreen()
                    }
                    entry<Route.PluginRepositorySource>(swipeDismiss = swipeDismiss) { route ->
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginRepositorySourceScreen(route.repositoryId)
                    }
                    entry<Route.PluginRepositoryRelease>(swipeDismiss = swipeDismiss) { route ->
                        org.lsposed.lsprivilege.ui.screen.plugin.PluginRepositoryReleaseScreen(route.releaseKey)
                    }
                    entry<Route.ColorPalette>(swipeDismiss = swipeDismiss) { ColorPaletteScreen() }
                }
            }

            when (uiMode) {
                UiMode.Material -> androidx.compose.material3.Scaffold(
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ) { renderNavigation(navDisplay) }

                UiMode.Miuix -> {
                    val pageBackdrop = rememberBlurBackdrop(uiState.enableBlur)
                    Scaffold {
                        CompositionLocalProvider(LocalPageBackdrop provides pageBackdrop) {
                            GlassMenuHost {
                                Box(Modifier.then(if (pageBackdrop != null) Modifier.layerBackdrop(pageBackdrop) else Modifier)) {
                                    renderNavigation(navDisplay)
                                }
                            }
                        }
                    }
                }
            }
            uiCompositionOwner.PluginRunDialog()
            SideEffect(onContentReady)
        }
    }
}
