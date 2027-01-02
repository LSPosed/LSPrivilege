package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.ManagedPluginUi
import org.lsposed.lsprivilege.PluginManagementUiState
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.component.*
import org.lsposed.lsprivilege.plugin.ui.component.*
import org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.plugin.ui.kit.Spacing
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator
import org.lsposed.lsprivilege.ui.navigation3.Route

/** Each tab reads the same exact installation; browsing never prepares a runtime. */
@Composable
fun PluginDetailsScreen(pluginKey: String, onOpenRun: () -> Unit = {}) {
    val owner = LocalUiCompositionOwner.current
    val state = owner.pluginManagementState()
    val installed = (state as? PluginManagementUiState.Ready)?.plugins.orEmpty().filterNot { it.withdrawn }
    val plugin = installed.find { it.key == pluginKey }
    val runState = owner.pluginRunState()
    val attacks = runState.attacks.filter { it.exactRef.module.plugin == plugin?.identity }
    val action = rememberPluginAction(onOpenRun)
    val navigator = LocalNavigator.current
    val kit = LocalUiKit.current
    if (plugin == null) {
        kit.Page(topBar = { BackTopBar(stringResource(Res.string.plugin_details), navigator::pop) }, bottomBar = {}) {
            Column(Modifier.fillMaxSize().padding(Spacing.lg)) {
                kit.Body(when (state) {
                    PluginManagementUiState.Loading -> stringResource(Res.string.run_definition_preparing)
                    is PluginManagementUiState.Unavailable -> state.reason
                    is PluginManagementUiState.Ready -> stringResource(Res.string.plugin_withdrawn)
                }, Modifier)
            }
        }
        return
    }
    val pager = rememberPagerState(pageCount = { 3 })
    val readmeReading = rememberLazyListState()
    val releasesReading = rememberLazyListState()
    val informationReading = rememberScrollState()
    var loadChangelogs by remember { mutableStateOf(false) }
    LaunchedEffect(pager.targetPage) { if (pager.targetPage == 1) loadChangelogs = true }
    // TODO(hostnetwork): supply verified README and release detail through the existing repository.
    // This is intentionally not a projection of description or installed inventory.
    val remote = PluginRemoteDetails()
    val remoteActions = PluginRemoteDetailActions()
    val hasActions = plugin.pluginUiEntries.isNotEmpty() || attacks.isNotEmpty() || (!plugin.enabled && plugin.actionAvailable)
    val bottomInset = if (hasActions) Spacing.lg else Spacing.lg + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val contentPadding = PaddingValues(start = Spacing.lg, end = Spacing.lg, top = Spacing.lg, bottom = bottomInset)
    val tabs = listOf(stringResource(Res.string.plugin_tab_readme), stringResource(Res.string.plugin_tab_versions),
        stringResource(Res.string.plugin_tab_info))
    TabbedDetailPage(
        title = plugin.name, tabs = tabs, pagerState = pager, onBack = navigator::pop,
        modifier = Modifier.testTag("plugin.details.$pluginKey"),
        bottomBar = {
            if (hasActions) {
                Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(Spacing.lg)
                    .testTag("plugin.details.actions")) {
                    if (!plugin.enabled) PluginInformationText(stringResource(Res.string.plugin_enable_actions), secondary = true)
                    else Row(horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        if (attacks.isNotEmpty()) ActionChoices(
                            items = attacks.map { entry ->
                                val name = entry.name.ifBlank { entry.exactRef.extensionId }
                                if (attacks.count { it.name == entry.name } == 1) name
                                else "$name · ${entry.exactRef.module.moduleId} · ${entry.exactRef.extensionId}"
                            },
                            onSelect = { index -> attacks.getOrNull(index)?.let { action(it.exactRef) } },
                        ) { choose -> ActionButton(stringResource(Res.string.action), choose,
                            Modifier.testTag("plugin.action.${plugin.key}")) }
                        PluginUiOpenButton(plugin.pluginUiEntries, plugin.key)
                    }
                }
            }
        },
    ) { page ->
        when (page) {
            0 -> PluginReadmePage(remote, remoteActions, readmeReading,
                PaddingValues(top = contentPadding.calculateTopPadding(), bottom = contentPadding.calculateBottomPadding()))
            1 -> PluginReleasesPage(remote, remoteActions, releasesReading, contentPadding, loadChangelogs)
            2 -> Column(Modifier.fillMaxSize().testTag("plugin.details.tab.2")
                .verticalScroll(informationReading).padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
                PluginDetailsInformation(plugin)
            }
        }
    }
}

@Composable
private fun PluginDetailsInformation(plugin: ManagedPluginUi) {
    val fields = listOf(
        PluginInformationField(stringResource(Res.string.plugin_header_id), plugin.identity.release.id),
        PluginInformationField(stringResource(Res.string.plugin_package), plugin.coordinate),
        PluginInformationField(stringResource(Res.string.plugin_header_name), plugin.name),
        PluginInformationField(stringResource(Res.string.plugin_version), plugin.versionName),
        PluginInformationField(stringResource(Res.string.plugin_version_code), plugin.versionCode.toString()),
        PluginInformationField(stringResource(Res.string.plugin_platform), plugin.target),
        PluginInformationField(stringResource(Res.string.plugin_status), stringResource(if (plugin.enabled)
            Res.string.plugin_enabled else Res.string.plugin_disabled)),
    ) + listOfNotNull(plugin.updateUrl?.let { PluginInformationField(stringResource(Res.string.plugin_update_url), it) })
    PluginPreferenceGroup(title = stringResource(Res.string.plugin_author), rows = listOf {
        PluginPreferenceContent { PluginInformationText(plugin.author) }
    })
    PluginPreferenceGroup(title = stringResource(Res.string.plugin_identity), rows = fields.map { field -> { PluginInformationRow(field.label, field.value) } })
    PluginPreferenceGroup(title = stringResource(Res.string.plugin_description), rows = listOf {
        PluginPreferenceContent {
            PluginInformationText(plugin.description.ifBlank { stringResource(Res.string.plugin_no_description) })
        }
    })
    if (plugin.publicCapabilities.isNotEmpty()) PluginInformationRows {
        PluginInformationDisclosure(stringResource(Res.string.plugin_public_capabilities), Modifier.testTag("plugin.details.capabilities")) {
            PluginInformationContent { PluginInformationText(plugin.publicCapabilities.joinToString("\n")) }
        }
    }
    val runtime = plugin.runtime
    PluginPreferenceGroup(title = stringResource(Res.string.plugin_runtime_environment), rows = listOf {
        if (runtime == null) PluginInformationRow(stringResource(Res.string.plugin_runtime_environment),
            stringResource(Res.string.plugin_runtime_not_prepared))
        else PluginPreferenceContent {
            PluginInformationText(runtime.domainId, secondary = true)
            PluginInformationDisclosure(stringResource(Res.string.plugin_runtime_details), Modifier.testTag("plugin.details.runtime"), inGroup = true) {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                PluginInformationText(stringResource(Res.string.plugin_context_domain) + ": " + runtime.domainId)
                PluginInformationText(stringResource(Res.string.plugin_context_process) + ": " + runtime.processUid)
                PluginInformationText(stringResource(Res.string.plugin_context_module) + ": " + runtime.moduleId)
                PluginInformationText(stringResource(Res.string.plugin_context_locale) + ": " + runtime.locale)
            }
            }
        }
    })
    PluginInformationRows {
        PluginInformationDisclosure(stringResource(Res.string.plugin_technical_details), Modifier.testTag("plugin.details.technical")) {
            PluginInformationContent {
                PluginInformationText(stringResource(Res.string.plugin_exact_version) + ": " + plugin.identity.release.versionCode)
                PluginInformationText(stringResource(Res.string.plugin_modules) + ": " + plugin.modules.joinToString(", "))
                androidx.compose.foundation.text.selection.SelectionContainer { PluginInformationText(plugin.key, secondary = true) }
            }
        }
    }
}
