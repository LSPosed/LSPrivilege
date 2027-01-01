package org.lsposed.lsprivilege.plugin.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import org.lsposed.lsprivilege.plugin.api.AttackSession
import org.lsposed.lsprivilege.plugin.api.ExtensionCardinality
import org.lsposed.lsprivilege.plugin.api.ExtensionPoint
import org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure
import org.lsposed.lsprivilege.plugin.api.ResourceProviderScope
import org.lsposed.lsprivilege.plugin.api.AttackInputException

interface AttackUiScope<R> {
    val session: AttackSession<R>
    val outcomeState: State<R?>
    val infrastructureFailureState: State<RunInfrastructureFailure?>
    val inputFailureState: State<AttackInputException?>
    val outcome: R?
    val infrastructureFailure: RunInfrastructureFailure?
    fun requestRun()
    suspend fun prepareProvider(pointId: String)
}

@ExtensionPoint(id = "lsprivilege.attackUiProfile", cardinality = ExtensionCardinality.MULTIPLE)
interface AttackUiProfile<R> {
    val attackId: String
    /** Localized display text; blank values use the contribution static text. */
    val name: String get() = ""
    val description: String get() = ""
    @Composable fun Preparation(scope: AttackUiScope<R>)
    @Composable fun Runtime(scope: AttackUiScope<R>)
}

interface ResourceProviderScopeUi<T : Any> : ResourceProviderScope<T>
