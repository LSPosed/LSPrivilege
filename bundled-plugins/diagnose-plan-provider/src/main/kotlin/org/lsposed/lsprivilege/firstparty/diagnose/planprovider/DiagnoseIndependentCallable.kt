package org.lsposed.lsprivilege.firstparty.diagnose.planprovider

import android.os.Process
import kotlinx.coroutines.delay
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext

@Operation(id = "diagnose.independentCallable", domains = [ExecutionDomain.APP_UID])
class DiagnoseIndependentCallable(private val context: PluginContext) {
    fun captureOrdinary(): () -> List<String> {
        val owner = context
        val values = arrayListOf("independently-compiled-ordinary")
        val alias = values
        return {
            check(values === alias)
            listOf(values.single(), owner.module.artifact.toString(),
                owner.module.contentSha256, Process.myPid().toString())
        }
    }

    fun capture(): suspend () -> List<String> {
        val owner = context
        val values = arrayListOf("independently-compiled")
        val alias = values
        return {
            delay(1)
            check(values === alias)
            listOf(values.single(), owner.module.artifact.toString(),
                owner.module.contentSha256, Process.myPid().toString())
        }
    }
}
