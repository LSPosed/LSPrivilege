package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.PluginManagementUiState
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.component.BackTopBar
import org.lsposed.lsprivilege.ui.component.PluginIcon
import org.lsposed.lsprivilege.ui.component.PluginInformationRows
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
fun PluginDetailsScreen(pluginKey: String, onOpenRun: () -> Unit = {}) {
    val state = LocalUiCompositionOwner.current.pluginManagementState()
    val plugin = (state as? PluginManagementUiState.Ready)?.plugins?.find { it.key == pluginKey && !it.withdrawn }
    val runState by LocalUiCompositionOwner.current.pluginRunState.collectAsStateWithLifecycle()
    val attacks = runState.attacks.filter { it.exactRef.module.plugin == plugin?.identity }
    val action = rememberPluginAction(onOpenRun)
    val kit = LocalUiKit.current
    val navigator = LocalNavigator.current
    kit.Page(
        topBar = { BackTopBar(stringResource(Res.string.plugin_details), navigator::pop) },
        bottomBar = {},
    ) {
        Column(Modifier.fillMaxSize().testTag("plugin.details.$pluginKey")
            .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(Spacing.lg),
            verticalArrangement = Arrangement.spacedBy(Spacing.lg)) {
            if (plugin != null) {
                PluginInformationGroup(plugin.name) {
                    if (plugin.icon != null) PluginIcon(plugin.icon, Modifier.size(64.dp))
                    PluginInformationText("${plugin.versionName} · ${plugin.versionCode}")
                    PluginInformationText(plugin.author, secondary = true)
                    PluginInformationText(stringResource(if (plugin.enabled) Res.string.plugin_enabled else Res.string.plugin_disabled))
                    PluginInformationText(plugin.description.takeIf(String::isNotBlank)
                        ?: stringResource(Res.string.plugin_no_description))
                    if (plugin.enabled) {
                        if (attacks.isNotEmpty()) org.lsposed.lsprivilege.ui.component.ActionChoices(
                            items = attacks.map { entry ->
                                if (attacks.count { it.name == entry.name } == 1) entry.name.ifBlank { entry.exactRef.extensionId }
                                else "${entry.name} · ${entry.exactRef.module.moduleId} · ${entry.exactRef.extensionId}"
                            },
                            onSelect = { index -> attacks.getOrNull(index)?.let { action(it.exactRef) } },
                        ) { choose ->
                            org.lsposed.lsprivilege.ui.component.ActionButton(stringResource(Res.string.action), choose,
                                Modifier.testTag("plugin.action.${plugin.key}"))
                        }
                        PluginUiOpenButton(plugin.pluginUiEntries, plugin.key)
                    } else if (plugin.pluginUiEntries.isNotEmpty() || plugin.actionAvailable) {
                        PluginInformationText(stringResource(Res.string.plugin_enable_actions), secondary = true)
                    }
                }
                PluginInformationGroup(stringResource(Res.string.plugin_identity), listOf(
                    PluginInformationField(stringResource(Res.string.plugin_header_id), plugin.identity.release.artifactId),
                    PluginInformationField(stringResource(Res.string.plugin_package), plugin.coordinate),
                    PluginInformationField(stringResource(Res.string.plugin_platform), plugin.target),
                ) + listOfNotNull(plugin.updateUrl?.let {
                    PluginInformationField(stringResource(Res.string.plugin_update_url), it)
                }))
                if (plugin.publicCapabilities.isNotEmpty()) PluginInformationRows {
                    PluginInformationDisclosure(stringResource(Res.string.plugin_public_capabilities),
                        Modifier.testTag("plugin.details.capabilities")) {
                        PluginInformationContent { PluginInformationText(plugin.publicCapabilities.joinToString("\n")) }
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
                PluginInformationRows {
                    PluginInformationDisclosure(stringResource(Res.string.plugin_technical_details),
                        Modifier.testTag("plugin.details.technical")) {
                        PluginInformationContent {
                            PluginInformationText(stringResource(Res.string.plugin_exact_version) + ": " + plugin.identity.release.version)
                            PluginInformationText(stringResource(Res.string.plugin_modules) + ": " + plugin.modules.joinToString(", "))
                            androidx.compose.foundation.text.selection.SelectionContainer {
                                PluginInformationText(plugin.key, secondary = true)
                            }
                        }
                    }
                }
            } else {
                kit.Body(when (state) {
                    PluginManagementUiState.Loading -> stringResource(Res.string.run_definition_preparing)
                    is PluginManagementUiState.Unavailable -> state.reason
                    is PluginManagementUiState.Ready -> stringResource(Res.string.plugin_withdrawn)
                }, Modifier)
            }
        }
    }
}
