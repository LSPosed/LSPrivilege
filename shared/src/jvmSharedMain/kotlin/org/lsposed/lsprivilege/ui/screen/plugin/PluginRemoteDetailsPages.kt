package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.component.material.SegmentedColumn
import org.lsposed.lsprivilege.plugin.ui.component.material.SegmentedListItem
import org.lsposed.lsprivilege.plugin.ui.component.material.SegmentedItemContainer
import org.lsposed.lsprivilege.plugin.ui.component.markdown.NativeDocument
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.outlined.InstallMobile
import androidx.compose.material.icons.outlined.Verified
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.basic.Text as MiuixText
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.component.*
import org.lsposed.lsprivilege.plugin.ui.component.*
import org.lsposed.lsprivilege.plugin.ui.component.dialog.ConfirmResult
import org.lsposed.lsprivilege.plugin.ui.component.dialog.rememberConfirmDialog
import org.lsposed.lsprivilege.plugin.ui.component.markdown.LazyDocumentColumn
import org.lsposed.lsprivilege.plugin.ui.component.markdown.NativeDocumentContent
import org.lsposed.lsprivilege.plugin.ui.component.markdown.rememberNativeDocument
import org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

/** Presentation inputs retained from ModuleRepoDetail; no repository or download owner lives here. */
internal enum class RemoteDetailPhase { NotConnected, Loading, NotInCatalog, Failed, Ready }
internal data class PluginRemoteDetails(
    val phase: RemoteDetailPhase = RemoteDetailPhase.NotConnected,
    val fromCache: Boolean = false,
    val readmeHtml: String? = null,
    val readmeBaseUrl: String? = null,
    val readmeFailed: Boolean = false,
    val releases: List<PluginRemoteRelease> = emptyList(),
    val diagnostic: String? = null,
)
internal data class PluginRemoteRelease(
    val key: String,
    val name: String,
    val tag: String,
    val version: String,
    val versionCode: Long,
    val publishedAt: String,
    val changelogHtml: String?,
    val archiveName: String,
    val archiveBytes: Long,
    val sha256: String,
    val immutable: Boolean,
    val releaseUrl: String?,
    val tagCommit: String,
    val attestationUrl: String?,
    val download: ReleaseDownloadPresentation = ReleaseDownloadPresentation(),
)
internal enum class ReleaseDownloadPhase { NotConnected, Available, Downloading, Downloaded, Failed }
internal data class ReleaseDownloadPresentation(
    val phase: ReleaseDownloadPhase = ReleaseDownloadPhase.NotConnected,
    val bytesRead: Long = 0,
    val totalBytes: Long = 0,
    val diagnostic: String? = null,
)
internal data class PluginRemoteDetailActions(
    val retry: (() -> Unit)? = null,
    val download: ((PluginRemoteRelease) -> Unit)? = null,
    val install: ((PluginRemoteRelease) -> Unit)? = null,
)

@Composable
internal fun PluginReadmePage(state: PluginRemoteDetails, actions: PluginRemoteDetailActions,
    listState: LazyListState, contentPadding: PaddingValues) {
    val kit = LocalUiKit.current
    LazyDocumentColumn(
        content = if (state.phase == RemoteDetailPhase.NotInCatalog) null else state.readmeHtml,
        baseUrl = state.readmeBaseUrl, state = listState, contentPadding = contentPadding,
        modifier = Modifier.fillMaxSize().testTag("plugin.details.tab.0"),
        notice = if (state.fromCache) ({ PluginInformationText(stringResource(Res.string.remote_detail_cached), secondary = true) }) else null,
    ) {
        if (state.phase != RemoteDetailPhase.Ready) {
            RemoteDetailStatus(state, actions, Modifier.fillParentMaxSize())
        } else {
            Column(Modifier.fillParentMaxSize(), verticalArrangement = Arrangement.Center) {
                CenteredListState(stringResource(when {
                    state.readmeHtml != null -> Res.string.remote_detail_loading
                    state.readmeFailed -> Res.string.remote_readme_failed
                    else -> Res.string.remote_readme_empty
                }), loading = state.readmeHtml != null, modifier = Modifier.weight(1f))
                if (state.readmeFailed && actions.retry != null)
                    kit.SecondaryButton(stringResource(Res.string.remote_detail_retry), true, actions.retry)
            }
        }
    }
}

@Composable
internal fun PluginReleasesPage(state: PluginRemoteDetails, actions: PluginRemoteDetailActions,
    listState: LazyListState, contentPadding: PaddingValues, loadChangelogs: Boolean) {
    LazyColumn(Modifier.fillMaxSize().testTag("plugin.details.tab.1"), state = listState,
        contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(13.dp)) {
        if (state.phase != RemoteDetailPhase.Ready && state.releases.isEmpty()) {
            item { RemoteDetailStatus(state, actions, Modifier.fillParentMaxSize()) }
        } else {
            if (state.fromCache) item { PluginInformationText(stringResource(Res.string.remote_detail_cached), secondary = true) }
            if (state.releases.isEmpty()) item {
                CenteredListState(stringResource(Res.string.remote_releases_empty), false, Modifier.fillParentMaxSize())
            }
            items(state.releases, key = { it.key }) { release ->
                val changelog = rememberNativeDocument(release.changelogHtml.takeIf { loadChangelogs })
                val canInstall = state.phase != RemoteDetailPhase.NotInCatalog &&
                    state.phase != RemoteDetailPhase.NotConnected
                when (LocalUiMode.current) {
                    UiMode.Material -> ReleaseMaterial(release, state.readmeBaseUrl, changelog, actions, canInstall)
                    UiMode.Miuix -> ReleaseMiuix(release, state.readmeBaseUrl, changelog, actions, canInstall)
                }
            }
        }
    }
}

@Composable
private fun RemoteDetailStatus(state: PluginRemoteDetails, actions: PluginRemoteDetailActions, modifier: Modifier) {
    val kit = LocalUiKit.current
    Column(modifier) {
        CenteredListState(stringResource(when (state.phase) {
            RemoteDetailPhase.NotConnected -> Res.string.remote_detail_not_connected
            RemoteDetailPhase.Loading -> Res.string.remote_detail_loading
            RemoteDetailPhase.NotInCatalog -> Res.string.remote_detail_missing
            RemoteDetailPhase.Failed -> Res.string.remote_detail_failed
            RemoteDetailPhase.Ready -> Res.string.remote_releases_empty
        }), state.phase == RemoteDetailPhase.Loading, Modifier.weight(1f), state.diagnostic)
        if (state.phase == RemoteDetailPhase.Failed && actions.retry != null)
            kit.SecondaryButton(stringResource(Res.string.remote_detail_retry), true, actions.retry)
    }
}

@Composable
private fun ReleaseMaterial(release: PluginRemoteRelease, baseUrl: String?, changelog: NativeDocument?,
    actions: PluginRemoteDetailActions, canInstall: Boolean) {
    SegmentedColumn(content = buildList {
        add { SegmentedListItem(
            headlineContent = { Text(release.name) },
            supportingContent = { Text(releaseVersion(release)) },
            trailingContent = release.publishedAt.takeIf(String::isNotBlank)?.let { date ->
                { Text(date, style = MaterialTheme.typography.bodyMedium) }
            },
        ) }
        if (changelog != null) add { SegmentedItemContainer {
            NativeDocumentContent(changelog, baseUrl, Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
        } }
        add { SegmentedListItem(
            headlineContent = { Text(release.archiveName) },
            supportingContent = {
                Column {
                    Text(stringResource(Res.string.remote_archive_bytes, release.archiveBytes))
                    Text("SHA-256: ${release.sha256.take(12)}", fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodySmall)
                    if (release.immutable) Row(verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.Icon(Icons.Outlined.Verified, null, Modifier.size(14.dp))
                        Text(stringResource(Res.string.remote_release_immutable), Modifier.padding(start = 4.dp),
                            style = MaterialTheme.typography.bodySmall)
                    }
                    ReleaseDownloadNotice(release)
                }
            },
            trailingContent = if (!canInstall) null else ({ ReleaseArchiveAction(release, actions) }),
        ) }
        release.releaseUrl?.let { url -> add {
            RemoteDetailLink(stringResource(Res.string.remote_release_page), release.tagCommit.take(12), url)
        } }
        release.attestationUrl?.let { url -> add {
            RemoteDetailLink(stringResource(Res.string.remote_release_attestation), null, url)
        } }
    })
}

@Composable
private fun ReleaseMiuix(release: PluginRemoteRelease, baseUrl: String?, changelog: NativeDocument?,
    actions: PluginRemoteDetailActions, canInstall: Boolean) {
    val colors = MiuixTheme.colorScheme
    top.yukonga.miuix.kmp.basic.Card(Modifier.fillMaxWidth()) {
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).weight(1f)) {
                    MiuixText(release.name, fontSize = 17.sp, fontWeight = FontWeight(550), color = colors.onSurface)
                    MiuixText(releaseVersion(release), fontSize = 12.sp, fontWeight = FontWeight(550),
                        color = colors.onSurfaceVariantSummary, modifier = Modifier.padding(top = 2.dp))
                }
                MiuixText(release.publishedAt, fontSize = 12.sp, color = colors.onSurfaceVariantSummary,
                    modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp).align(Alignment.Top))
            }
            if (changelog != null) {
                ReleaseDivider(Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp))
                NativeDocumentContent(changelog, baseUrl, Modifier.padding(16.dp))
            }
            ReleaseDivider(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp).weight(1f)) {
                    MiuixText(release.archiveName, fontSize = 14.sp, color = colors.onSurface)
                    MiuixText(stringResource(Res.string.remote_archive_bytes, release.archiveBytes),
                        fontSize = 12.sp, color = colors.onSurfaceVariantSummary, modifier = Modifier.padding(top = 2.dp))
                    MiuixText("SHA-256: ${release.sha256.take(12)}", fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariantSummary)
                    if (release.immutable) MiuixText(stringResource(Res.string.remote_release_immutable),
                        fontSize = 12.sp, color = colors.onSurfaceVariantSummary)
                    ReleaseDownloadNotice(release)
                }
                if (canInstall) Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                    ReleaseArchiveAction(release, actions)
                }
            }
            release.releaseUrl?.let { url ->
                ReleaseDivider(Modifier.padding(horizontal = 16.dp).padding(bottom = 8.dp))
                RemoteDetailLink(stringResource(Res.string.remote_release_page), release.tagCommit.take(12), url)
            }
            release.attestationUrl?.let { url ->
                ReleaseDivider(Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                RemoteDetailLink(stringResource(Res.string.remote_release_attestation), null, url)
            }
        }
    }
}

private fun releaseVersion(release: PluginRemoteRelease) =
    if (release.name == release.tag) release.version else "${release.tag} · ${release.version}"

@Composable
private fun ReleaseDivider(modifier: Modifier) {
    top.yukonga.miuix.kmp.basic.HorizontalDivider(modifier, thickness = 0.5.dp,
        color = MiuixTheme.colorScheme.outline.copy(alpha = 0.5f))
}

@Composable
private fun ReleaseDownloadNotice(release: PluginRemoteRelease) {
    release.download.diagnostic?.let { PluginInformationText(it, secondary = true) }
    if (release.download.phase == ReleaseDownloadPhase.NotConnected)
        PluginInformationText(stringResource(Res.string.repository_install_deferred), secondary = true)
}

@Composable
private fun ReleaseArchiveAction(release: PluginRemoteRelease, actions: PluginRemoteDetailActions) {
    if (release.download.phase == ReleaseDownloadPhase.NotConnected) return
    val scope = rememberCoroutineScope()
    val confirm = rememberConfirmDialog()
    val title = stringResource(Res.string.remote_download_confirm)
    val message = stringResource(Res.string.remote_download_confirm_message, release.archiveName)
    val downloaded = release.download.phase == ReleaseDownloadPhase.Downloaded
    val downloading = release.download.phase == ReleaseDownloadPhase.Downloading
    val label = stringResource(when {
        downloaded -> Res.string.install
        release.download.phase == ReleaseDownloadPhase.Failed -> Res.string.remote_detail_retry
        else -> Res.string.remote_download
    })
    val click: () -> Unit = {
        if (downloaded) actions.install?.invoke(release)
        else scope.launch {
            if (confirm.awaitConfirm(title, message) == ConfirmResult.Confirmed) actions.download?.invoke(release)
        }
    }
    val enabled = !downloading && if (downloaded) actions.install != null else actions.download != null
    val progress = release.download.totalBytes.takeIf { it > 0 }?.let {
        (release.download.bytesRead.toDouble() / it).toFloat().coerceIn(0f, 1f)
    }
    when (LocalUiMode.current) {
        UiMode.Material -> androidx.compose.material3.FilledTonalButton(
            onClick = click, enabled = enabled,
            contentPadding = androidx.compose.material3.ButtonDefaults.TextButtonContentPadding,
        ) {
            if (downloading) {
                if (progress == null) androidx.compose.material3.CircularProgressIndicator(modifier = Modifier.size(20.dp))
                else androidx.compose.material3.CircularWavyProgressIndicator(progress = { progress }, modifier = Modifier.size(20.dp))
            } else {
                androidx.compose.material3.Icon(if (downloaded) Icons.Outlined.InstallMobile else Icons.Filled.Download, label, Modifier.size(20.dp))
                Text(label, Modifier.padding(start = 7.dp), style = MaterialTheme.typography.labelMedium)
            }
        }
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.IconButton(
            onClick = click, enabled = enabled,
            backgroundColor = MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f),
            minHeight = 35.dp, minWidth = 35.dp,
        ) {
            if (downloading) {
                if (progress == null) top.yukonga.miuix.kmp.basic.InfiniteProgressIndicator()
                else top.yukonga.miuix.kmp.basic.CircularProgressIndicator(progress = progress, size = 20.dp, strokeWidth = 2.dp)
            } else Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                top.yukonga.miuix.kmp.basic.Icon(Icons.Filled.Download, label, Modifier.size(20.dp), tint = MiuixTheme.colorScheme.onSurface)
                MiuixText(label, Modifier.padding(start = 4.dp, end = 2.dp), color = MiuixTheme.colorScheme.onSurface,
                    fontWeight = FontWeight.Medium, fontSize = 15.sp)
            }
        }
    }
}

@Composable
private fun RemoteDetailLink(title: String, summary: String?, url: String) {
    val uri = LocalUriHandler.current
    val web = runCatching { java.net.URI(url).scheme?.lowercase() in setOf("https", "http") }.getOrDefault(false)
    val click: () -> Unit = { if (web) runCatching { uri.openUri(url) }; Unit }
    when (LocalUiMode.current) {
        UiMode.Material -> SegmentedListItem(
            headlineContent = { Text(title, style = MaterialTheme.typography.bodyMedium) },
            supportingContent = summary?.let { { Text(it) } },
            trailingContent = {
                androidx.compose.material3.FilledTonalButton(onClick = click, enabled = web,
                    modifier = Modifier.defaultMinSize(52.dp, 32.dp),
                    contentPadding = androidx.compose.material3.ButtonDefaults.TextButtonContentPadding) {
                    androidx.compose.material3.Icon(Icons.Filled.Link, title, Modifier.size(20.dp))
                }
            },
        )
        UiMode.Miuix -> Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Column(Modifier.weight(1f)) {
                MiuixText(title, fontSize = 14.sp, color = MiuixTheme.colorScheme.onSurface)
                summary?.takeIf(String::isNotBlank)?.let { MiuixText(it, fontSize = 12.sp,
                    color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(top = 2.dp)) }
            }
            top.yukonga.miuix.kmp.basic.IconButton(onClick = click, enabled = web, minHeight = 35.dp, minWidth = 35.dp,
                backgroundColor = MiuixTheme.colorScheme.secondaryContainer.copy(alpha = 0.8f)) {
                top.yukonga.miuix.kmp.basic.Icon(Icons.Filled.Link, title, Modifier.size(20.dp), tint = MiuixTheme.colorScheme.onSurface)
            }
        }
    }
}
