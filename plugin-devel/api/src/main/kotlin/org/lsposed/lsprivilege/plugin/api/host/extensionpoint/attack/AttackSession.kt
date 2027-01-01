package org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.lsposed.lsprivilege.plugin.api.Container
import org.lsposed.lsprivilege.plugin.api.ResourceRef

interface AttackSession<R> {
    /** Plugin-reported support for this session's current configuration; never execution admission. */
    val status: StateFlow<AttackStatus> get() = unavailableAttackStatus
    fun onResourceSelected(ref: ResourceRef<*>) {}
    suspend fun execute(container: Container): R
    fun onResult(outcome: R)
}

private val unavailableAttackStatus = MutableStateFlow(AttackStatus()).asStateFlow()
