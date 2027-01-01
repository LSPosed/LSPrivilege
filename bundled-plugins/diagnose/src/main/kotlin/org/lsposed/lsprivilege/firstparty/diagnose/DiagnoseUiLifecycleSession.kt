package org.lsposed.lsprivilege.firstparty.diagnose

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackInputException
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackSession
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackStatus
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackStatusKind
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.Container

class DiagnoseUiLifecycleSession(private val context: PluginContext) : AttackSession<Unit> {
    private val currentStatus = MutableStateFlow(AttackStatus(
        AttackStatusKind.Unavailable,
        title = DiagnoseInfo.text(context, "lifecycleNeedsConfiguration") ?: "Configure the lifecycle check",
    ))
    override val status = currentStatus.asStateFlow()

    fun configure() {
        currentStatus.value = AttackStatus(
            AttackStatusKind.Available,
            title = DiagnoseInfo.text(context, "lifecycleReady") ?: "Lifecycle check ready",
        )
    }

    override suspend fun execute(container: Container) {
        if (status.value.kind != AttackStatusKind.Available) {
            throw AttackInputException("Configure the UI lifecycle check first")
        }
        // Leave time to switch pages while the real Host run remains active; no attack is performed.
        delay(3_000)
    }

    override fun onResult(outcome: Unit) = Unit
}
