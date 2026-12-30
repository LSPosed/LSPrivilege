package org.lsposed.lsprivilege.firstparty.diagnose

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.lsposed.lsprivilege.plugin.api.AttackInputException
import org.lsposed.lsprivilege.plugin.api.AttackSession
import org.lsposed.lsprivilege.plugin.api.AttackStatus
import org.lsposed.lsprivilege.plugin.api.AttackStatusKind
import org.lsposed.lsprivilege.plugin.api.Container

class DiagnoseUiLifecycleSession : AttackSession<Unit> {
    private val currentStatus = MutableStateFlow(AttackStatus(AttackStatusKind.MissingConfiguration))
    override val status = currentStatus.asStateFlow()

    fun configure() {
        currentStatus.value = AttackStatus(AttackStatusKind.Supported)
    }

    override suspend fun execute(container: Container) {
        if (status.value.kind != AttackStatusKind.Supported) {
            throw AttackInputException("Configure the UI lifecycle check first")
        }
        // Leave time to switch pages while the real Host run remains active; no attack is performed.
        delay(3_000)
    }

    override fun onResult(outcome: Unit) = Unit
}
