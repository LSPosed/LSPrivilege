package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.SmallExtendedFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTopAppBarState
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.Res
import org.lsposed.lsprivilege.shared.generated.resources.action
import org.lsposed.lsprivilege.shared.generated.resources.plugin_author
import org.lsposed.lsprivilege.shared.generated.resources.plugin_install_bundled
import org.lsposed.lsprivilege.shared.generated.resources.plugin_install_archive
import org.lsposed.lsprivilege.shared.generated.resources.plugin_repository
import org.lsposed.lsprivilege.shared.generated.resources.plugin_update
import org.lsposed.lsprivilege.shared.generated.resources.plugin_version
import org.lsposed.lsprivilege.shared.generated.resources.plugins
import org.lsposed.lsprivilege.shared.generated.resources.plugin_more_options
import org.lsposed.lsprivilege.shared.generated.resources.plugin_choice_title
import org.lsposed.lsprivilege.shared.generated.resources.uninstall
import org.lsposed.lsprivilege.ui.component.material.ExpressiveScaffold
import org.lsposed.lsprivilege.ui.component.material.ExpressiveSwitch
import org.lsposed.lsprivilege.ui.component.material.SearchAppBar
import org.lsposed.lsprivilege.ui.component.PluginIcon
import org.lsposed.lsprivilege.ui.component.material.TonalCard

@Composable
fun PluginPageMaterial(
    content: PluginPageContent,
    query: String,
    onQueryChange: (String) -> Unit,
    sort: PluginSort,
    onSortChange: (PluginSort) -> Unit,
    bottomInnerPadding: Dp,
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
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior(rememberTopAppBarState())
    val listState = rememberLazyListState()
    val searchListState = rememberLazyListState()
    val snackbarHostState = remember { SnackbarHostState() }
    val refreshState = rememberPullToRefreshState()
    val fabExpanded by remember {
        var lastIndex = 0
        var lastOffset = 0
        derivedStateOf {
            val currentIndex = listState.firstVisibleItemIndex
            val currentOffset = listState.firstVisibleItemScrollOffset
            val expanded = currentIndex == 0 || currentIndex < lastIndex || currentOffset < lastOffset
            lastIndex = currentIndex
            lastOffset = currentOffset
            expanded
        }
    }

    ExpressiveScaffold(
        topBar = {
            SearchAppBar(
                title = { Text(stringResource(Res.string.plugins)) },
                searchText = query,
                onSearchTextChange = onQueryChange,
                onClearClick = { onQueryChange("") },
                snackbarHostState = snackbarHostState,
                navigationIcon = {
                    IconButton(
                        enabled = onOpenRepository != null,
                        onClick = { onOpenRepository?.invoke() },
                    ) {
                        Icon(Icons.Outlined.Cloud, stringResource(Res.string.plugin_repository))
                    }
                },
                actions = {
                    var menuExpanded by remember { mutableStateOf(false) }
                    androidx.compose.foundation.layout.Box {
                        IconButton(onClick = { menuExpanded = true }, modifier = Modifier.testTag("plugin.more")) {
                            Icon(Icons.Filled.MoreVert, stringResource(Res.string.plugin_more_options))
                        }
                        DropdownMenuPopup(
                            expanded = menuExpanded,
                            onDismissRequest = { menuExpanded = false },
                        ) {
                            DropdownMenuGroup(shapes = MenuDefaults.groupShapes()) {
                                PluginSort.entries.forEachIndexed { index, option ->
                                    SelectableDropdownMenuItem(
                                        selected = sort == option,
                                        onClick = { onSortChange(option); menuExpanded = false },
                                        text = { Text(pluginSortLabel(option)) },
                                        leadingIcon = if (sort == option) ({ Icon(Icons.Filled.Check, null) }) else null,
                                        shapes = MenuDefaults.itemShape(index = index, count = PluginSort.entries.size),
                                    )
                                }
                            }
                            DropdownMenuGroup(shapes = MenuDefaults.groupShapes()) {
                                androidx.compose.material3.DropdownMenuItem(
                                    text = { Text(stringResource(Res.string.plugin_choice_title)) },
                                    modifier = Modifier.testTag("plugin.selection.directory"),
                                    onClick = {
                                        menuExpanded = false
                                        navigator.push(org.lsposed.lsprivilege.ui.navigation3.Route.PluginSelectionDirectory)
                                    },
                                )
                                if (onInstallBundled != null) {
                                    androidx.compose.material3.DropdownMenuItem(
                                        text = { Text(stringResource(Res.string.plugin_install_bundled)) },
                                        onClick = { menuExpanded = false; onInstallBundled() },
                                    )
                                }
                            }
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
                searchContent = { searchBottomPadding, _ ->
                    PluginMaterialList(
                        content = content,
                        searching = query.isNotBlank(),
                        plugins = plugins,
                        listState = searchListState,
                        bottomPadding = searchBottomPadding,
                        onToggle = onToggle,
                        onOpenDetails = onOpenDetails,
                        onUninstall = onUninstall,
                        onAction = onAction,
                        onUpdate = onUpdate,
                        onShortcut = onShortcut,
                    )
                },
            )
        },
        floatingActionButton = {
            if (onInstall != null) {
                SmallExtendedFloatingActionButton(
                    modifier = Modifier.padding(bottom = bottomInnerPadding).testTag("plugin.install"),
                    expanded = fabExpanded,
                    onClick = onInstall,
                    icon = { Icon(Icons.Filled.Add, stringResource(Res.string.plugin_install_archive)) },
                    text = { Text(stringResource(Res.string.plugin_install_archive)) },
                )
            } else {
                Surface(
                    modifier = Modifier
                        .padding(bottom = bottomInnerPadding)
                        .defaultMinSize(minHeight = 56.dp)
                        .alpha(0.38f)
                        .semantics { disabled() }
                        .testTag("plugin.install"),
                    shape = FloatingActionButtonDefaults.smallShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Filled.Add, stringResource(Res.string.plugin_install_archive))
                        Text(stringResource(Res.string.plugin_install_archive))
                    }
                }
            }
        },
        contentWindowInsets = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        PullToRefreshBox(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            isRefreshing = (content as? PluginPageContent.Ready)?.refreshing == true,
            onRefresh = onRefresh,
            state = refreshState,
            indicator = {
                PullToRefreshDefaults.LoadingIndicator(
                    modifier = Modifier.align(Alignment.TopCenter),
                    isRefreshing = (content as? PluginPageContent.Ready)?.refreshing == true,
                    state = refreshState,
                )
            },
        ) {
            PluginMaterialList(
                content = content,
                searching = query.isNotBlank(),
                plugins = plugins,
                listState = listState,
                bottomPadding = bottomInnerPadding,
                modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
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

@Composable
private fun PluginMaterialList(
    content: PluginPageContent,
    searching: Boolean,
    plugins: List<PluginModuleItem>,
    listState: LazyListState,
    bottomPadding: Dp,
    modifier: Modifier = Modifier,
    onToggle: ((String, Boolean) -> Unit)?,
    onOpenDetails: (String) -> Unit,
    onUninstall: ((String) -> Unit)?,
    onAction: ((org.lsposed.lsprivilege.plugin.api.ExactExtensionRef) -> Unit)?,
    onUpdate: ((String) -> Unit)?,
    onShortcut: ((String) -> Unit)?,
) {
    LazyColumn(
        state = listState,
        modifier = modifier.fillMaxSize().testTag("plugin.list"),
        verticalArrangement = Arrangement.spacedBy(13.dp),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp + bottomPadding + 56.dp + 16.dp),
    ) {
        if (plugins.isEmpty()) {
            item("status") { PluginListStatus(content, searching, Modifier.fillParentMaxHeight()) }
        } else {
            if (!searching && content is PluginPageContent.Ready && content.invalidInstallations.isNotEmpty()) {
                item("issues") { PluginLoadIssuesNotice(content.invalidInstallations.size) }
            }
            items(plugins, key = PluginModuleItem::key, contentType = { "plugin" }) { plugin ->
                PluginMaterialCard(plugin, onToggle, onOpenDetails, onUninstall, onAction, onUpdate, onShortcut)
            }
        }
    }

}

@Composable
private fun PluginMaterialCard(
    plugin: PluginModuleItem,
    onToggle: ((String, Boolean) -> Unit)?,
    onOpenDetails: (String) -> Unit,
    onUninstall: ((String) -> Unit)?,
    onAction: ((org.lsposed.lsprivilege.plugin.api.ExactExtensionRef) -> Unit)?,
    onUpdate: ((String) -> Unit)?,
    onShortcut: ((String) -> Unit)?,
) {
    val hasDescription = plugin.description.isNotBlank()

    TonalCard(
        modifier = Modifier.fillMaxWidth().testTag("plugin.card.${plugin.key}"),
        onClick = { onOpenDetails(plugin.key) },
    ) {
        Column(Modifier.padding(16.dp, 14.dp, 16.dp, 10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically) {
                plugin.icon?.let { PluginIcon(it, Modifier.size(40.dp)) }
                Column(Modifier.weight(1f)) {
                    Text(plugin.name, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${stringResource(Res.string.plugin_version)}: ${plugin.version}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (plugin.author.isNotBlank()) Text(
                        "${stringResource(Res.string.plugin_author)}: ${plugin.author}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                ExpressiveSwitch(
                    modifier = Modifier.testTag("plugin.toggle.${plugin.key}"),
                    enabled = !plugin.withdrawn && onToggle != null,
                    checked = plugin.enabled,
                    onCheckedChange = { onToggle?.invoke(plugin.key, it) },
                )
            }

            if (hasDescription) {
                Text(
                    plugin.description,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    maxLines = 3,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            HorizontalDivider(thickness = Dp.Hairline)
            Spacer(Modifier.size(4.dp))

            Row(verticalAlignment = Alignment.CenterVertically) {
                AnimatedVisibility(visible = plugin.enabled && plugin.actionAvailable, enter = fadeIn(), exit = fadeOut()) {
                    org.lsposed.lsprivilege.ui.component.ActionChoices(
                        items = plugin.attacks.map { it.name },
                        onSelect = { index -> plugin.attacks.getOrNull(index)?.let { onAction?.invoke(it.exactRef) } },
                    ) { choose ->
                        CombinedClickableButton(
                            enabled = onAction != null,
                            onClick = choose,
                            onLongClick = onShortcut?.let { shortcut -> { shortcut(plugin.key) } },
                            modifier = Modifier.defaultMinSize(52.dp, 32.dp).testTag("plugin.action.${plugin.key}"),
                            shape = ButtonDefaults.filledTonalShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            ),
                            contentPadding = ButtonDefaults.TextButtonContentPadding,
                        ) {
                            Icon(Icons.Outlined.PlayArrow, null, Modifier.size(20.dp))
                            if (!plugin.updateAvailable) {
                                Text(stringResource(Res.string.action), Modifier.padding(start = 7.dp))
                            }
                        }
                    }
                }

                if (plugin.enabled) PluginUiOpenButton(plugin.pluginUiEntries, plugin.key, enabled = !plugin.pending)

                Spacer(Modifier.weight(1f, true))

                AnimatedVisibility(visible = plugin.updateAvailable, enter = fadeIn(), exit = fadeOut()) {
                    Row {
                        Button(
                            modifier = Modifier.defaultMinSize(52.dp, 32.dp),
                            enabled = plugin.updateAvailable && onUpdate != null,
                            onClick = { onUpdate?.invoke(plugin.key) },
                            shape = ButtonDefaults.textShape,
                            contentPadding = ButtonDefaults.TextButtonContentPadding,
                        ) {
                            Icon(Icons.Outlined.Download, null, Modifier.size(20.dp))
                            Text(stringResource(Res.string.plugin_update), Modifier.padding(start = 7.dp))
                        }
                        Spacer(Modifier.width(12.dp))
                    }
                }

                FilledTonalButton(
                    modifier = Modifier.defaultMinSize(52.dp, 32.dp).testTag("plugin.uninstall.${plugin.key}"),
                    enabled = !plugin.withdrawn && !plugin.pending && onUninstall != null,
                    onClick = { onUninstall?.invoke(plugin.key) },
                    contentPadding = ButtonDefaults.TextButtonContentPadding,
                ) {
                    Icon(Icons.Outlined.Delete, null, Modifier.size(20.dp))
                    if (!plugin.actionAvailable || !plugin.updateAvailable) {
                        Text(stringResource(Res.string.uninstall), Modifier.padding(start = 7.dp))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CombinedClickableButton(
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape = ButtonDefaults.shape,
    colors: ButtonColors = ButtonDefaults.buttonColors(),
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
    interactionSource: MutableInteractionSource = remember { MutableInteractionSource() },
    content: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit,
) {
    Surface(
        modifier = modifier
            .semantics { role = Role.Button }
            .clip(shape)
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                enabled = enabled,
                onClick = onClick,
                onLongClick = onLongClick,
            ),
        shape = shape,
        color = if (enabled) colors.containerColor else colors.disabledContainerColor,
        contentColor = if (enabled) colors.contentColor else colors.disabledContentColor,
    ) {
        ProvideTextStyle(MaterialTheme.typography.labelLarge) {
            Row(
                Modifier.defaultMinSize(ButtonDefaults.MinWidth, ButtonDefaults.MinHeight).padding(contentPadding),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
    }
}
