package org.lsposed.lsprivilege.firstparty.diagnose

import java.util.concurrent.atomic.AtomicInteger
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.version.singleton", domains = [ExecutionDomain.APP_UID])
object DiagnoseVersionSingleton {
    private val calls = AtomicInteger()

    fun self(): DiagnoseVersionSingleton = this

    suspend fun snapshot(step: Int = calls.incrementAndGet()): String {
        kotlinx.coroutines.delay(1)
        return "${DiagnoseLateVersion.read()}:$step"
    }
}
