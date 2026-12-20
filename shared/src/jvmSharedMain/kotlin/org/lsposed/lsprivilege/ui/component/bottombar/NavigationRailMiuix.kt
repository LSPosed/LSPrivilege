package org.lsposed.lsprivilege.ui.component.bottombar

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.LocalMainPagerState
import top.yukonga.miuix.kmp.basic.NavigationRail
import top.yukonga.miuix.kmp.basic.NavigationRailItem
import top.yukonga.miuix.kmp.basic.NavigationRailValue
import top.yukonga.miuix.kmp.basic.rememberNavigationRailState
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
fun NavigationRailMiuix(
    navigationBadge: NavigationBadgeState,
    destinations: List<MainNavigationDestination>,
    pageCount: Int,
    fullFeatured: Boolean,
    expanded: Boolean,
    onExpandedChanged: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (!fullFeatured) return

    val mainState = LocalMainPagerState.current

    val items = destinations.take(pageCount).map { destination ->
        Pair(stringResource(destination.label), destination.miuixIcon)
    }
    val state = rememberNavigationRailState(
        initialValue = if (expanded) {
            NavigationRailValue.Expanded
        } else {
            NavigationRailValue.Collapsed
        },
    )
    LaunchedEffect(state.currentValue) {
        onExpandedChanged(state.isExpanded)
    }

    NavigationRail(
        modifier = modifier,
        state = state,
        color = MiuixTheme.colorScheme.surface,
        expandContentDescription = stringResource(Res.string.nav_rail_expand),
        collapseContentDescription = stringResource(Res.string.nav_rail_collapse),
    ) {
        items.forEachIndexed { index, (label, icon) ->
            NavigationRailItem(
                modifier = if (destinations[index] == MainNavigationDestination.Run) Modifier.testTag("main.nav.run") else Modifier,
                selected = mainState.selectedPage == index,
                onClick = {
                    mainState.animateToPage(index)
                },
                icon = icon,
                label = label,
                badge = navigationBadgeFor(index, navigationBadge),
            )
        }
    }
}
