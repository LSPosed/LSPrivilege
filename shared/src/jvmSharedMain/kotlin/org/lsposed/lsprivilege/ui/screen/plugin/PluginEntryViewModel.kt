package org.lsposed.lsprivilege.ui.screen.plugin

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.lsposed.lsprivilege.PluginAttackSelectionResult
import org.lsposed.lsprivilege.PluginEntrySelectionInspection
import org.lsposed.lsprivilege.PluginEntrySelectionTarget
import org.lsposed.lsprivilege.PluginEntryPublication
import org.lsposed.lsprivilege.PluginEntrySelection
import org.lsposed.lsprivilege.PluginEntrySelectionRequest
import org.lsposed.lsprivilege.PluginUiOpenResult
import org.lsposed.lsprivilege.PreparedPluginUi
import org.lsposed.lsprivilege.UiCompositionOwner
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef

internal enum class PluginEntryMode { OrdinaryPage, RunPreparation, Management }

/** The navigation entry retains ordinary objects; removing it only drops these references. */
internal class PluginEntryViewModel : ViewModel() {
    var page by mutableStateOf<PreparedPluginUi?>(null)
        private set
    var request by mutableStateOf<PluginEntrySelectionRequest?>(null)
        private set
    var drafts by mutableStateOf<Map<Int, PluginEntryPublication>>(emptyMap())
        private set
    var preparing by mutableStateOf(false)
        private set
    var saving by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var failure by mutableStateOf<String?>(null)
        private set
    var needsRefresh by mutableStateOf(false)
        private set
    var saved by mutableStateOf(false)
        private set
    var complete by mutableStateOf(false)
        private set
    var inspection by mutableStateOf<PluginEntrySelectionInspection?>(null)
        private set
    private var managementTarget: PluginEntrySelectionTarget? = null
    var lastChoice by mutableStateOf<Int?>(null)
    private var started = false

    fun start(owner: UiCompositionOwner, exact: ExactExtensionRef?, mode: PluginEntryMode, target: PluginEntrySelectionTarget? = null) {
        if (started) return
        started = true
        managementTarget = target
        val pending = owner.pluginRunState.value.entrySelection
        if (mode == PluginEntryMode.RunPreparation && pending != null && pending.entry.exactRef == exact) {
            accept(pending)
        } else retry(owner, exact, mode)
    }

    fun choose(index: Int, candidate: PluginEntryPublication) {
        if (!saving && request?.choices?.getOrNull(index)?.candidates?.contains(candidate) == true) {
            drafts = drafts + (index to candidate)
        }
    }

    fun retry(owner: UiCompositionOwner, exact: ExactExtensionRef?, mode: PluginEntryMode) {
        if (preparing || saving) return
        preparing = true
        busy = false
        viewModelScope.launch {
            failure = null
            try {
                prepare(owner, exact, mode)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = error.message ?: error.javaClass.simpleName
            } finally {
                preparing = false
            }
        }
    }

    fun save(owner: UiCompositionOwner, mode: PluginEntryMode) {
        val current = request ?: return
        if (saving || preparing || needsRefresh || drafts.size != current.choices.size) return
        val decisions = current.choices.mapIndexed { index, choice ->
            PluginEntrySelection(choice, drafts.getValue(index))
        }
        saving = true
        busy = false
        viewModelScope.launch {
            failure = null
            try {
                owner.selectPluginEntryImplementations(current, decisions)
                saved = true
                request = null
                drafts = emptyMap()
                if (mode == PluginEntryMode.Management) {
                    complete = true
                } else {
                    // The conflict may be in an injected UiProfile. Retry the original entry, never the candidate.
                    prepare(owner, current.entry.exactRef, mode)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                needsRefresh = request != null
                failure = error.message ?: error.javaClass.simpleName
            } finally {
                saving = false
            }
        }
    }

    private fun accept(next: PluginEntrySelectionRequest) {
        val previous = request
        val retained = next.choices.mapIndexedNotNull { index, choice ->
            val previousIndex = previous?.choices?.indexOfFirst {
                it.caller.exactRef.module.plugin == choice.caller.exactRef.module.plugin && it.contractKind == choice.contractKind && it.contractId == choice.contractId
            } ?: -1
            val selected = drafts[previousIndex] ?: choice.selected?.takeIf { choice.selectionUnavailableReason == null }
            choice.candidates.find { it.exactRef == selected?.exactRef }?.let { index to it }
        }.toMap()
        request = next
        drafts = retained
        needsRefresh = false
    }

    private suspend fun prepare(owner: UiCompositionOwner, exact: ExactExtensionRef?, mode: PluginEntryMode) {
        if (mode == PluginEntryMode.Management) {
            val result = owner.preparePluginEntrySelection(requireNotNull(managementTarget))
            inspection = result
            if (result.request != null) accept(result.request) else {
                request = null
                drafts = emptyMap()
            }
        } else if (mode == PluginEntryMode.OrdinaryPage) {
            when (val result = owner.openPluginUi(requireNotNull(exact))) {
                is PluginUiOpenResult.Ready -> { page = result.page; request = null }
                is PluginUiOpenResult.NeedsSelection -> accept(result.request)
                is PluginUiOpenResult.Failed -> { request = null; failure = result.reason }
            }
        } else {
            when (val result = owner.selectAttack(requireNotNull(exact))) {
                PluginAttackSelectionResult.Selected -> { request = null; complete = true }
                is PluginAttackSelectionResult.NeedsSelection -> accept(result.request)
                is PluginAttackSelectionResult.Failed -> { request = null; failure = result.reason }
                PluginAttackSelectionResult.Busy -> { request = null; busy = true; failure = owner.pluginRunState.value.selectionError }
                PluginAttackSelectionResult.Superseded -> { request = null; complete = true }
            }
        }
    }

    override fun onCleared() {
        page = null
        request = null
        drafts = emptyMap()
        inspection = null
    }
}
