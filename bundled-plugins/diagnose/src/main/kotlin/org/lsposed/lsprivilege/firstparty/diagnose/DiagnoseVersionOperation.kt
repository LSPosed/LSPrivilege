package org.lsposed.lsprivilege.firstparty.diagnose

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation

@Operation(id = "diagnose.version", domains = [ExecutionDomain.APP_UID])
class DiagnoseVersionOperation {
    private val calls = AtomicInteger()

    suspend fun snapshot(): String {
        delay(1)
        return "${DiagnoseLateVersion.read()}:${calls.incrementAndGet()}"
    }
}
