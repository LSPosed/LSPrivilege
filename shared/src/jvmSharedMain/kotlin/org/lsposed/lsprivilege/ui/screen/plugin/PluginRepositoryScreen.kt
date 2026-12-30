package org.lsposed.lsprivilege.ui.screen.plugin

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
    val kit = LocalUiKit.current
    var query by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(owner) { owner.refreshPluginRepositories() }
    val releases = state.releases.filter { release ->
        query.isBlank() || listOf(release.name, release.release.groupId, release.release.artifactId,
            release.author, release.versionName, release.repositoryId).any { it.contains(query, ignoreCase = true) }
    }
    kit.Page(topBar = { BackTopBar(stringResource(Res.string.plugin_repository), navigator::pop) }, bottomBar = {}) {
        LazyColumn(
            Modifier.fillMaxSize().testTag("plugin.repository").navigationBarsPadding().imePadding().padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            item("network") { kit.Banner(stringResource(Res.string.repository_network_deferred)) }
            item("commands") {
                kit.SecondaryButton(stringResource(Res.string.repository_reload_local), !state.loading) {
                    owner.refreshPluginRepositories()
                }
                kit.SecondaryButton(stringResource(Res.string.repository_add_source), !state.loading) {
                    navigator.push(Route.PluginRepositorySource())
                }
            }
            state.failure?.let { failure -> item("failure") { kit.Banner(failure, warn = false) } }
            if (state.loading) item("loading") { kit.Body(stringResource(Res.string.repository_loading_local), Modifier) }
            if (state.loaded && state.sources.isEmpty()) item("unconfigured") {
                kit.Section(stringResource(Res.string.repository_unconfigured)) {
                    kit.Body(stringResource(Res.string.repository_configuration_hint), Modifier)
                }
            }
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
            item("search") {
                InputField(stringResource(Res.string.plugin_search), query, { query = it }, singleLine = true)
            }
            if (state.loaded && releases.isEmpty()) item("empty") {
                kit.Body(stringResource(if (query.isBlank()) Res.string.repository_no_releases else Res.string.repository_no_matches), Modifier)
            }
            items(releases, key = { "release:${it.key}" }) { release ->
                kit.Section(release.name) {
                    kit.Body("${release.release.groupId}:${release.release.artifactId}", Modifier)
                    kit.Body("${release.versionName} · ${release.release.variant} · ${release.repositoryId}", Modifier)
                    if (release.installed == true) kit.Body(stringResource(Res.string.repository_installed), Modifier)
                    if (release.installed == null) kit.Body(stringResource(Res.string.repository_installed_unknown), Modifier)
                    kit.TextAction(stringResource(Res.string.repository_release_details)) {
                        navigator.push(Route.PluginRepositoryRelease(release.key))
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
                    PluginInformationGroup(stringResource(Res.string.plugin_description), listOf(
                        PluginInformationField(stringResource(Res.string.plugin_description), release.description),
                    ))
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
