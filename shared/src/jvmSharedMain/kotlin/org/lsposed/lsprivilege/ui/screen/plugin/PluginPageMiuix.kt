package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.Res
import org.lsposed.lsprivilege.shared.generated.resources.action
import org.lsposed.lsprivilege.shared.generated.resources.plugin_install_archive
import org.lsposed.lsprivilege.shared.generated.resources.plugin_repository
import org.lsposed.lsprivilege.shared.generated.resources.plugin_search
import org.lsposed.lsprivilege.shared.generated.resources.plugin_sort
import org.lsposed.lsprivilege.shared.generated.resources.plugin_sort_action_first
import org.lsposed.lsprivilege.shared.generated.resources.plugin_sort_enabled_first
import org.lsposed.lsprivilege.shared.generated.resources.plugin_update
import org.lsposed.lsprivilege.shared.generated.resources.plugin_version
import org.lsposed.lsprivilege.shared.generated.resources.plugin_author
import org.lsposed.lsprivilege.shared.generated.resources.plugins
import org.lsposed.lsprivilege.shared.generated.resources.plugins_empty
import org.lsposed.lsprivilege.shared.generated.resources.refresh_complete
import org.lsposed.lsprivilege.shared.generated.resources.refresh_pulling
import org.lsposed.lsprivilege.shared.generated.resources.refresh_refresh
import org.lsposed.lsprivilege.shared.generated.resources.refresh_release
import org.lsposed.lsprivilege.shared.generated.resources.uninstall
import org.lsposed.lsprivilege.ui.component.bottombar.*
import org.lsposed.lsprivilege.ui.util.overScrollTopAppBar
import org.lsposed.lsprivilege.ui.util.rememberTopBarOverlap
import org.lsposed.lsprivilege.ui.util.shouldShowSplitPane
import org.lsposed.lsprivilege.ui.util.horizontalOnly
import org.lsposed.lsprivilege.ui.util.verticalOnly
import org.lsposed.lsprivilege.ui.util.withContentPadding
import org.lsposed.lsprivilege.ui.component.SearchStatus
import org.lsposed.lsprivilege.ui.component.miuix.GlassMenuButton
import org.lsposed.lsprivilege.ui.component.miuix.GlassSearchRoute
import org.lsposed.lsprivilege.ui.component.miuix.GlassSearchButton
import org.lsposed.lsprivilege.ui.component.miuix.SearchPager
import org.lsposed.lsprivilege.ui.component.miuix.searchPageModifier
import org.lsposed.lsprivilege.ui.theme.LocalEnableBlur
import org.lsposed.lsprivilege.ui.theme.isInDarkTheme
import org.lsposed.lsprivilege.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.HorizontalDivider
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.PullToRefresh
import top.yukonga.miuix.kmp.basic.Scaffold
import top.yukonga.miuix.kmp.basic.Switch
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.rememberPullToRefreshState
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.GlassFloatingActionButton
import top.yukonga.miuix.kmp.glass.GlassFloatingActionButtonDefaults
import top.yukonga.miuix.kmp.glass.GlassIconButton
import top.yukonga.miuix.kmp.glass.GlassPopupItem
import top.yukonga.miuix.kmp.glass.GlassTopAppBar
import top.yukonga.miuix.kmp.glass.glassSearchBarTransition
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.AppUninstall
import top.yukonga.miuix.kmp.icon.symbol.Download
import top.yukonga.miuix.kmp.icon.symbol.Sort1
import top.yukonga.miuix.kmp.icon.symbol.UploadCloud
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun PluginPageMiuix(
    content: PluginPageContent,
    query: String,
    onQueryChange: (String) -> Unit,
    actionFirst: Boolean,
    enabledFirst: Boolean,
    onToggleActionFirst: () -> Unit,
    onToggleEnabledFirst: () -> Unit,
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean,
    onOpenRepository: (() -> Unit)?,
    onRefresh: () -> Unit,
    onInstall: (() -> Unit)?,
    onToggle: ((String, Boolean) -> Unit)?,
    onUninstall: ((String) -> Unit)?,
    onAction: ((String) -> Unit)?,
    onUpdate: ((String) -> Unit)?,
    onShortcut: ((String) -> Unit)?,
) {
    val plugins = (content as? PluginPageContent.Ready)?.plugins.orEmpty()
    val searchStatus = SearchStatus(
        label = stringResource(Res.string.plugin_search),
        searchText = query,
        resultStatus = SearchStatus.ResultStatus.SHOW,
    )
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(isCurrentPage) {
        if (!isCurrentPage) searchExpanded = false
    }
    val effectiveSearch = searchStatus.copy(
        current = if (searchExpanded) SearchStatus.Status.EXPANDED else SearchStatus.Status.COLLAPSED,
    )
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val overlap = rememberTopBarOverlap(listState, scrollBehavior, plugins.isNotEmpty())
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)

    GlassSearchRoute(active = isCurrentPage) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            Scaffold(
                modifier = effectiveSearch.searchPageModifier(),
                topBar = {
                    GlassTopAppBar(
                    expandable = !shouldShowSplitPane(),
                    titleAlpha = LocalRailTitleAlpha.current,
                    centerObstructionStart = LocalRailCenterObstructionStart.current(),
                    defaultWindowInsetsPadding = false,
                    contentModifier = Modifier.miuixPageTopBarInsets().glassSearchBarTransition(effectiveSearch.shouldExpand(), LocalEnableBlur.current) { 1f },
                    backdrop = backdrop,
                    progressiveBlur = true,
                    title = stringResource(Res.string.plugins),
                    actions = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassSearchButton(effectiveSearch.label) { searchExpanded = true }
                            GlassMenuButton(
                                icon = MiuixIcons.Symbol.Sort1.toImageVector(),
                                contentDescription = stringResource(Res.string.plugin_sort),
                                active = isCurrentPage,
                            ) { dismiss ->
                                GlassPopupItem(
                                    text = stringResource(Res.string.plugin_sort_action_first),
                                    selected = actionFirst,
                                    onClick = {
                                        onToggleActionFirst()
                                        dismiss()
                                    },
                                )
                                GlassPopupItem(
                                    text = stringResource(Res.string.plugin_sort_enabled_first),
                                    selected = enabledFirst,
                                    onClick = {
                                        onToggleEnabledFirst()
                                        dismiss()
                                    },
                                )
                            }
                        }
                    },
                    navigationIcon = {
                        val icon: @Composable () -> Unit = {
                            Icon(
                                modifier = Modifier.size(28.dp),
                                imageVector = MiuixIcons.Symbol.Download.toImageVector(),
                                tint = colorScheme.onSurface,
                                contentDescription = stringResource(Res.string.plugin_repository),
                            )
                        }
                        if (onOpenRepository != null) {
                            GlassIconButton(onClick = onOpenRepository, content = icon)
                        } else {
                            androidx.compose.foundation.layout.Box(
                                modifier = Modifier.size(48.dp).alpha(0.38f).semantics { disabled() },
                                contentAlignment = Alignment.Center,
                            ) { icon() }
                        }
                    },
                    scrollBehavior = scrollBehavior,
                    isContentScrolled = overlap.value,
                    backgroundAlpha = { if (overlap.value) 1f else 0f },
                )
                },
                floatingActionButton = {
                    val icon: @Composable () -> Unit = {
                        Icon(
                            Icons.Rounded.Add,
                            stringResource(Res.string.plugin_install_archive),
                            modifier = Modifier.size(28.dp),
                            tint = colorScheme.onPrimary,
                        )
                    }
                    if (onInstall != null) {
                        GlassFloatingActionButton(
                            backdrop = backdrop,
                            modifier = Modifier
                                .padding(bottom = bottomInnerPadding + 20.dp, end = 20.dp)
                                .testTag("plugin.install"),
                            onClick = onInstall,
                            content = icon,
                        )
                    } else {
                        androidx.compose.foundation.layout.Box(
                            modifier = Modifier
                                .padding(bottom = bottomInnerPadding + 20.dp, end = 20.dp)
                                .size(GlassFloatingActionButtonDefaults.Size)
                                .clip(CircleShape)
                                .background(colorScheme.primary)
                                .alpha(0.38f)
                                .semantics { disabled() }
                                .testTag("plugin.install"),
                            contentAlignment = Alignment.Center,
                        ) {
                            icon()
                        }
                    }
                },
                popupHost = {},
                contentWindowInsets = miuixPageHorizontalInsets(),
            ) { scaffoldPadding ->
                val innerPadding = scaffoldPadding.verticalOnly()
                val contentPadding = innerPadding.withContentPadding(
                    extraTop = 6.dp,
                    bottom = bottomInnerPadding + GlassFloatingActionButtonDefaults.Size + 20.dp + 12.dp,
                )
                PullToRefresh(
                modifier = Modifier
                    .fillMaxSize()
                    .then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                    .padding(scaffoldPadding.horizontalOnly()),
                isRefreshing = content is PluginPageContent.Loading || (content as? PluginPageContent.Ready)?.refreshing == true,
                pullToRefreshState = rememberPullToRefreshState(),
                onRefresh = onRefresh,
                contentPadding = contentPadding,
                refreshTexts = listOf(
                    stringResource(Res.string.refresh_pulling),
                    stringResource(Res.string.refresh_release),
                    stringResource(Res.string.refresh_refresh),
                    stringResource(Res.string.refresh_complete),
                ),
                ) {
                    PluginModuleList(
                    content = content,
                    plugins = plugins,
                    listState = listState,
                    modifier = Modifier.fillMaxSize().scrollEndHaptic().overScrollTopAppBar(scrollBehavior)
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = contentPadding,
                    onToggle = onToggle,
                    onUninstall = onUninstall,
                    onAction = onAction,
                    onUpdate = onUpdate,
                    onShortcut = onShortcut,
                    )
                }
            }

            effectiveSearch.SearchPager(
                onSearchStatusChange = { next ->
                    searchExpanded = next.shouldExpand()
                    onQueryChange(next.searchText)
                },
            ) { searchListState, searchPadding ->
                PluginModuleList(
                    content = content,
                    plugins = plugins,
                    listState = searchListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = searchPadding,
                    onToggle = onToggle,
                    onUninstall = onUninstall,
                    onAction = onAction,
                    onUpdate = onUpdate,
                    onShortcut = onShortcut,
                )
            }
        }
    }
}

@Composable
private fun PluginModuleList(
    content: PluginPageContent,
    plugins: List<PluginModuleItem>,
    listState: LazyListState,
    modifier: Modifier,
    contentPadding: PaddingValues,
    onToggle: ((String, Boolean) -> Unit)?,
    onUninstall: ((String) -> Unit)?,
    onAction: ((String) -> Unit)?,
    onUpdate: ((String) -> Unit)?,
    onShortcut: ((String) -> Unit)?,
) {
    LazyColumn(
        state = listState,
        modifier = modifier.focusRestorer().fillMaxHeight().testTag("plugin.list"),
        contentPadding = contentPadding,
        overscrollEffect = null,
    ) {
        when (content) {
            PluginPageContent.Loading -> item("loading") { PluginStatusCard("…") }
            is PluginPageContent.Unavailable -> item("unavailable") { PluginStatusCard(content.reason) }
            is PluginPageContent.Ready -> {
                if (plugins.isEmpty()) item("empty") { PluginStatusCard(stringResource(Res.string.plugins_empty)) }
            }
        }
        items(plugins, key = PluginModuleItem::key, contentType = { "plugin" }) { plugin ->
            PluginModuleCard(plugin, onToggle, onUninstall, onAction, onUpdate, onShortcut)
        }
        if (content is PluginPageContent.Ready) {
            items(content.invalidInstallations, key = { "invalid:$it" }) { reason ->
                PluginStatusCard(reason)
            }
        }
    }
}

@Composable
private fun PluginStatusCard(text: String) {
    Card(
        modifier = Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp),
        insideMargin = PaddingValues(16.dp),
    ) {
        Text(text, color = colorScheme.onSurfaceVariantSummary)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PluginModuleCard(
    plugin: PluginModuleItem,
    onToggle: ((String, Boolean) -> Unit)?,
    onUninstall: ((String) -> Unit)?,
    onAction: ((String) -> Unit)?,
    onUpdate: ((String) -> Unit)?,
    onShortcut: ((String) -> Unit)?,
) {
    val secondaryContainer = colorScheme.secondaryContainer.copy(alpha = 0.8f)
    val actionIconTint = colorScheme.onSurface.copy(alpha = if (isInDarkTheme()) 0.7f else 0.9f)
    val updateBg = colorScheme.tertiaryContainer.copy(alpha = 0.6f)
    val updateTint = colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
    val hasUpdate = plugin.updateAvailable
    var expanded by rememberSaveable(plugin.key) { mutableStateOf(false) }

    Card(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp)
            .testTag("plugin.card.${plugin.key}"),
        insideMargin = PaddingValues(16.dp),
        onClick = if (plugin.description.isNotBlank()) ({ expanded = !expanded }) else null,
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                Text(plugin.name, fontSize = 17.sp, fontWeight = FontWeight(550), color = colorScheme.onSurface)
                Text("${stringResource(Res.string.plugin_version)}: ${plugin.version}", fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp), fontWeight = FontWeight(550), color = colorScheme.onSurfaceVariantSummary)
                Text("${stringResource(Res.string.plugin_author)}: ${plugin.author}", fontSize = 12.sp, modifier = Modifier.padding(bottom = 1.dp), fontWeight = FontWeight(550), color = colorScheme.onSurfaceVariantSummary)
            }
            Switch(
                modifier = Modifier.testTag("plugin.toggle.${plugin.key}"),
                enabled = !plugin.withdrawn && onToggle != null,
                checked = plugin.enabled,
                onCheckedChange = { if (it != plugin.enabled) onToggle?.invoke(plugin.key, it) },
            )
        }

        if (plugin.description.isNotBlank()) {
            Text(
                text = plugin.description,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                fontSize = 14.sp,
                color = colorScheme.onSurfaceVariantSummary,
                textDecoration = TextDecoration.None,
            )
        }

        HorizontalDivider(
            modifier = Modifier.padding(vertical = 8.dp),
            thickness = 0.5.dp,
            color = colorScheme.outline.copy(alpha = 0.5f),
        )

        Row(verticalAlignment = Alignment.CenterVertically) {
            AnimatedVisibility(visible = plugin.enabled && plugin.actionAvailable, enter = fadeIn(), exit = fadeOut()) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier
                            .heightIn(min = 35.dp)
                            .widthIn(min = 35.dp)
                            .clip(CircleShape)
                            .background(secondaryContainer)
                            .alpha(if (onAction == null) 0.38f else 1f)
                            .semantics { if (onAction == null) disabled() }
                            .combinedClickable(
                                enabled = onAction != null,
                                onClick = { onAction?.invoke(plugin.key) },
                                onLongClick = onShortcut?.let { shortcut -> { shortcut(plugin.key) } },
                            )
                            .padding(
                                start = if (!hasUpdate) 6.dp else 0.dp,
                                end = if (!hasUpdate) 8.dp else 0.dp,
                            ),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Rounded.PlayArrow, stringResource(Res.string.action), Modifier.size(24.dp), tint = actionIconTint)
                        if (!hasUpdate) {
                            Text(stringResource(Res.string.action), Modifier.padding(start = 3.dp, end = 4.dp), color = actionIconTint, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                        }
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            IconButton(
                modifier = Modifier.padding(end = 8.dp),
                enabled = hasUpdate && onUpdate != null,
                backgroundColor = updateBg,
                minHeight = 35.dp,
                minWidth = 35.dp,
                onClick = { onUpdate?.invoke(plugin.key) },
            ) {
                Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(MiuixIcons.Symbol.UploadCloud.toImageVector(), stringResource(Res.string.plugin_update), Modifier.size(20.dp), tint = updateTint)
                    Text(stringResource(Res.string.plugin_update), Modifier.padding(start = 4.dp, end = 3.dp), color = updateTint, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                }
            }

            IconButton(
                modifier = Modifier.testTag("plugin.uninstall.${plugin.key}")
                    .semantics { if (plugin.withdrawn || onUninstall == null) disabled() },
                enabled = !plugin.withdrawn && onUninstall != null,
                minHeight = 35.dp,
                minWidth = 35.dp,
                onClick = { onUninstall?.invoke(plugin.key) },
                backgroundColor = secondaryContainer,
            ) {
                Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(MiuixIcons.Symbol.AppUninstall.toImageVector(), stringResource(Res.string.uninstall), Modifier.size(20.dp), tint = actionIconTint)
                    AnimatedVisibility(visible = !plugin.actionAvailable || !hasUpdate, enter = expandHorizontally(), exit = shrinkHorizontally()) {
                        Text(stringResource(Res.string.uninstall), Modifier.padding(start = 4.dp, end = 3.dp), color = actionIconTint, fontWeight = FontWeight.Medium, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}
