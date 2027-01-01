package org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack

import androidx.compose.runtime.State
import org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure

interface AttackUiScope<R> {
    val phase: kotlinx.coroutines.flow.StateFlow<AttackPhase>
    val session: AttackSession<R>
    val outcomeState: State<R?>
    val infrastructureFailureState: State<RunInfrastructureFailure?>
    val inputFailureState: State<AttackInputException?>
    val outcome: R?
    val infrastructureFailure: RunInfrastructureFailure?
    fun requestRun()
    suspend fun prepareProvider(pointId: String)
}
