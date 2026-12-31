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
import org.lsposed.lsprivilege.ui.component.PluginInformationContent
import org.lsposed.lsprivilege.ui.component.PluginInformationGroup
import org.lsposed.lsprivilege.ui.component.PluginInformationText
import org.lsposed.lsprivilege.ui.component.PluginInformationDisclosure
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
                    PluginInformationField(stringResource(Res.string.plugin_package), plugin.coordinate),
                    PluginInformationField(stringResource(Res.string.plugin_version), "${plugin.versionName} · ${plugin.versionCode}"),
                    PluginInformationField(stringResource(Res.string.plugin_author), plugin.author),
                    PluginInformationField(stringResource(Res.string.plugin_status),
                        stringResource(if (plugin.enabled) Res.string.plugin_enabled else Res.string.plugin_disabled)),
                ))
                PluginInformationGroup(stringResource(Res.string.plugin_description)) {
                    PluginInformationText(plugin.description.takeIf(String::isNotBlank)
                        ?: stringResource(Res.string.plugin_no_description))
                }
                PluginInformationDisclosure(stringResource(Res.string.plugin_public_capabilities),
                    Modifier.testTag("plugin.details.capabilities")) {
                    PluginInformationContent {
                        PluginInformationText(plugin.publicCapabilities.takeIf { it.isNotEmpty() }?.joinToString("\n")
                            ?: stringResource(Res.string.plugin_author_not_provided))
                    }
                }
                val runtime = plugin.runtime
                PluginInformationGroup(stringResource(Res.string.plugin_runtime_environment)) {
                    PluginInformationText(stringResource(if (runtime == null) Res.string.plugin_runtime_not_prepared
                        else Res.string.plugin_runtime_prepared))
                    if (runtime != null) PluginInformationDisclosure(stringResource(Res.string.plugin_runtime_details),
                        Modifier.testTag("plugin.details.runtime"), inGroup = true) {
                        PluginInformationText(stringResource(Res.string.plugin_context_domain) + ": " + runtime.domainId)
                        PluginInformationText(stringResource(Res.string.plugin_context_process) + ": " + runtime.processUid)
                        PluginInformationText(stringResource(Res.string.plugin_context_module) + ": " + runtime.moduleId)
                        PluginInformationText(stringResource(Res.string.plugin_context_locale) + ": " + runtime.locale)
                        PluginInformationText(stringResource(Res.string.plugin_context_services) + ": " +
                            stringResource(Res.string.plugin_context_services_description), secondary = true)
                    }
                }
                PluginInformationDisclosure(stringResource(Res.string.plugin_technical_details),
                    Modifier.testTag("plugin.details.technical")) {
                    PluginInformationGroup(stringResource(Res.string.plugin_installation_details), listOf(
                        PluginInformationField(stringResource(Res.string.plugin_header_id), plugin.identity.release.artifactId),
                        PluginInformationField(stringResource(Res.string.plugin_exact_version), plugin.identity.release.version),
                        PluginInformationField(stringResource(Res.string.plugin_platform), plugin.target),
                        PluginInformationField(stringResource(Res.string.plugin_modules), plugin.modules.joinToString(", ")),
                        PluginInformationField(stringResource(Res.string.plugin_installation_key), plugin.key),
                    ) + listOfNotNull(plugin.updateUrl?.let {
                        PluginInformationField(stringResource(Res.string.plugin_update_url), it)
                    }))
                }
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
