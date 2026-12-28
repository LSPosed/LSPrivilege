package org.lsposed.lsprivilege.firstparty.diagnose

import android.os.Process
import kotlinx.coroutines.delay
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext

@Operation(id = "diagnose.versionCallable", domains = [ExecutionDomain.APP_UID])
class DiagnoseVersionCallable(private val context: PluginContext) {
    private class State(val label: String) {
        var self: State? = null
    }

    fun capture(): suspend () -> List<String> {
        val capturedContext = context
        val state = State("ordinary-private-state").apply { self = this }
        val alias = state
        return {
            delay(1)
            check(state === alias && state.self === state)
            // Resolve only when the worker executes, after the Host has withdrawn both versions.
            val version = requireNotNull(state.javaClass.classLoader.getResourceAsStream("diagnose-version.txt"))
                .bufferedReader().use { it.readText().trim() }
            listOf(version, capturedContext.module.artifact.toString(),
                capturedContext.module.contentSha256, Process.myPid().toString(), state.label)
        }
    }
}
