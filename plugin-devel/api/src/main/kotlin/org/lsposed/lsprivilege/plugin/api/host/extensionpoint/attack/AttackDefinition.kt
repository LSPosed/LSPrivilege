package org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack

import androidx.compose.runtime.Composable
import kotlinx.coroutines.flow.StateFlow
import org.lsposed.lsprivilege.plugin.api.*

@ExtensionPoint(id = "lsprivilege.attack", cardinality = ExtensionCardinality.MULTIPLE)
interface AttackDefinition<T, R> {
    val id: String

    @get:Composable
    val name: String

    @get:Composable
    val description: String

    /** Plugin-reported configuration status; never execution admission. */
    val status: StateFlow<AttackStatus>

    /** Read once on the UI thread when the Host accepts this run. */
    val executeParam: T

    @Composable
    fun ConfigurationContent() {
    }

    @Composable
    fun Content() {
    }

    suspend fun execute(param: T, scripts: AttackScripts): R
}
