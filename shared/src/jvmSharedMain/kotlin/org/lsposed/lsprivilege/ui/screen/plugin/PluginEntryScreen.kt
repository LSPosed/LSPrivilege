package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.LocalUiCompositionOwner
import org.lsposed.lsprivilege.PluginEntryPublication
import org.lsposed.lsprivilege.PluginEntrySelectionRequest
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.component.ActionButton
import org.lsposed.lsprivilege.ui.component.BackTopBar
import org.lsposed.lsprivilege.ui.component.ChoiceListItem
import org.lsposed.lsprivilege.ui.component.PluginIcon
import org.lsposed.lsprivilege.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.ui.kit.Spacing
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator
import org.lsposed.lsprivilege.ui.navigation3.PluginEntryIdentity
import org.lsposed.lsprivilege.ui.navigation3.Route
import top.yukonga.miuix.kmp.nav.core.NavDisplay
import top.yukonga.miuix.kmp.nav.core.NavKey
import top.yukonga.miuix.kmp.nav.core.rememberNavBackStack

/** Ordinary PluginUi and run preparation use the same request editor, never a UI resolver. */
@Composable
fun PluginEntryScreen(identity: PluginEntryIdentity, ordinaryPage: Boolean) {
    val owner = LocalUiCompositionOwner.current
    val navigator = LocalNavigator.current
    val model: PluginEntryViewModel = viewModel(factory = remember {
        viewModelFactory { initializer { PluginEntryViewModel() } }
    })
    val exact = remember(identity) { identity.exactRef() }
    LaunchedEffect(model) { model.start(owner, exact, ordinaryPage) }
    val currentRoute = if (ordinaryPage) Route.PluginUi(identity) else Route.PluginEntrySelection(identity)
    LaunchedEffect(model.complete, navigator.current()) {
        if (model.complete && navigator.current() == currentRoute) navigator.pop()
    }
    val request = model.request
    val page = model.page
    val kit = LocalUiKit.current
    when {
        page != null -> {
            val locale by page.locale.collectAsStateWithLifecycle()
            val title = remember(page, locale) { page.title }
            kit.Page(topBar = { BackTopBar(title, navigator::pop) }, bottomBar = {}) {
                Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("plugin.ui.content")) {
                    page.ui.Content()
                }
            }
        }
        request != null -> key(request) {
            val management = owner.pluginManagementState()
            val plugins = (management as? org.lsposed.lsprivilege.PluginManagementUiState.Ready)?.plugins.orEmpty()
            PluginEntrySelectionScreen(
                request = request,
                model = model,
                displayName = { publication ->
                    plugins.firstOrNull { it.identity == publication.exactRef.module.plugin }?.name ?: publication.pluginName
                },
                icon = { publication -> plugins.firstOrNull { it.identity == publication.exactRef.module.plugin }?.icon },
                onBack = navigator::pop,
                onSave = { model.save(owner, ordinaryPage) },
                onRefresh = { model.retry(owner, request.entry.exactRef, ordinaryPage) },
            )
        }
        else -> kit.Page(
            topBar = { BackTopBar(stringResource(Res.string.plugin_ui_open), navigator::pop) },
            bottomBar = {},
        ) {
            Column(Modifier.fillMaxSize().navigationBarsPadding().padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                if (model.preparing || model.saving) kit.Body(stringResource(Res.string.run_definition_preparing), Modifier)
                if (model.saved && model.failure != null) kit.Body(stringResource(Res.string.plugin_choice_saved_unready), Modifier)
                if (model.busy && model.failure == null) kit.Body(stringResource(Res.string.run_selection_busy), Modifier)
                model.failure?.let { kit.Body(it, Modifier) }
                if (model.failure != null || model.busy) {
                    ActionButton(stringResource(Res.string.plugin_choice_recheck), { model.retry(owner, exact, ordinaryPage) })
                }
            }
        }
    }
}

@Serializable
private sealed interface ChoiceRoute : NavKey {
    @Serializable data object Overview : ChoiceRoute
    @Serializable data class Candidates(
        val caller: PluginEntryIdentity,
        val contractKind: String,
        val contractId: String,
    ) : ChoiceRoute
}

/** Nested entries make system/gesture back cancel only the single-item draft. */
@Composable
private fun PluginEntrySelectionScreen(
    request: PluginEntrySelectionRequest,
    model: PluginEntryViewModel,
    displayName: (PluginEntryPublication) -> String,
    icon: (PluginEntryPublication) -> org.lsposed.lsprivilege.plugin.api.PluginManifestIconRef?,
    onBack: () -> Unit,
    onSave: () -> Unit,
    onRefresh: () -> Unit,
) {
    val stack = rememberNavBackStack<ChoiceRoute>(ChoiceRoute.Overview)
    val kit = LocalUiKit.current
    val back: () -> Unit = { if (stack.size > 1) stack.removeLastOrNull() else onBack() }
    NavDisplay(backStack = stack, onBack = back) {
        entry<ChoiceRoute.Overview> {
            val focusTargets = remember(request) { request.choices.map { FocusRequester() } }
            LaunchedEffect(stack.size) {
                if (stack.size == 1) model.lastChoice?.let { index ->
                    androidx.compose.runtime.withFrameNanos { }
                    focusTargets.getOrNull(index)?.requestFocus()
                }
            }
            kit.Page(
                topBar = { BackTopBar(stringResource(Res.string.plugin_choice_title), onBack) },
                bottomBar = {
                    Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(Spacing.lg)) {
                        ActionButton(
                            stringResource(if (model.saving) Res.string.plugin_choice_saving else Res.string.plugin_choice_save_recheck),
                            onSave,
                            Modifier.fillMaxWidth().testTag("plugin.choice.save"),
                            enabled = !model.saving && !model.preparing && !model.needsRefresh && model.drafts.size == request.choices.size,
                        )
                    }
                },
            ) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    kit.Body(stringResource(Res.string.plugin_choice_scope, request.domainId), Modifier)
                    kit.Body(stringResource(Res.string.plugin_choice_pending_count, request.choices.size - model.drafts.size), Modifier)
                    if (model.saved) kit.Body(stringResource(Res.string.plugin_choice_saved_more), Modifier)
                    model.failure?.let { kit.Body(it, Modifier) }
                    if (model.needsRefresh) ActionButton(stringResource(Res.string.plugin_choice_refresh), onRefresh, enabled = !model.preparing)
                    request.choices.withIndex().groupBy { it.value.caller.exactRef }.values.forEach { choices ->
                        val caller = choices.first().value.caller
                        kit.Section("${displayName(caller)} · ${caller.declarationId}\n${caller.coordinate} · ${versionLabel(caller)}") {
                            choices.forEach { (index, choice) ->
                                val selected = model.drafts[index]
                                ChoiceListItem(
                                    title = choice.contractId,
                                    summary = selected?.let { "${displayName(it)} · ${versionLabel(it)}" } ?: stringResource(Res.string.plugin_choice_pending),
                                    detail = selected?.let { "${it.coordinate}\n${it.publicationId}" },
                                    enabled = !model.saving && !model.preparing,
                                    modifier = Modifier.focusRequester(focusTargets[index]).testTag("plugin.choice.contract.$index"),
                                    onClick = {
                                        model.lastChoice = index
                                        stack.add(ChoiceRoute.Candidates(PluginEntryIdentity.from(choice.caller.exactRef), choice.contractKind, choice.contractId))
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
        entry<ChoiceRoute.Candidates> { route ->
            val choiceIndex = request.choices.indexOfFirst {
                PluginEntryIdentity.from(it.caller.exactRef) == route.caller && it.contractKind == route.contractKind && it.contractId == route.contractId
            }
            val choice = request.choices.getOrNull(choiceIndex)
            if (choice != null) {
                val temporary: CandidateChoiceViewModel = viewModel(factory = remember {
                    viewModelFactory { initializer { CandidateChoiceViewModel(model.drafts[choiceIndex]) } }
                })
                kit.Page(
                    topBar = { BackTopBar(choice.contractId, back) },
                    bottomBar = {
                        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(Spacing.lg)) {
                            ActionButton(
                                stringResource(Res.string.plugin_choice_done),
                                { temporary.selected?.let { model.choose(choiceIndex, it) }; back() },
                                Modifier.fillMaxWidth().testTag("plugin.choice.done"),
                                enabled = temporary.selected != null,
                            )
                        }
                    },
                ) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).selectableGroup().padding(Spacing.lg)) {
                        choice.candidates.forEachIndexed { index, candidate ->
                            ChoiceListItem(
                                title = "${displayName(candidate)} · ${versionLabel(candidate)}",
                                summary = candidate.coordinate,
                                detail = candidateDisambiguation(candidate, choice.candidates),
                                selected = temporary.selected?.exactRef == candidate.exactRef,
                                modifier = Modifier.testTag("plugin.choice.candidate.$index"),
                                leadingContent = { PluginIcon(icon(candidate), Modifier.size(32.dp)) },
                                onClick = { temporary.selected = candidate },
                            )
                        }
                        if (choice.candidates.isEmpty()) kit.Body(stringResource(Res.string.plugin_choice_no_candidates), Modifier)
                    }
                }
            } else {
                LaunchedEffect(route) { back() }
            }
        }
    }
}

private class CandidateChoiceViewModel(initial: PluginEntryPublication?) : ViewModel() {
    var selected by mutableStateOf(initial)
}

private fun versionLabel(publication: PluginEntryPublication): String {
    val version = publication.exactRef.module.plugin.release.version
    return if (publication.versionName == version) version else "${publication.versionName} ($version)"
}

/** Presentation-only disambiguation; compatibility and candidate order remain Host-owned. */
private fun candidateDisambiguation(candidate: PluginEntryPublication, candidates: List<PluginEntryPublication>): String? {
    val sameRelease = candidates.filter { it.coordinate == candidate.coordinate && it.versionName == candidate.versionName }
    if (sameRelease.size < 2) return null
    val publication = "${candidate.exactRef.module.moduleId} · ${candidate.declarationId} · ${candidate.publicationId}"
    val samePublication = sameRelease.filter { it.exactRef.module.moduleId == candidate.exactRef.module.moduleId && it.publicationId == candidate.publicationId }
    if (samePublication.size < 2) return publication
    val digest = candidate.exactRef.module.plugin.archiveSha256
    val length = (8..digest.length).firstOrNull { size -> samePublication.count { it.exactRef.module.plugin.archiveSha256.take(size) == digest.take(size) } == 1 }
    return if (length != null) "$publication · ${digest.take(length)}" else "$publication · $digest · ${candidate.exactRef.module.contentSha256}"
}
