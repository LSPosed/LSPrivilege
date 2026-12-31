package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.foundation.layout.Box
import androidx.compose.material.icons.Icons as MaterialIcons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import org.lsposed.lsprivilege.PluginRepositoryUiState
import org.lsposed.lsprivilege.PluginRepositoryReleaseUi
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.component.CatalogItemCard
import org.lsposed.lsprivilege.ui.component.CenteredListState
import org.lsposed.lsprivilege.ui.component.SearchStatus
import org.lsposed.lsprivilege.ui.component.material.ExpressiveScaffold
import org.lsposed.lsprivilege.ui.component.material.SearchAppBar
import org.lsposed.lsprivilege.ui.component.miuix.GlassSearchRoute
import org.lsposed.lsprivilege.ui.component.miuix.GlassSearchButton
import org.lsposed.lsprivilege.ui.component.miuix.GlassMenuButton
import org.lsposed.lsprivilege.ui.component.miuix.SearchPager
import org.lsposed.lsprivilege.ui.component.miuix.searchPageModifier
import org.lsposed.lsprivilege.ui.icon.Icons
import org.lsposed.lsprivilege.ui.theme.LocalEnableBlur
import org.lsposed.lsprivilege.ui.util.rememberBlurBackdrop
import org.lsposed.lsprivilege.ui.util.rememberTopBarOverlap
import org.lsposed.lsprivilege.ui.util.shouldShowSplitPane
import org.lsposed.lsprivilege.ui.util.horizontalOnly
import org.lsposed.lsprivilege.ui.util.verticalOnly
import org.lsposed.lsprivilege.ui.util.withContentPadding
import top.yukonga.miuix.kmp.blur.layerBackdrop
import top.yukonga.miuix.kmp.glass.glassSearchBarTransition
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.PluginRepositoryConfigInput
import org.lsposed.lsprivilege.PluginRepositoryKeyUi
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.component.BackTopBar
import org.lsposed.lsprivilege.ui.component.InputField
import org.lsposed.lsprivilege.ui.component.PluginInformationField
import org.lsposed.lsprivilege.ui.component.PluginInformationText
import org.lsposed.lsprivilege.ui.component.PluginInformationGroup
import org.lsposed.lsprivilege.ui.component.dialog.ConfirmResult
import org.lsposed.lsprivilege.ui.component.dialog.rememberConfirmDialog
import org.lsposed.lsprivilege.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.ui.kit.Spacing
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator
import org.lsposed.lsprivilege.ui.navigation3.Route

@Composable
fun PluginRepositoryScreen() {
    val owner = LocalUiCompositionOwner.current
    val state by owner.pluginRepositoryState.collectAsStateWithLifecycle()
    val navigator = LocalNavigator.current
    var query by rememberSaveable { mutableStateOf("") }
    var showingSources by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(owner) { owner.refreshPluginRepositories() }
    NavigationBackHandler(
        state = rememberNavigationEventState(currentInfo = NavigationEventInfo.None),
        isBackEnabled = showingSources,
        onBackCompleted = { showingSources = false },
    )
    if (showingSources) {
        RepositorySources(state, onBack = { showingSources = false })
        return
    }
    val releases = state.releases.filter { release ->
        query.isBlank() || listOf(release.name, release.release.groupId, release.release.artifactId,
            release.author, release.versionName, release.repositoryId).any { it.contains(query, ignoreCase = true) }
    }
    val onRefresh: () -> Unit = { owner.refreshPluginRepositories() }
    val onOpenSources = { showingSources = true }
    when (LocalUiMode.current) {
        UiMode.Material -> RepositoryMaterial(state, releases, query, { query = it }, navigator::pop, onRefresh, onOpenSources)
        UiMode.Miuix -> RepositoryMiuix(state, releases, query, { query = it }, navigator::pop, onRefresh, onOpenSources)
    }
}

// Layout source: KernelSU 747fc27, screen/modulerepo/ModuleRepoMaterial.kt.
@Composable
private fun RepositoryMaterial(
    state: PluginRepositoryUiState,
    releases: List<PluginRepositoryReleaseUi>,
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSources: () -> Unit,
) {
    val scrollBehavior = androidx.compose.material3.TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    val listState = rememberLazyListState()
    val searchListState = rememberLazyListState()
    ExpressiveScaffold(
        modifier = Modifier.testTag("plugin.repository"),
        topBar = {
            SearchAppBar(
                title = { androidx.compose.material3.Text(stringResource(Res.string.plugin_repository)) },
                searchText = query, onSearchTextChange = onQueryChange, onClearClick = { onQueryChange("") },
                snackbarHostState = remember { androidx.compose.material3.SnackbarHostState() },
                scrollBehavior = scrollBehavior,
                navigationIcon = {
                    androidx.compose.material3.IconButton(onClick = onBack) {
                        androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.ArrowBack.material, stringResource(Res.string.action_back))
                    }
                },
                actions = {
                    var menuExpanded by remember { mutableStateOf(false) }
                    Box {
                        androidx.compose.material3.IconButton(onClick = { menuExpanded = true }) {
                            androidx.compose.material3.Icon(MaterialIcons.Filled.MoreVert, stringResource(Res.string.repository_actions))
                        }
                        androidx.compose.material3.DropdownMenu(menuExpanded, { menuExpanded = false }) {
                            androidx.compose.material3.DropdownMenuItem(
                                text = { androidx.compose.material3.Text(stringResource(Res.string.repository_source_configuration)) },
                                onClick = { menuExpanded = false; onOpenSources() },
                            )
                            androidx.compose.material3.DropdownMenuItem(
                                text = { androidx.compose.material3.Text(stringResource(Res.string.repository_reload_local)) },
                                enabled = !state.loading, onClick = { menuExpanded = false; onRefresh() },
                            )
                        }
                    }
                },
                searchContent = { bottomPadding, _ ->
                    RepositoryContent(state, releases, query, searchListState, Modifier.fillMaxSize(),
                        PaddingValues(start = 16.dp, end = 16.dp, bottom = bottomPadding + 16.dp))
                },
            )
        },
    ) { padding ->
        RepositoryContent(state, releases, query, listState,
            Modifier.fillMaxSize().padding(padding).nestedScroll(scrollBehavior.nestedScrollConnection),
            PaddingValues(horizontal = 16.dp, vertical = 6.dp))
    }
}

// Layout source: KernelSU 747fc27, screen/modulerepo/ModuleRepoMiuix.kt.
@Composable
private fun RepositoryMiuix(
    state: PluginRepositoryUiState,
    releases: List<PluginRepositoryReleaseUi>,
    query: String,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenSources: () -> Unit,
) {
    val label = stringResource(Res.string.plugin_search)
    var searchStatus by remember {
        mutableStateOf(SearchStatus(label, query,
            current = if (query.isNotBlank()) SearchStatus.Status.EXPANDED else SearchStatus.Status.COLLAPSED,
            resultStatus = SearchStatus.ResultStatus.SHOW))
    }
    val scrollBehavior = top.yukonga.miuix.kmp.basic.MiuixScrollBehavior()
    val listState = rememberLazyListState()
    val overlap = rememberTopBarOverlap(listState, scrollBehavior, releases.isNotEmpty())
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    GlassSearchRoute(active = true) {
        Box(Modifier.fillMaxSize().testTag("plugin.repository")) {
            top.yukonga.miuix.kmp.basic.Scaffold(
                modifier = searchStatus.searchPageModifier(),
                topBar = {
                    top.yukonga.miuix.kmp.glass.GlassTopAppBar(
                        expandable = !shouldShowSplitPane(),
                        contentModifier = Modifier.glassSearchBarTransition(searchStatus.shouldExpand(), LocalEnableBlur.current) { 1f },
                        backdrop = backdrop, progressiveBlur = true,
                        title = stringResource(Res.string.plugin_repository),
                        navigationIcon = {
                            top.yukonga.miuix.kmp.glass.GlassIconButton(onClick = onBack) {
                                top.yukonga.miuix.kmp.basic.Icon(Icons.AutoMirrored.Filled.ArrowBack.material,
                                    stringResource(Res.string.action_back), tint = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurface)
                            }
                        },
                        actions = {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                GlassSearchButton(label) { searchStatus = searchStatus.copy(current = SearchStatus.Status.EXPANDED) }
                                GlassMenuButton(MaterialIcons.Filled.MoreVert, stringResource(Res.string.repository_actions)) { dismiss ->
                                    top.yukonga.miuix.kmp.glass.GlassPopupItem(
                                        text = stringResource(Res.string.repository_source_configuration),
                                        onClick = { dismiss(); onOpenSources() },
                                    )
                                    top.yukonga.miuix.kmp.glass.GlassPopupItem(
                                        text = stringResource(Res.string.repository_reload_local),
                                        enabled = !state.loading, onClick = { dismiss(); onRefresh() },
                                    )
                                }
                            }
                        },
                        scrollBehavior = scrollBehavior, isContentScrolled = overlap.value,
                        backgroundAlpha = { if (overlap.value) 1f else 0f },
                    )
                }, popupHost = {},
            ) { padding ->
                RepositoryContent(state, releases, query, listState,
                    Modifier.fillMaxSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                        .padding(padding.horizontalOnly()).padding(horizontal = 12.dp).nestedScroll(scrollBehavior.nestedScrollConnection),
                    padding.verticalOnly().withContentPadding(extraTop = 6.dp))
            }
            searchStatus.SearchPager(onSearchStatusChange = {
                searchStatus = it
                onQueryChange(it.searchText)
            }) { searchListState, padding ->
                RepositoryContent(state, releases, query, searchListState, Modifier.fillMaxSize().padding(horizontal = 12.dp), padding)
            }
        }
    }
}

@Composable
private fun RepositoryContent(
    state: PluginRepositoryUiState,
    releases: List<PluginRepositoryReleaseUi>,
    query: String,
    listState: LazyListState,
    modifier: Modifier,
    contentPadding: PaddingValues,
) {
    val kit = LocalUiKit.current
    val navigator = LocalNavigator.current
    if (releases.isEmpty()) {
        CenteredListState(
            message = state.failure ?: stringResource(when {
                state.loading || !state.loaded -> Res.string.repository_loading_local
                query.isNotBlank() -> Res.string.repository_no_matches
                state.sources.isEmpty() -> Res.string.repository_unconfigured
                else -> Res.string.repository_no_releases
            }),
            loading = state.loading,
            modifier = modifier.padding(contentPadding),
            detail = if (!state.loading && query.isBlank() && state.failure == null)
                stringResource(Res.string.repository_network_deferred) else null,
        )
        return
    }
    LazyColumn(modifier, state = listState, contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(13.dp)) {
        item("cache") { kit.Body(stringResource(Res.string.repository_network_deferred), Modifier.padding(horizontal = 4.dp)) }
        state.failure?.let { failure -> item("failure") { kit.Body(failure, Modifier.padding(horizontal = 4.dp)) } }
        if (state.sources.any { it.stale }) item("stale") {
            kit.Body(stringResource(Res.string.repository_cache_stale), Modifier.padding(horizontal = 4.dp))
        }
        items(releases, key = { "release:${it.key}" }) { release ->
            CatalogItemCard(
                title = release.name,
                metadata = listOf("${release.release.groupId}:${release.release.artifactId}") + listOfNotNull(
                    release.author.takeIf(String::isNotBlank)?.let { "${stringResource(Res.string.plugin_author)}: $it" }),
                description = release.description,
                footer = (listOf("${release.versionName} · ${release.release.variant} · ${release.repositoryId}") +
                    listOfNotNull(when (release.installed) {
                        true -> stringResource(Res.string.repository_installed)
                        null -> stringResource(Res.string.repository_installed_unknown)
                        false -> null
                    })).joinToString(" · "),
                onClick = { navigator.push(Route.PluginRepositoryRelease(release.key)) },
            )
        }
    }
}

@Composable
private fun RepositorySources(state: PluginRepositoryUiState, onBack: () -> Unit) {
    val kit = LocalUiKit.current
    val navigator = LocalNavigator.current
    kit.Page(topBar = { BackTopBar(stringResource(Res.string.repository_source_configuration), onBack) }, bottomBar = {}) {
        LazyColumn(Modifier.fillMaxSize().navigationBarsPadding().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
            item("add") {
                kit.TextAction(stringResource(Res.string.repository_add_source)) { navigator.push(Route.PluginRepositorySource()) }
            }
            state.failure?.let { failure -> item("failure") { kit.Banner(failure, warn = false) } }
            if (state.sources.isEmpty()) item("empty") { kit.Body(stringResource(Res.string.repository_unconfigured), Modifier) }
            items(state.sources, key = { "source:${it.repositoryId}" }) { source ->
                kit.Section(source.repositoryId) {
                    source.baseUrl?.let { kit.Body(it, Modifier) }
                    kit.Body(stringResource(when {
                        source.configurationFailure != null -> Res.string.repository_invalid_source
                        !source.enabled -> Res.string.plugin_disabled
                        source.catalogGeneration == null -> Res.string.repository_no_cache
                        source.stale -> Res.string.repository_cache_stale
                        else -> Res.string.repository_cache_available
                    }), Modifier)
                    source.configurationFailure?.let { kit.Banner(it, warn = false) }
                    source.lastFailure?.let { kit.Banner(it, warn = false) }
                    kit.TextAction(stringResource(Res.string.repository_edit_source)) {
                        navigator.push(Route.PluginRepositorySource(source.repositoryId))
                    }
                }
            }
            items(state.downloads, key = { "download:${it.downloadId}" }) { download ->
                PluginInformationGroup(stringResource(Res.string.repository_saved_download), listOf(
                    PluginInformationField(stringResource(Res.string.repository_source_id), download.repositoryId),
                    PluginInformationField(stringResource(Res.string.plugin_package),
                        "${download.release.groupId}:${download.release.artifactId}:${download.release.version}:${download.release.variant}"),
                    PluginInformationField(stringResource(Res.string.plugin_status), stringResource(when (download.status) {
                        "PREPARED" -> Res.string.repository_download_prepared
                        "DOWNLOADING" -> Res.string.repository_download_running
                        "COMPLETED" -> Res.string.repository_download_complete
                        "CANCELED" -> Res.string.repository_download_canceled
                        else -> Res.string.repository_download_failed
                    })),
                    PluginInformationField(stringResource(Res.string.repository_download_bytes), "${download.bytesRead} / ${download.totalBytes}"),
                ) + listOfNotNull(download.diagnostic?.let {
                    PluginInformationField(stringResource(Res.string.plugin_command_failed), it)
                }))
            }
        }
    }
}

@Composable
fun PluginRepositoryReleaseScreen(releaseKey: String) {
    val owner = LocalUiCompositionOwner.current
    val state by owner.pluginRepositoryState.collectAsStateWithLifecycle()
    LaunchedEffect(owner) { if (!state.loaded) owner.refreshPluginRepositories() }
    val release = state.releases.singleOrNull { it.key == releaseKey }
    val kit = LocalUiKit.current
    val navigator = LocalNavigator.current
    kit.Page(topBar = { BackTopBar(release?.name ?: stringResource(Res.string.repository_release_details), navigator::pop) }, bottomBar = {}) {
        LazyColumn(Modifier.fillMaxSize().testTag("plugin.repository.release").navigationBarsPadding().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
            if (!state.loaded) item("loading") {
                state.failure?.let { kit.Banner(it, warn = false) }
                    ?: kit.Body(stringResource(Res.string.repository_loading_local), Modifier)
                if (state.failure != null) kit.SecondaryButton(stringResource(Res.string.repository_reload_local), !state.loading) {
                    owner.refreshPluginRepositories()
                }
            }
            else if (release == null) item("missing") { kit.Body(stringResource(Res.string.repository_release_missing), Modifier) }
            else {
                item("identity") {
                    PluginInformationGroup(stringResource(Res.string.plugin_identity), listOf(
                        PluginInformationField(stringResource(Res.string.plugin_name), release.name),
                        PluginInformationField(stringResource(Res.string.plugin_package), "${release.release.groupId}:${release.release.artifactId}"),
                        PluginInformationField(stringResource(Res.string.plugin_exact_version), release.release.version),
                        PluginInformationField(stringResource(Res.string.plugin_version_name), release.versionName),
                        PluginInformationField(stringResource(Res.string.plugin_version_code), release.versionCode.toString()),
                        PluginInformationField(stringResource(Res.string.repository_variant), release.release.variant),
                        PluginInformationField(stringResource(Res.string.repository_source_id), release.repositoryId),
                        PluginInformationField(stringResource(Res.string.repository_archive_bytes), release.archiveLength.toString()),
                    ) + listOfNotNull(release.author.takeIf(String::isNotBlank)?.let {
                        PluginInformationField(stringResource(Res.string.plugin_author), it)
                    }))
                }
                if (release.description.isNotBlank()) item("description") {
                    PluginInformationGroup(stringResource(Res.string.plugin_description)) {
                        androidx.compose.foundation.text.selection.SelectionContainer {
                            PluginInformationText(release.description)
                        }
                    }
                }
                item("install") {
                    kit.Banner(stringResource(Res.string.repository_install_deferred))
                    kit.PrimaryButton(stringResource(Res.string.install), enabled = false, onClick = {})
                }
            }
        }
    }
}

@Composable
fun PluginRepositorySourceScreen(repositoryId: String?) {
    val pageScope = rememberCoroutineScope()
    val owner = LocalUiCompositionOwner.current
    val state by owner.pluginRepositoryState.collectAsStateWithLifecycle()
    LaunchedEffect(owner) { if (!state.loaded) owner.refreshPluginRepositories() }
    val kit = LocalUiKit.current
    val navigator = LocalNavigator.current
    val source = state.sources.singleOrNull { it.repositoryId == repositoryId }
    kit.Page(topBar = { BackTopBar(stringResource(Res.string.repository_source_configuration), navigator::pop) }, bottomBar = {}) {
        if (!state.loaded) {
            Column(Modifier.padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                state.failure?.let { kit.Banner(it, warn = false) }
                    ?: kit.Body(stringResource(Res.string.repository_loading_local), Modifier)
                if (state.failure != null) kit.SecondaryButton(stringResource(Res.string.repository_reload_local), !state.loading) {
                    owner.refreshPluginRepositories()
                }
            }
        } else if (repositoryId != null && source == null) {
            kit.Body(stringResource(Res.string.repository_source_unavailable), Modifier.padding(Spacing.lg))
        } else if (source?.configurationFailure != null) {
            LazyColumn(Modifier.fillMaxSize().navigationBarsPadding().padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                item("failure") { kit.Banner(source.configurationFailure, warn = false) }
                item("delete") { RepositoryDeleteButton(source.repositoryId, source.revision, pageScope) }
            }
        } else {
            val initial = remember(repositoryId) { source }
            val expectedRevision by rememberSaveable(repositoryId) { mutableStateOf(initial?.revision) }
            var id by rememberSaveable(repositoryId) { mutableStateOf(initial?.repositoryId.orEmpty()) }
            var baseUrl by rememberSaveable(repositoryId) { mutableStateOf(initial?.baseUrl.orEmpty()) }
            var enabled by rememberSaveable(repositoryId) { mutableStateOf(initial?.enabled ?: true) }
            var keyIds by rememberSaveable(repositoryId) { mutableStateOf(initial?.pinnedKeys?.map { it.keyId } ?: listOf("")) }
            var publicKeys by rememberSaveable(repositoryId) { mutableStateOf(initial?.pinnedKeys?.map { it.publicKeyBase64 } ?: listOf("")) }
            var saving by remember { mutableStateOf(false) }
            var failure by remember { mutableStateOf<String?>(null) }
            val scope = rememberCoroutineScope()
            LazyColumn(Modifier.fillMaxSize().testTag("plugin.repository.source").navigationBarsPadding().imePadding().padding(Spacing.lg),
                verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                item("hint") { kit.Body(stringResource(Res.string.repository_configuration_hint), Modifier) }
                item("id") {
                    InputField(stringResource(Res.string.repository_source_id), id, { id = it },
                        enabled = !saving && repositoryId == null, singleLine = true)
                }
                item("url") { InputField(stringResource(Res.string.repository_base_url), baseUrl, { baseUrl = it }, enabled = !saving) }
                item("enabled") {
                    kit.SwitchItem(stringResource(Res.string.repository_source_enabled), null, enabled) { if (!saving) enabled = it }
                }
                items(keyIds.size) { index ->
                    kit.Section(stringResource(Res.string.repository_pinned_key)) {
                        InputField(stringResource(Res.string.repository_key_id), keyIds[index], { value ->
                            keyIds = keyIds.toMutableList().also { it[index] = value }
                        }, enabled = !saving, singleLine = true)
                        InputField(stringResource(Res.string.repository_public_key), publicKeys[index], { value ->
                            publicKeys = publicKeys.toMutableList().also { it[index] = value }
                        }, enabled = !saving)
                        if (!saving && keyIds.size > 1) kit.TextAction(stringResource(Res.string.repository_remove_key)) {
                            keyIds = keyIds.filterIndexed { i, _ -> i != index }
                            publicKeys = publicKeys.filterIndexed { i, _ -> i != index }
                        }
                    }
                }
                item("add-key") {
                    kit.SecondaryButton(stringResource(Res.string.repository_add_key), !saving) {
                        keyIds = keyIds + ""
                        publicKeys = publicKeys + ""
                    }
                }
                failure?.let { message -> item("failure") { kit.Banner(message, warn = false) } }
                item("save") {
                    kit.PrimaryButton(stringResource(if (saving) Res.string.repository_saving else Res.string.repository_save),
                        !saving && id.isNotBlank() && baseUrl.isNotBlank()) {
                        val input = PluginRepositoryConfigInput(id.trim(), baseUrl.trim(), enabled,
                            keyIds.indices.map { PluginRepositoryKeyUi(keyIds[it].trim(), publicKeys[it].trim()) }, expectedRevision)
                        saving = true
                        failure = null
                        scope.launch {
                            try {
                                owner.savePluginRepository(input)
                                navigator.pop()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (error: Exception) {
                                failure = error.message ?: error.javaClass.simpleName
                            } finally {
                                saving = false
                            }
                        }
                    }
                }
                initial?.let { original -> item("delete") { RepositoryDeleteButton(original.repositoryId, expectedRevision, pageScope) } }
            }
        }
    }
}

@Composable
private fun RepositoryDeleteButton(repositoryId: String, revision: Long?, scope: kotlinx.coroutines.CoroutineScope) {
    val owner = LocalUiCompositionOwner.current
    val navigator = LocalNavigator.current
    val kit = LocalUiKit.current
    val confirmation = rememberConfirmDialog()
    val title = stringResource(Res.string.repository_delete_source)
    val message = stringResource(Res.string.repository_delete_confirmation)
    var deleting by remember { mutableStateOf(false) }
    var failure by remember { mutableStateOf<String?>(null) }
    failure?.let { kit.Banner(it, warn = false) }
    kit.SecondaryButton(title, !deleting) {
        deleting = true
        scope.launch {
            try {
                if (confirmation.awaitConfirm(title, message) == ConfirmResult.Confirmed) {
                    owner.deletePluginRepository(repositoryId, revision)
                    navigator.pop()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = error.message ?: error.javaClass.simpleName
            } finally {
                deleting = false
            }
        }
    }
}
