package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.PluginEntryChoice
import org.lsposed.lsprivilege.PluginEntryPublication
import org.lsposed.lsprivilege.PluginEntrySelectionDirectory
import org.lsposed.lsprivilege.PluginManagementUiState
import org.lsposed.lsprivilege.UiCompositionOwner
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.plugin.ui.component.TopBarAction
import org.lsposed.lsprivilege.plugin.ui.icon.Icons
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationText
import org.lsposed.lsprivilege.plugin.ui.component.BackTopBar
import org.lsposed.lsprivilege.plugin.ui.component.ChoiceListItem
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationField
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationGroup
import org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.plugin.ui.kit.Spacing
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator
import org.lsposed.lsprivilege.ui.navigation3.Route

/** Reads only the Host directory. Candidate inspection starts in the selected child entry. */
@Composable
fun PluginSelectionDirectoryScreen() {
    val owner = LocalUiCompositionOwner.current
    val navigator = LocalNavigator.current
    val kit = LocalUiKit.current
    val model: PluginSelectionDirectoryViewModel = viewModel(factory = remember {
        viewModelFactory { initializer { PluginSelectionDirectoryViewModel() } }
    })
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (navigator.current() == Route.PluginSelectionDirectory) model.refresh(owner)
    }
    val management = owner.pluginManagementState()
    val plugins = (management as? PluginManagementUiState.Ready)?.plugins.orEmpty()
    fun name(publication: PluginEntryPublication) =
        plugins.firstOrNull { it.identity == publication.exactRef.module.plugin }?.name ?: publication.pluginName
    val directory = model.directory
    fun callerDisambiguation(caller: org.lsposed.lsprivilege.PluginEntryPlugin): String? {
        val sameRelease = directory?.savedSelections.orEmpty().map { it.caller }.distinctBy { it.identity }
            .filter { it.coordinate == caller.coordinate && it.versionName == caller.versionName }
        if (sameRelease.size < 2) return null
        return "${caller.identity.release.versionCode} · ${caller.identity.release.contractHash.take(12)}"
    }
    kit.Page(
        topBar = { BackTopBar(stringResource(Res.string.plugin_choice_title), navigator::pop, actions = {
            if (!model.loading) TopBarAction(Icons.Filled.Refresh.material, stringResource(Res.string.plugin_choice_directory_refresh)) { model.refresh(owner) }
        }) },
        bottomBar = {},
    ) {
        Column(
            Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(Spacing.lg)
                .testTag("plugin.selection.directory.page"),
            verticalArrangement = Arrangement.spacedBy(Spacing.md),
        ) {
            if (model.loading) kit.Body(stringResource(Res.string.run_definition_preparing), Modifier)
            model.failure?.let { kit.Body(it, Modifier) }
            if (directory != null) {
                directory.diagnostics.forEach { kit.Body(it, Modifier) }
                if (directory.knownEntries.isEmpty() && directory.savedSelections.isEmpty()) {
                    kit.Body(stringResource(Res.string.plugin_choice_directory_empty), Modifier)
                }
                directory.savedSelections.withIndex().groupBy { it.value.executionDomain to it.value.target.domainId }.forEach { (scope, entries) ->
                    PluginInformationGroup(stringResource(Res.string.plugin_choice_saved_entries), content = {
                        PluginInformationText("${executionDomainLabel(scope.first)} · ${scope.second}", secondary = true)
                    }, rows = {
                        entries.forEach { (index, item) ->
                            ChoiceListItem(
                                grouped = true,
                                title = plugins.firstOrNull { it.identity == item.caller.identity }?.name ?: item.caller.pluginName,
                                summary = "${item.caller.coordinate} · ${item.caller.versionName} (${item.caller.versionCode ?: "—"})",
                                detail = listOfNotNull(
                                    item.contractId,
                                    callerDisambiguation(item.caller),
                                    "${stringResource(Res.string.plugin_choice_implementation)}: " + item.implementations.joinToString("\n") { implementation ->
                                        listOfNotNull("${name(implementation)} · ${versionLabel(implementation)}", implementation.coordinate,
                                            candidateDisambiguation(implementation, directory.savedSelections.flatMap { it.implementations }
                                                .distinctBy { it.exactRef })).joinToString("\n")
                                    },
                                    item.unavailableReason?.let { "${stringResource(Res.string.plugin_choice_unavailable_saved)}: $it" },
                                ).joinToString("\n"),
                                modifier = Modifier.testTag("plugin.selection.saved.$index"),
                                onClick = { navigator.push(Route.PluginSelectionManagement(item.target)) },
                            )
                        }
                    })
                }
                directory.knownEntries.withIndex().groupBy { it.value.executionDomain to it.value.target.domainId }.forEach { (scope, entries) ->
                    PluginInformationGroup(stringResource(Res.string.plugin_choice_known_entries), content = {
                        PluginInformationText("${executionDomainLabel(scope.first)} · ${scope.second}", secondary = true)
                    }, rows = {
                        entries.forEach { (index, item) ->
                            ChoiceListItem(
                                grouped = true,
                                title = "${name(item.entry)} · ${item.entry.declarationId}",
                                summary = "${item.entry.coordinate} · ${versionLabel(item.entry)}",
                                detail = listOfNotNull(
                                    candidateDisambiguation(item.entry, directory.knownEntries.map { it.entry }
                                        .filter { it.declarationId == item.entry.declarationId }.distinctBy { it.exactRef }),
                                    stringResource(Res.string.plugin_choice_unchecked),
                                ).joinToString("\n"),
                                modifier = Modifier.testTag("plugin.selection.entry.$index"),
                                onClick = { navigator.push(Route.PluginSelectionManagement(item.target)) },
                            )
                        }
                    })
                }
            }
        }
    }
}

/** Static failed/unsupported keys remain visible; only Host-proven editable keys enter the editor. */
@Composable
internal fun PluginSelectionReadOnlyChoice(choice: PluginEntryChoice, domainId: String) {
    val management = LocalUiCompositionOwner.current.pluginManagementState()
    val plugins = (management as? PluginManagementUiState.Ready)?.plugins.orEmpty()
    fun identity(publication: PluginEntryPublication): String {
        val name = plugins.firstOrNull { it.identity == publication.exactRef.module.plugin }?.name ?: publication.pluginName
        return "$name · ${versionLabel(publication)}\n${publication.coordinate}\n${publication.declarationId} · ${publication.publicationId}"
    }
    PluginInformationGroup(choice.contractId, listOfNotNull(
        PluginInformationField(stringResource(Res.string.plugin_choice_scope_label), domainId),
        PluginInformationField(stringResource(Res.string.plugin_choice_caller),
            "${plugins.firstOrNull { it.identity == choice.caller.exactRef.module.plugin }?.name ?: choice.caller.pluginName} · ${versionLabel(choice.caller)}\n${choice.caller.coordinate}"),
        choice.selected?.let { PluginInformationField(stringResource(Res.string.plugin_choice_implementation), identity(it)) },
        choice.selectionUnavailableReason?.let { PluginInformationField(stringResource(Res.string.plugin_choice_unavailable_saved), it) },
        choice.readOnlyReason?.let { PluginInformationField(stringResource(Res.string.plugin_choice_read_only), it) },
    ))
}

@Composable
private fun executionDomainLabel(domain: ExecutionDomain): String = stringResource(when (domain) {
    ExecutionDomain.APP_UID -> Res.string.plugin_choice_domain_app
    ExecutionDomain.SHIZUKU_SHELL -> Res.string.plugin_choice_domain_shell
})

private class PluginSelectionDirectoryViewModel : ViewModel() {
    var directory by mutableStateOf<PluginEntrySelectionDirectory?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set

    private var refreshRequested = false

    fun refresh(owner: UiCompositionOwner) {
        if (loading) {
            refreshRequested = true
            return
        }
        loading = true
        failure = null
        viewModelScope.launch {
            try {
                do {
                    refreshRequested = false
                    directory = owner.pluginEntrySelectionDirectory()
                } while (refreshRequested)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = error.message ?: error.javaClass.simpleName
            } finally {
                loading = false
            }
        }
    }
}
