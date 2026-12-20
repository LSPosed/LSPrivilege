package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.OperationOutcome
import org.lsposed.lsprivilege.plugin.api.ExternalEffectState
import org.lsposed.lsprivilege.plugin.api.PluginContext

@Operation(id = "diagnose.run.v1", domains = [ExecutionDomain.APP_UID])
interface DiagnoseOperation {
    suspend fun run(request: DiagnoseRequest): OperationOutcome<DiagnoseReport>
}

@Contribution
class DiagnoseOperationImpl(private val context: PluginContext) : DiagnoseOperation {
    override suspend fun run(request: DiagnoseRequest): OperationOutcome<DiagnoseReport> {
        val contextChecks = DiagnoseContextServices.workerChecks(context)
        return OperationOutcome.Completed(
            DiagnoseReport(
                label = request.label,
                planRevision = request.plan.revision,
                checks = listOf(
                    DiagnoseCheckResult("app-uid", true, "Executed by the unprivileged app process"),
                    DiagnoseCheckResult("request", request.nonce.isNotBlank(), "Request transport completed"),
                    DiagnoseCheckResult("plan", request.planDocument?.checkIds?.isNotEmpty() == true,
                        request.planDocument?.displayName ?: "Plan snapshot was unavailable"),
                ) + contextChecks,
            ),
            ExternalEffectState.NONE,
        )
    }
}
