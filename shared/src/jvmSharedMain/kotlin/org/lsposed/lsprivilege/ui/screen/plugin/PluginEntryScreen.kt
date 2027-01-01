package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import org.lsposed.lsprivilege.ui.component.PluginInformationDisclosure
import org.lsposed.lsprivilege.ui.component.PluginInformationContent
import org.lsposed.lsprivilege.ui.component.PluginInformationText
import org.lsposed.lsprivilege.ui.component.PluginInformationRows
import org.lsposed.lsprivilege.ui.component.PluginInformationGroup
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
fun PluginEntryScreen(
    identity: PluginEntryIdentity? = null,
    ordinaryPage: Boolean,
    managementTarget: org.lsposed.lsprivilege.PluginEntrySelectionTarget? = null,
) {
    val owner = LocalUiCompositionOwner.current
    val navigator = LocalNavigator.current
    val model: PluginEntryViewModel = viewModel(factory = remember {
        viewModelFactory { initializer { PluginEntryViewModel() } }
    })
    val exact = remember(identity) { identity?.exactRef() }
    val management = managementTarget != null
    val mode = when {
        management -> PluginEntryMode.Management
        ordinaryPage -> PluginEntryMode.OrdinaryPage
        else -> PluginEntryMode.RunPreparation
    }
    LaunchedEffect(model) { model.start(owner, exact, mode, managementTarget) }
    val currentRoute = when (mode) {
        PluginEntryMode.Management -> Route.PluginSelectionManagement(requireNotNull(managementTarget))
        PluginEntryMode.OrdinaryPage -> Route.PluginUi(requireNotNull(identity))
        PluginEntryMode.RunPreparation -> Route.PluginEntrySelection(requireNotNull(identity))
    }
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
            val managementState = owner.pluginManagementState()
            val plugins = (managementState as? org.lsposed.lsprivilege.PluginManagementUiState.Ready)?.plugins.orEmpty()
            PluginEntrySelectionScreen(
                request = request,
                model = model,
                management = management,
                displayName = { publication ->
                    plugins.firstOrNull { it.identity == publication.exactRef.module.plugin }?.name ?: publication.pluginName
                },
                icon = { publication -> plugins.firstOrNull { it.identity == publication.exactRef.module.plugin }?.icon },
                onBack = navigator::pop,
                onSave = { model.save(owner, mode) },
                onRefresh = { model.retry(owner, request.entry.exactRef, mode) },
            )
        }
        else -> kit.Page(
            topBar = { BackTopBar(stringResource(if (management) Res.string.plugin_choice_title else Res.string.plugin_ui_open), navigator::pop) },
            bottomBar = {},
        ) {
            Column(Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                if (management && !model.preparing && !model.complete) model.inspection?.let { inspection ->
                    val target = inspection.target
                    val plugin = (owner.pluginManagementState() as? org.lsposed.lsprivilege.PluginManagementUiState.Ready)
                        ?.plugins?.singleOrNull { it.identity.release.groupId == target.groupId &&
                            it.identity.release.artifactId == target.artifactId && it.identity.release.version == target.version &&
                            it.identity.release.variant == target.variant && it.identity.archiveSha256 == target.archiveSha256 }
                    val version = plugin?.let { "${it.versionName} (${it.versionCode})" } ?: "${target.version} (—)"
                    kit.Body("${plugin?.name ?: target.artifactId} · $version\n${target.declarationId}", Modifier)
                    kit.Body(stringResource(Res.string.plugin_choice_scope, inspection.target.domainId), Modifier)
                    kit.Body(stringResource(if (inspection.status == org.lsposed.lsprivilege.PluginEntryInspectionStatus.Unavailable)
                        Res.string.plugin_choice_inspection_unavailable else Res.string.plugin_choice_no_editable), Modifier)
                    inspection.choices.forEach { PluginSelectionReadOnlyChoice(it, inspection.target.domainId) }
                    inspection.diagnostics.forEach { kit.Body(it, Modifier) }
                    ActionButton(stringResource(Res.string.plugin_choice_refresh), { model.retry(owner, exact, mode) })
                }
                if (model.preparing || model.saving) kit.Body(stringResource(Res.string.run_definition_preparing), Modifier)
                if (model.saved && model.failure != null) kit.Body(stringResource(Res.string.plugin_choice_saved_unready), Modifier)
                if (model.busy && model.failure == null) kit.Body(stringResource(Res.string.run_selection_busy), Modifier)
                model.failure?.let { kit.Body(it, Modifier) }
                if (model.failure != null || model.busy) {
                    ActionButton(stringResource(Res.string.plugin_choice_recheck), { model.retry(owner, exact, mode) })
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
    management: Boolean,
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
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(Spacing.lg), horizontalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        Column(Modifier.weight(1f)) {
                            kit.SecondaryButton(stringResource(if (model.saving) Res.string.action_back else Res.string.plugin_choice_cancel), true, onBack)
                        }
                        Column(Modifier.weight(1f)) {
                        ActionButton(
                            stringResource(when {
                                model.saving -> Res.string.plugin_choice_saving
                                management -> Res.string.plugin_choice_save
                                else -> Res.string.plugin_choice_save_recheck
                            }),
                            onSave,
                            Modifier.fillMaxWidth().testTag("plugin.choice.save"),
                            enabled = !model.saving && !model.preparing && !model.needsRefresh && model.drafts.size == request.choices.size,
                        )
                        }
                    }
                },
            ) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                    kit.Body(stringResource(Res.string.plugin_choice_scope, request.domainId), Modifier)
                    kit.Body(stringResource(Res.string.plugin_choice_pending_count, request.choices.size - model.drafts.size), Modifier)
                    if (model.saved && !management) kit.Body(stringResource(Res.string.plugin_choice_saved_more), Modifier)
                    model.failure?.let { kit.Body(it, Modifier) }
                    if (management) {
                        model.inspection?.diagnostics?.forEach { kit.Body(it, Modifier) }
                        model.inspection?.choices?.filter { it.readOnlyReason != null }?.forEach {
                            PluginSelectionReadOnlyChoice(it, request.domainId)
                        }
                    }
                    if (model.needsRefresh) ActionButton(stringResource(Res.string.plugin_choice_refresh), onRefresh, enabled = !model.preparing)
                    request.choices.withIndex().groupBy { it.value.caller.exactRef }.values.forEach { choices ->
                        val caller = choices.first().value.caller
                        PluginInformationGroup("${displayName(caller)} · ${caller.declarationId}", content = {
                            PluginInformationText("${caller.coordinate} · ${versionLabel(caller)}", secondary = true)
                        }, rows = {
                            choices.forEach { (index, choice) ->
                                val selected = model.drafts[index] ?: choice.selected
                                ChoiceListItem(
                                    grouped = true,
                                    title = choice.contractId,
                                    summary = selected?.let { "${displayName(it)} · ${versionLabel(it)}" } ?: stringResource(Res.string.plugin_choice_pending),
                                    detail = listOfNotNull(selected?.coordinate, selected?.let { candidateDisambiguation(it, choice.candidates) },
                                        choice.selectionUnavailableReason?.takeIf { model.drafts[index] == null }).joinToString("\n").takeIf { it.isNotEmpty() },
                                    enabled = !model.saving && !model.preparing,
                                    modifier = Modifier.focusRequester(focusTargets[index]).testTag("plugin.choice.contract.$index"),
                                    onClick = {
                                        model.lastChoice = index
                                        stack.add(ChoiceRoute.Candidates(PluginEntryIdentity.from(choice.caller.exactRef), choice.contractKind, choice.contractId))
                                    },
                                )
                            }
                        })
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
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.lg), verticalArrangement = Arrangement.spacedBy(Spacing.md)) {
                        if (choice.candidates.isNotEmpty()) PluginInformationRows {
                            Column(Modifier.selectableGroup()) {
                                choice.candidates.forEachIndexed { index, candidate ->
                                    val candidateIcon = icon(candidate)
                                    val leading: (@Composable () -> Unit)? = if (candidateIcon == null) null
                                        else ({ PluginIcon(candidateIcon, Modifier.size(32.dp)) })
                                    ChoiceListItem(
                                        grouped = true,
                                        title = "${displayName(candidate)} · ${versionLabel(candidate)}",
                                        summary = candidate.coordinate,
                                        detail = candidateDisambiguation(candidate, choice.candidates),
                                        selected = temporary.selected?.exactRef == candidate.exactRef,
                                        modifier = Modifier.testTag("plugin.choice.candidate.$index"),
                                        leadingContent = leading,
                                        onClick = { temporary.selected = candidate },
                                    )
                                }
                            }
                        }
                        if (choice.candidates.isNotEmpty()) PluginInformationRows {
                            PluginInformationDisclosure(stringResource(Res.string.plugin_technical_details), Modifier.testTag("plugin.choice.technical")) {
                                PluginInformationContent {
                                    choice.candidates.forEach { candidate ->
                                        PluginInformationText("${displayName(candidate)} · ${versionLabel(candidate)}")
                                        PluginInformationText("${candidate.exactRef.module.moduleId} · ${candidate.declarationId} · ${candidate.publicationId}", secondary = true)
                                    }
                                }
                            }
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

internal fun versionLabel(publication: PluginEntryPublication): String {
    return "${publication.versionName} (${publication.versionCode ?: "—"})"
}

/** Presentation-only disambiguation; compatibility and candidate order remain Host-owned. */
internal fun candidateDisambiguation(candidate: PluginEntryPublication, candidates: List<PluginEntryPublication>): String? {
    val sameRelease = candidates.filter { it.coordinate == candidate.coordinate && it.versionName == candidate.versionName }
    if (sameRelease.size < 2) return null
    val publication = "${candidate.exactRef.module.moduleId} · ${candidate.declarationId} · ${candidate.publicationId}"
    val samePublication = sameRelease.filter { it.exactRef.module.moduleId == candidate.exactRef.module.moduleId && it.publicationId == candidate.publicationId }
    if (samePublication.size < 2) return publication
    val digest = candidate.exactRef.module.plugin.archiveSha256
    val length = (8..digest.length).firstOrNull { size -> samePublication.count { it.exactRef.module.plugin.archiveSha256.take(size) == digest.take(size) } == 1 }
    return if (length != null) "$publication · ${digest.take(length)}" else "$publication · $digest · ${candidate.exactRef.module.contentSha256}"
}
