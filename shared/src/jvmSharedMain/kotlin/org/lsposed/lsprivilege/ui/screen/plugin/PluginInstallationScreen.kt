package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.*
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.plugin.ui.component.BackTopBar
import org.lsposed.lsprivilege.plugin.ui.component.CheckListItem
import org.lsposed.lsprivilege.plugin.ui.component.ChoiceListItem
import org.lsposed.lsprivilege.plugin.ui.component.SelectionField
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationContent
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationRows
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationGroup
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationText
import org.lsposed.lsprivilege.plugin.ui.component.PluginInformationDisclosure
import org.lsposed.lsprivilege.plugin.ui.component.dialog.rememberConfirmDialog
import org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.ui.navigation3.Route
import org.lsposed.lsprivilege.ui.navigation3.LocalNavigator

@Composable
fun PluginInstallationScreen(detail: String? = null) {
    val owner = LocalUiCompositionOwner.current
    val state by owner.pluginInstallationState.collectAsStateWithLifecycle()
    if (detail == null && state.candidates.isNotEmpty() && state.phase in setOf(
        PluginInstallationPhase.Draft, PluginInstallationPhase.Checking, PluginInstallationPhase.Checked,
    )) {
        SideEffect { owner.markPluginInstallationPresented() }
    }
    val managed = (owner.pluginManagementState() as? PluginManagementUiState.Ready)?.plugins.orEmpty()
    val labels = managed.associate { it.key to "${it.name} · ${it.coordinate} · ${it.versionName} (${it.versionCode})" } +
        state.candidates.associate { it.key to "${it.name} · ${it.coordinate} · ${it.versionName} (${it.versionCode})" }
    val navigator = LocalNavigator.current
    val kit = LocalUiKit.current
    val scope = rememberCoroutineScope()
    val failureDialog = rememberConfirmDialog()
    val failureTitle = stringResource(Res.string.plugin_command_failed)
    val busy = state.phase in setOf(PluginInstallationPhase.Preparing, PluginInstallationPhase.Checking, PluginInstallationPhase.Submitting)
    fun back() {
        if (detail != null) navigator.pop()
        else {
            if (state.phase != PluginInstallationPhase.Submitting) owner.cancelPluginInstallation()
            navigator.pop()
        }
    }
    kit.Page(topBar = { BackTopBar(stringResource(Res.string.install_assistant), ::back) }, bottomBar = {
        if (detail == null) {
            Row(Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp).testTag("plugin.installation.actions"), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(Modifier.weight(1f)) {
                    kit.SecondaryButton(stringResource(when {
                        state.phase == PluginInstallationPhase.Finished -> Res.string.plugin_choice_done
                        busy && state.phase != PluginInstallationPhase.Submitting -> Res.string.install_cancel
                        else -> Res.string.install_back
                    }), true, ::back)
                }
                if (state.canConfirm || state.phase == PluginInstallationPhase.Submitting ||
                    (state.candidates.isNotEmpty() && (state.phase != PluginInstallationPhase.Finished || state.selections.any { it.selected }))) Column(Modifier.weight(1f)) {
                if (state.canConfirm) {
                    Column(Modifier.testTag("plugin.installation.confirm")) {
                        kit.PrimaryButton(stringResource(if (state.check?.needsRiskConfirmation == true) Res.string.install_confirm_anyway else Res.string.install_confirm), true) {
                            owner.confirmPluginInstallation(acceptRisks = state.check?.needsRiskConfirmation == true)
                        }
                    }
                } else if (state.candidates.isNotEmpty() && state.phase != PluginInstallationPhase.Submitting &&
                    (state.phase != PluginInstallationPhase.Finished || state.selections.any { it.selected })) {
                    kit.PrimaryButton(stringResource(if (state.phase == PluginInstallationPhase.Finished)
                        Res.string.install_recheck_remaining else Res.string.install_check),
                        !busy && state.selections.any { it.selected }) {
                        scope.launch {
                            try {
                                owner.checkPluginInstallation()
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (failure: Exception) {
                                failureDialog.showConfirm(failureTitle, failure.message ?: failure.javaClass.simpleName)
                            }
                        }
                    }
                }
                if (state.phase == PluginInstallationPhase.Submitting) {
                    kit.SecondaryButton(stringResource(Res.string.install_cancel_submission), true) {
                        owner.cancelPluginInstallation()
                    }
                }
                }
            }
        }
    }) {
        LazyColumn(
            Modifier.fillMaxSize().testTag(if (detail == null) "plugin.installation" else "plugin.installation.$detail").then(if (detail != null) Modifier.navigationBarsPadding() else Modifier).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item("phase") {
                kit.Body(stringResource(when (state.phase) {
                    PluginInstallationPhase.Empty -> Res.string.install_empty
                    PluginInstallationPhase.Preparing -> Res.string.install_preparing
                    PluginInstallationPhase.Draft -> Res.string.install_draft
                    PluginInstallationPhase.Checking -> Res.string.install_checking
                    PluginInstallationPhase.Checked -> Res.string.install_checked
                    PluginInstallationPhase.Submitting -> Res.string.install_submitting
                    PluginInstallationPhase.Finished -> Res.string.install_finished
                    PluginInstallationPhase.Failed -> Res.string.install_failed
                }), Modifier)
                state.failure?.let { kit.Banner(it) }
            }
            if (detail == null) {
                state.candidates.map { it.source }.distinct().singleOrNull()?.let { source ->
                    item("source") { PluginInformationText(installationSourceLabel(source), secondary = true) }
                }
                state.check?.let { check ->
                    item("summary") {
                        Column(Modifier.testTag("plugin.installation.summary"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        if (check.materialFailures.isNotEmpty() || check.needsRiskConfirmation) {
                            kit.Banner(stringResource(when {
                                check.materialFailures.isNotEmpty() -> Res.string.install_blocked
                                check.impacts.any { it.status == PluginInstallationImpactStatus.Unavailable } -> Res.string.install_unavailable
                                check.impacts.any { it.status == PluginInstallationImpactStatus.Unknown } -> Res.string.install_unknown
                                check.impacts.any { it.status == PluginInstallationImpactStatus.NeedsSelection } -> Res.string.install_needs_selection
                                else -> Res.string.install_risks
                            }))
                        } else PluginInformationText(stringResource(Res.string.install_no_known_issues))
                        check.materialFailures.filterKeys { key -> state.candidates.none { it.key == key } }
                            .forEach { (key, reason) -> kit.Body("${labels[key] ?: key}: $reason", Modifier) }
                        PluginInformationText(stringResource(Res.string.install_coverage, check.checkedEntries,
                            check.impacts.count { it.status == PluginInstallationImpactStatus.Unknown || it.status == PluginInstallationImpactStatus.NotChecked }), secondary = true)
                        PluginInformationRows {
                        ChoiceListItem(stringResource(Res.string.install_impacts, check.impacts.distinctBy { listOf(it.pluginKey, it.domainId, it.entry, it.contract) }.size), null, grouped = true, modifier = Modifier.testTag("plugin.installation.open.impacts")) { navigator.push(Route.PluginInstallationDetails("impacts")) }
                        ChoiceListItem(stringResource(Res.string.install_declarations, check.declarations.distinctBy { listOf(it.pluginKey, it.kind, it.id) }.size), null, grouped = true, modifier = Modifier.testTag("plugin.installation.open.declarations")) { navigator.push(Route.PluginInstallationDetails("declarations")) }
                        ChoiceListItem(stringResource(Res.string.install_dependencies, check.dependencies.distinctBy { listOf(it.pluginKey, it.kind, it.id) }.size), null, grouped = true, modifier = Modifier.testTag("plugin.installation.open.dependencies")) { navigator.push(Route.PluginInstallationDetails("dependencies")) }
                        }
                      }
                    }
                }
                items(state.candidates, key = { it.key }) { candidate ->
                    val selection = state.selections.singleOrNull { it.candidateKey == candidate.key }
                    PluginInformationGroup(candidate.name, rows = {
                        if (selection != null) {
                            CheckListItem(stringResource(Res.string.install_select), checked = selection.selected,
                                enabled = !busy, modifier = Modifier.testTag("plugin.installation.select.${candidate.key}")) {
                                owner.updatePluginInstallationSelection(selection.copy(selected = it))
                            }
                            val old = candidate.existing.singleOrNull { it.key == selection.replaceKey }
                            val exact = candidate.existing.singleOrNull { it.key == candidate.key }
                            val replacements = exact?.let { listOf(it) } ?: (listOf(null) + candidate.existing)
                            if (candidate.existing.isNotEmpty()) {
                                SelectionField(
                                    grouped = true,
                                    enabled = !busy && selection.selected,
                                    title = stringResource(Res.string.install_operation),
                                    items = replacements.map { previous ->
                                        if (previous == null) stringResource(Res.string.install_keep_both) else {
                                            val version = "${previous.versionName} (${previous.versionCode})"
                                            if (candidate.existing.count { other -> other.versionName == previous.versionName && other.versionCode == previous.versionCode } > 1)
                                                "$version · ${previous.key}" else version
                                        }
                                    },
                                    selectedIndex = replacements.indexOfFirst { it?.key == selection.replaceKey },
                                    placeholder = stringResource(Res.string.install_choose_previous),
                                    onSelect = { index -> owner.updatePluginInstallationSelection(selection.copy(
                                        replaceKey = replacements.getOrNull(index)?.key,
                                        enabled = replacements.getOrNull(index)?.enabled ?: candidate.bundled,
                                    )) },
                                )
                                PluginInformationContent {
                                    kit.Body(stringResource(when {
                                        old == null -> Res.string.install_keep_both
                                        candidate.versionCode > old.versionCode -> Res.string.install_upgrade
                                        candidate.versionCode < old.versionCode -> Res.string.install_downgrade
                                        else -> Res.string.install_replace_same
                                    }), Modifier)
                                    if (old != null) {
                                        kit.Body("${old.versionName} (${old.versionCode}) → ${candidate.versionName} (${candidate.versionCode})", Modifier)
                                        PluginInformationDisclosure(stringResource(Res.string.install_previous_details), inGroup = true) {
                                            PluginInformationText(old.key, secondary = true)
                                        }
                                    }
                                }
                            }
                            CheckListItem(stringResource(Res.string.install_enable_after), checked = selection.enabled,
                                enabled = !busy && selection.selected && old == null,
                                modifier = Modifier.testTag("plugin.installation.enable.${candidate.key}")) {
                                owner.updatePluginInstallationSelection(selection.copy(enabled = it))
                            }
                        }
                    }) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            PluginInformationText(candidate.coordinate, secondary = true)
                            PluginInformationText("${candidate.versionName} (${candidate.versionCode})")
                            if (state.candidates.map { it.source }.distinct().size > 1)
                                PluginInformationText(installationSourceLabel(candidate.source), secondary = true)
                            if (state.candidates.count { it.coordinate == candidate.coordinate && it.versionCode == candidate.versionCode && it.versionName == candidate.versionName } > 1)
                                PluginInformationText(candidate.key, secondary = true)
                        }
                        PluginInformationDisclosure(stringResource(Res.string.plugin_technical_details),
                            Modifier.testTag("plugin.installation.identity.${candidate.key}"), inGroup = true) {
                            PluginInformationText("${candidate.source} · ${candidate.platform} · ${candidate.key}", secondary = true)
                        }
                        if (candidate.alreadyInstalled) kit.Body(stringResource(Res.string.install_already_installed), Modifier)
                        if (candidate.withdrawn) kit.Banner(stringResource(Res.string.install_withdrawn))
                        state.check?.let { check ->
                            check.materialFailures[candidate.key]?.let { kit.Banner(it) }
                        }
                    }
                }
                items(state.results, key = { "result:${it.candidateKey}" }) { result ->
                    PluginInformationGroup(state.candidates.singleOrNull { it.key == result.candidateKey }?.name ?: result.candidateKey) {
                        kit.Body(stringResource(if (result.completed) Res.string.install_item_completed else Res.string.install_item_incomplete), Modifier)
                        kit.Body(stringResource(Res.string.install_actual_result, stringResource(if (result.published) Res.string.install_yes else Res.string.install_no), stringResource(if (result.enabled) Res.string.install_yes else Res.string.install_no), stringResource(if (result.inDefaultDomain) Res.string.install_yes else Res.string.install_no)), Modifier)
                        result.diagnostic?.let { reason ->
                            PluginInformationDisclosure(stringResource(Res.string.plugin_technical_details), inGroup = true) {
                                PluginInformationText(reason)
                            }
                        }
                    }
                }

            } else {
                val check = state.check
                if (detail == "impacts") items(check?.impacts.orEmpty()) { impact ->
                    PluginInformationGroup(impact.contract ?: impact.entry) {
                        kit.Body(labels[impact.pluginKey] ?: impact.pluginKey, Modifier)
                        PluginInformationDisclosure(stringResource(Res.string.plugin_installation_key), inGroup = true) {
                            PluginInformationText(impact.pluginKey, secondary = true)
                        }
                        kit.Body("${impact.domainId} · ${impact.entry}", Modifier)
                        kit.Banner(stringResource(when (impact.status) {
                            PluginInstallationImpactStatus.UnchangedFailure -> Res.string.install_existing_failure
                            PluginInstallationImpactStatus.NeedsSelection -> Res.string.install_needs_selection
                            PluginInstallationImpactStatus.Unavailable -> Res.string.install_unavailable
                            PluginInstallationImpactStatus.Unknown -> Res.string.install_unknown
                            PluginInstallationImpactStatus.ChangedContributions -> Res.string.install_contributions
                            PluginInstallationImpactStatus.NotChecked -> Res.string.install_not_checked
                        }))
                        InstallationDetail(impact.before, impact.after)
                    }
                } else items(if (detail == "declarations") check?.declarations.orEmpty() else check?.dependencies.orEmpty()) { change ->
                    PluginInformationGroup(change.id) {
                        kit.Body("${labels[change.pluginKey] ?: change.pluginKey} · ${change.kind}", Modifier)
                        PluginInformationDisclosure(stringResource(Res.string.plugin_installation_key), inGroup = true) {
                            PluginInformationText(change.pluginKey, secondary = true)
                        }
                        kit.Body(when (change.change) {
                            "added" -> stringResource(Res.string.install_added)
                            "removed" -> stringResource(Res.string.install_removed)
                            "changed" -> stringResource(Res.string.install_changed)
                            else -> change.change
                        }, Modifier)
                        InstallationDetail(change.before, change.after)
                    }
                }
                item("return") { kit.SecondaryButton(stringResource(Res.string.install_back_summary), true) { navigator.pop() } }
            }
        }
    }
}

@Composable
private fun InstallationDetail(before: String?, after: String?) {
    val kit = LocalUiKit.current
    var expanded by rememberSaveable { mutableStateOf(false) }
    kit.TextAction(stringResource(if (expanded) Res.string.install_hide_details else Res.string.install_show_details)) { expanded = !expanded }
    if (expanded) Column {
        kit.Body(stringResource(Res.string.install_before, before ?: "—"), Modifier)
        kit.Body(stringResource(Res.string.install_after, after ?: "—"), Modifier)
    }
}

@Composable
private fun installationSourceLabel(source: String): String = stringResource(when (source) {
    "LOCAL_USER" -> Res.string.install_source_file
    "BUNDLED" -> Res.string.install_source_bundled
    "REPOSITORY" -> Res.string.install_source_repository
    else -> Res.string.install_source_other
})
