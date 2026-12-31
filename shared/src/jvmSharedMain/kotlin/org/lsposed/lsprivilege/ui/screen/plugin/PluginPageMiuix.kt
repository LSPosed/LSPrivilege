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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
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
import org.lsposed.lsprivilege.shared.generated.resources.plugin_install_bundled
import org.lsposed.lsprivilege.shared.generated.resources.plugin_install_archive
import org.lsposed.lsprivilege.shared.generated.resources.plugin_repository
import org.lsposed.lsprivilege.shared.generated.resources.plugin_update
import org.lsposed.lsprivilege.shared.generated.resources.plugin_version
import org.lsposed.lsprivilege.shared.generated.resources.plugin_author
import org.lsposed.lsprivilege.shared.generated.resources.plugins
import org.lsposed.lsprivilege.shared.generated.resources.plugin_more_options
import org.lsposed.lsprivilege.shared.generated.resources.plugin_choice_title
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
import org.lsposed.lsprivilege.ui.component.PluginIcon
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
import androidx.compose.material.icons.filled.MoreVert
import top.yukonga.miuix.kmp.icon.symbol.UploadCloud
import top.yukonga.miuix.kmp.symbol.toImageVector
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
import top.yukonga.miuix.kmp.utils.overScrollVertical
import top.yukonga.miuix.kmp.utils.scrollEndHaptic

@Composable
fun PluginPageMiuix(
    content: PluginPageContent,
    searchStatus: SearchStatus,
    onSearchStatusChange: (SearchStatus) -> Unit,
    sort: PluginSort,
    onSortChange: (PluginSort) -> Unit,
    bottomInnerPadding: Dp,
    isCurrentPage: Boolean,
    onOpenRepository: (() -> Unit)?,
    onRefresh: () -> Unit,
    onInstall: (() -> Unit)?,
    onInstallBundled: (() -> Unit)? = null,
    onToggle: ((String, Boolean) -> Unit)?,
    onOpenDetails: (String) -> Unit,
    onUninstall: ((String) -> Unit)?,
    onAction: ((org.lsposed.lsprivilege.plugin.api.ExactExtensionRef) -> Unit)?,
    onUpdate: ((String) -> Unit)?,
    onShortcut: ((String) -> Unit)?,
) {
    val navigator = org.lsposed.lsprivilege.ui.navigation3.LocalNavigator.current
    val plugins = (content as? PluginPageContent.Ready)?.plugins.orEmpty()
    val scrollBehavior = MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val overlap = rememberTopBarOverlap(listState, scrollBehavior, plugins.isNotEmpty())
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)

    GlassSearchRoute(active = isCurrentPage) {
        androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
            Scaffold(
                modifier = searchStatus.searchPageModifier(),
                topBar = {
                    GlassTopAppBar(
                    expandable = !shouldShowSplitPane(),
                    titleAlpha = LocalRailTitleAlpha.current,
                    centerObstructionStart = LocalRailCenterObstructionStart.current(),
                    defaultWindowInsetsPadding = false,
                    contentModifier = Modifier.miuixPageTopBarInsets().glassSearchBarTransition(searchStatus.shouldExpand(), LocalEnableBlur.current) { 1f },
                    backdrop = backdrop,
                    progressiveBlur = true,
                    title = stringResource(Res.string.plugins),
                    actions = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GlassSearchButton(searchStatus.label) {
                                onSearchStatusChange(searchStatus.copy(current = SearchStatus.Status.EXPANDED))
                            }
                            GlassMenuButton(
                                icon = Icons.Filled.MoreVert,
                                modifier = Modifier.testTag("plugin.more"),
                                contentDescription = stringResource(Res.string.plugin_more_options),
                            ) { dismiss ->
                                PluginSort.entries.forEach { option ->
                                    GlassPopupItem(
                                        text = pluginSortLabel(option),
                                        selected = sort == option,
                                        onClick = { onSortChange(option); dismiss() },
                                    )
                                }
                                HorizontalDivider()
                                GlassPopupItem(
                                    text = stringResource(Res.string.plugin_choice_title),
                                    modifier = Modifier.testTag("plugin.selection.directory"),
                                    onClick = {
                                        dismiss()
                                        navigator.push(org.lsposed.lsprivilege.ui.navigation3.Route.PluginSelectionDirectory)
                                    },
                                )
                                if (onInstallBundled != null) {
                                    GlassPopupItem(
                                        text = stringResource(Res.string.plugin_install_bundled),
                                        onClick = { dismiss(); onInstallBundled() },
                                    )
                                }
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
                isRefreshing = (content as? PluginPageContent.Ready)?.refreshing == true,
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
                    searching = searchStatus.searchText.isNotBlank(),
                    plugins = plugins,
                    listState = listState,
                    modifier = Modifier.fillMaxSize().scrollEndHaptic().overScrollTopAppBar(scrollBehavior)
                        .nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentPadding = contentPadding,
                    onToggle = onToggle,
                    onOpenDetails = onOpenDetails,
                    onUninstall = onUninstall,
                    onAction = onAction,
                    onUpdate = onUpdate,
                    onShortcut = onShortcut,
                    )
                }
            }

            searchStatus.SearchPager(
                onSearchStatusChange = onSearchStatusChange,
            ) { searchListState, searchPadding ->
                PluginModuleList(
                    content = content,
                    searching = searchStatus.searchText.isNotBlank(),
                    plugins = plugins,
                    listState = searchListState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = searchPadding,
                    onToggle = onToggle,
                    onOpenDetails = onOpenDetails,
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
    searching: Boolean,
    plugins: List<PluginModuleItem>,
    listState: LazyListState,
    modifier: Modifier,
    contentPadding: PaddingValues,
    onToggle: ((String, Boolean) -> Unit)?,
    onOpenDetails: (String) -> Unit,
    onUninstall: ((String) -> Unit)?,
    onAction: ((org.lsposed.lsprivilege.plugin.api.ExactExtensionRef) -> Unit)?,
    onUpdate: ((String) -> Unit)?,
    onShortcut: ((String) -> Unit)?,
) {
    LazyColumn(
        state = listState,
        modifier = modifier.focusRestorer().fillMaxHeight().testTag("plugin.list"),
        contentPadding = contentPadding,
        overscrollEffect = null,
    ) {
        if (plugins.isEmpty()) {
            item("status") {
                PluginListStatus(content, searching, Modifier.fillParentMaxHeight().padding(horizontal = 12.dp))
            }
        } else {
            if (!searching && content is PluginPageContent.Ready && content.invalidInstallations.isNotEmpty()) {
                item("issues") {
                    PluginLoadIssuesNotice(content.invalidInstallations.size,
                        Modifier.padding(horizontal = 12.dp).padding(bottom = 12.dp))
                }
            }
            items(plugins, key = PluginModuleItem::key, contentType = { "plugin" }) { plugin ->
                PluginModuleCard(plugin, onToggle, onOpenDetails, onUninstall, onAction, onUpdate, onShortcut)
            }
        }
    }
}


@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PluginModuleCard(
    plugin: PluginModuleItem,
    onToggle: ((String, Boolean) -> Unit)?,
    onOpenDetails: (String) -> Unit,
    onUninstall: ((String) -> Unit)?,
    onAction: ((org.lsposed.lsprivilege.plugin.api.ExactExtensionRef) -> Unit)?,
    onUpdate: ((String) -> Unit)?,
    onShortcut: ((String) -> Unit)?,
) {
    val secondaryContainer = colorScheme.secondaryContainer.copy(alpha = 0.8f)
    val actionIconTint = colorScheme.onSurface.copy(alpha = if (isInDarkTheme()) 0.7f else 0.9f)
    val updateBg = colorScheme.tertiaryContainer.copy(alpha = 0.6f)
    val updateTint = colorScheme.onTertiaryContainer.copy(alpha = 0.8f)
    val hasUpdate = plugin.updateAvailable

    Card(
        modifier = Modifier
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp)
            .testTag("plugin.card.${plugin.key}"),
        insideMargin = PaddingValues(16.dp),
        onClick = { onOpenDetails(plugin.key) },
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            plugin.icon?.let { PluginIcon(it, Modifier.size(40.dp)) }
            Column(Modifier.weight(1f).padding(end = 4.dp)) {
                Text(plugin.name, fontSize = 17.sp, fontWeight = FontWeight(550), color = colorScheme.onSurface)
                Text("${stringResource(Res.string.plugin_version)}: ${plugin.version}", fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp), fontWeight = FontWeight(550), color = colorScheme.onSurfaceVariantSummary)
                if (plugin.author.isNotBlank()) Text("${stringResource(Res.string.plugin_author)}: ${plugin.author}", fontSize = 12.sp, modifier = Modifier.padding(bottom = 1.dp), fontWeight = FontWeight(550), color = colorScheme.onSurfaceVariantSummary)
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
                maxLines = 3,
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
                org.lsposed.lsprivilege.ui.component.ActionChoices(
                    items = plugin.attacks.map { it.name },
                    onSelect = { index -> plugin.attacks.getOrNull(index)?.let { onAction?.invoke(it.exactRef) } },
                ) { choose ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier
                                .heightIn(min = 35.dp)
                                .widthIn(min = 35.dp)
                                .testTag("plugin.action.${plugin.key}")
                                .clip(CircleShape)
                                .background(secondaryContainer)
                                .alpha(if (onAction == null) 0.38f else 1f)
                                .semantics { if (onAction == null) disabled() }
                                .combinedClickable(
                                    enabled = onAction != null,
                                    onClick = choose,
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
            }

            if (plugin.enabled) PluginUiOpenButton(plugin.pluginUiEntries, plugin.key, enabled = !plugin.pending)

            Spacer(Modifier.weight(1f))

            if (hasUpdate) {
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
            }

            IconButton(
                modifier = Modifier.testTag("plugin.uninstall.${plugin.key}")
                    .semantics { if (plugin.withdrawn || plugin.pending || onUninstall == null) disabled() },
                enabled = !plugin.withdrawn && !plugin.pending && onUninstall != null,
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
