package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.PluginManagementUiState
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.component.BackTopBar
import org.lsposed.lsprivilege.ui.component.PluginIcon
import org.lsposed.lsprivilege.ui.component.PluginInformationField
import org.lsposed.lsprivilege.ui.component.PluginInformationGroup
import org.lsposed.lsprivilege.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.ui.kit.Spacing
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator

/** Reads the same installed-release snapshot as the list; navigation carries only its exact key. */
@Composable
fun PluginDetailsScreen(pluginKey: String) {
    val state = LocalUiCompositionOwner.current.pluginManagementState()
    val plugin = (state as? PluginManagementUiState.Ready)?.plugins?.find { it.key == pluginKey && !it.withdrawn }
    val kit = LocalUiKit.current
    val navigator = LocalNavigator.current
    kit.Page(
        topBar = { BackTopBar(plugin?.name ?: stringResource(Res.string.plugin_details), navigator::pop) },
        bottomBar = {},
    ) {
        Column(Modifier.fillMaxSize().testTag("plugin.details.$pluginKey")
            .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
            if (plugin != null) {
                PluginIcon(plugin.icon, Modifier.size(64.dp).align(Alignment.CenterHorizontally))
                if (plugin.enabled) PluginUiOpenButton(plugin.pluginUiEntries, plugin.key)
                else if (plugin.pluginUiEntries.isNotEmpty()) kit.Body(stringResource(Res.string.plugin_ui_enable_first), Modifier)
                PluginInformationGroup(stringResource(Res.string.plugin_identity), listOf(
                    PluginInformationField(stringResource(Res.string.plugin_name), plugin.name),
                    PluginInformationField(stringResource(Res.string.plugin_header_id), plugin.identity.release.artifactId),
                    PluginInformationField(stringResource(Res.string.plugin_package), plugin.coordinate),
                    PluginInformationField(stringResource(Res.string.plugin_exact_version), plugin.identity.release.version),
                    PluginInformationField(stringResource(Res.string.plugin_version_name), plugin.versionName),
                    PluginInformationField(stringResource(Res.string.plugin_version_code), plugin.versionCode.toString()),
                    PluginInformationField(stringResource(Res.string.plugin_author), plugin.author),
                ) + (plugin.updateUrl?.let {
                    listOf(PluginInformationField(stringResource(Res.string.plugin_update_url), it))
                } ?: emptyList()))
                plugin.description.takeIf(String::isNotBlank)?.let { description ->
                    PluginInformationGroup(stringResource(Res.string.plugin_description), listOf(
                        PluginInformationField(stringResource(Res.string.plugin_description), description),
                    ))
                } ?: PluginInformationGroup(stringResource(Res.string.plugin_description), listOf(
                    PluginInformationField(stringResource(Res.string.plugin_description), stringResource(Res.string.plugin_no_description)),
                ))
                PluginInformationGroup(stringResource(Res.string.plugin_public_capabilities), listOf(
                    PluginInformationField(stringResource(Res.string.plugin_platform), plugin.target),
                    PluginInformationField(stringResource(Res.string.plugin_modules), plugin.modules.joinToString(", ")),
                    PluginInformationField(stringResource(Res.string.plugin_public_capabilities),
                        plugin.publicCapabilities.takeIf { it.isNotEmpty() }?.joinToString("\n")
                            ?: stringResource(Res.string.plugin_author_not_provided)),
                ))
                PluginInformationGroup(stringResource(Res.string.plugin_status), listOf(
                    PluginInformationField(stringResource(Res.string.plugin_status),
                        stringResource(if (plugin.enabled) Res.string.plugin_enabled else Res.string.plugin_disabled)),
                ))
                val runtime = plugin.runtime
                PluginInformationGroup(stringResource(Res.string.plugin_runtime_environment),
                    if (runtime == null) listOf(
                        PluginInformationField(stringResource(Res.string.plugin_status),
                            stringResource(Res.string.plugin_runtime_not_prepared)),
                    ) else listOf(
                        PluginInformationField(stringResource(Res.string.plugin_context_domain), runtime.domainId),
                        PluginInformationField(stringResource(Res.string.plugin_context_process), "App UID ${runtime.processUid}"),
                        PluginInformationField(stringResource(Res.string.plugin_context_module), runtime.moduleId),
                        PluginInformationField(stringResource(Res.string.plugin_context_locale), runtime.locale),
                        PluginInformationField(stringResource(Res.string.plugin_context_services),
                            "operations, extensions, localization, files, settings, storage, resourceLibrary, artifacts"),
                    ),
                )
            } else {
                kit.Body(when (state) {
                    PluginManagementUiState.Loading -> "…"
                    is PluginManagementUiState.Unavailable -> state.reason
                    is PluginManagementUiState.Ready -> stringResource(Res.string.plugin_withdrawn)
                }, Modifier)
            }
        }
    }
}
