package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.OperationOutcome
import org.lsposed.lsprivilege.plugin.api.ExternalEffectState
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName

@Operation(id = "diagnose.run.v1", domains = [ExecutionDomain.APP_UID])
class DiagnoseOperation(
    private val context: PluginContext,
    private val codec: DiagnosePlanCodecContract,
) {
    fun planResourceType() = planType.copy(codec = codec)
    fun resourceLibrary() = context.resourceLibrary

    suspend fun checks(): List<DiagnoseCheckResult> = context.extensions.extensions(
        ExtensionPointName("diagnose.checks", DiagnoseCheck::class.java),
    ).map { it.run(context) }

    suspend fun run(request: DiagnoseRequest): OperationOutcome<DiagnoseReport> {
        val contextChecks = DiagnoseContextServices.workerChecks(context)
        val declaredChecks = checks()
        return OperationOutcome.Completed(
            DiagnoseReport(
                label = request.label,
                planRevision = request.plan.revision,
                checks = listOf(
                    DiagnoseCheckResult("request", request.nonce.isNotBlank(), "Request transport completed"),
                    DiagnoseCheckResult("plan", request.planDocument?.checkIds?.isNotEmpty() == true,
                        request.planDocument?.displayName ?: "Plan snapshot was unavailable"),
                ) + declaredChecks + contextChecks,
            ),
            ExternalEffectState.NONE,
        )
    }
}

@Contribution
class AppUidDiagnoseCheck : DiagnoseCheck {
    override suspend fun run(context: PluginContext): DiagnoseCheckResult {
        val uid = runCatching {
            Class.forName("android.os.Process").getMethod("myUid").invoke(null) as Int
        }.getOrNull()
        return DiagnoseCheckResult(
            id = "app-uid",
            passed = uid != null && uid >= 10_000,
            detail = uid?.let { "Android process uid=$it" } ?: "Android process uid is unavailable",
        )
    }
}
