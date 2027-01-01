package org.lsposed.lsprivilege.plugin.api

import androidx.compose.runtime.State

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
