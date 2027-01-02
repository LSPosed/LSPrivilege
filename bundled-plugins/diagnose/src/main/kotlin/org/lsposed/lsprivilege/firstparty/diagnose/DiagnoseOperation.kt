package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import kotlinx.coroutines.flow.first
import java.nio.file.Files
import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName

@Operation(id = "diagnose.run.v1", domains = [ExecutionDomain.APP_UID])
class DiagnoseOperation {
    fun optionalTypeFailure(type: Class<*>): String? = runCatching {
        PluginEnv.context.operations.resolveOrNull(type)
    }.exceptionOrNull()?.message

    fun optionalBindings(): List<Boolean> {
        val missing = PluginEnv.context.operations.resolveOrNull<DiagnoseMissingOperation>()
        val present = PluginEnv.context.operations.resolveOrNull<DiagnoseVersionOperation>()
        val failed = runCatching { PluginEnv.context.operations.resolveOrNull<DiagnoseFailingOperation>() }.exceptionOrNull()
        return listOf(missing == null, present != null,
            failed?.message == "Diagnose optional constructor failure")
    }

    private var frozenHeading: ResourceSnapshot<DiagnosePlanHeading>? = null
    private var privateSource: ResourceSourceRef? = null

    suspend fun prepareResourceReads(ref: ResourceRef<*>): List<String> {
        val library = PluginEnv.context.resourceLibrary
        val host = library.read<DiagnosePlanHeading>(ref)
        check(host is ResourceReadResult.Value) { "Host subset: $host" }
        check(host.source.record?.ref == ref)
        val groupType = ResourceType.of<DiagnosePlanGroup>("diagnose.plan-group")
        val group = library.create(groupType, ResourceCreateRequest(DiagnosePlanGroup(listOf(DiagnosePlanDocument.defaultPlan()))))
        check(group is ResourceMutationResult.Committed) { "$group" }
        val grouped = library.read<DiagnosePlanGroupHeading>(group.record.ref)
        check(grouped is ResourceReadResult.Value) { "Iterable projection: $grouped" }
        check(grouped.value.rows.single().displayName == "Default checks")
        check(library.delete(group.record.ref, group.record.ref.revision) == ResourceDeleteResult.Deleted)

        Files.deleteIfExists(PluginEnv.module.storage.resolveData("reader-created.txt"))
        Files.deleteIfExists(PluginEnv.module.storage.resolveData("numeric-reader-created.txt"))
        val ambiguous = library.read<DiagnosePlanHeading>(key = null)
        check(ambiguous is ResourceReadResult.Ambiguous && ambiguous.candidates.size == 2) { "$ambiguous" }
        check(Files.notExists(PluginEnv.module.storage.resolveData("reader-created.txt")))
        check(Files.notExists(PluginEnv.module.storage.resolveData("numeric-reader-created.txt")))
        Files.write(PluginEnv.module.storage.resolveData("daily-plan-name.txt"), "original private heading".encodeToByteArray())
        val captured = library.snapshot<DiagnosePlanHeading>(key = "daily")
        check(captured is ResourceReadResult.Value) { "Private snapshot: $captured" }
        check(captured.source.record == null)
        frozenHeading = captured.value
        privateSource = captured.source
        captured.value.read().displayName = "caller mutation"
        Files.delete(PluginEnv.module.storage.resolveData("daily-plan-name.txt"))
        return listOf(host.value.displayName, captured.value.read().displayName)
    }

    suspend fun frozenResourceReads(): String {
        val missing = PluginEnv.context.resourceLibrary.read<DiagnosePlanHeading>(key = "daily", source = requireNotNull(privateSource))
        check(missing is ResourceReadResult.Missing) { "Captured source must not reselect: $missing" }
        return requireNotNull(frozenHeading).read().displayName
    }

    fun planResourceType() = planType
    suspend fun dataOnlyResource(): ResourceSnapshot<DiagnoseDataOnlyHeading> {
        val result = PluginEnv.context.resourceLibrary.snapshot<DiagnoseDataOnlyHeading>()
        check(result is ResourceReadResult.Value) { result.toString() }
        return result.value
    }

    suspend fun dataOnlyArtifact(): org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot {
        val record = PluginEnv.context.artifacts.observe("diagnose.data-only").first().single()
        check(record.owner == org.lsposed.lsprivilege.plugin.api.PluginCoordinate("org.lsposed", "org.lsposed.lsprivilege.firstparty", "diagnose-data"))
        return PluginEnv.context.artifacts.snapshot(record.ref)
    }

    fun resourceLibrary() = PluginEnv.context.resourceLibrary

    suspend fun checks(): List<DiagnoseCheckResult> = PluginEnv.context.extensions.extensions(
        ExtensionPointName("diagnose.checks", DiagnoseCheck::class.java),
    ).map { it.run(PluginEnv.context) }

    suspend fun run(request: DiagnoseRequest): DiagnoseReport {
        val contextChecks = DiagnoseContextServices.workerChecks(PluginEnv.context)
        val declaredChecks = checks()
        return DiagnoseReport(
                label = request.label,
                planRevision = request.plan.revision,
                checks = listOf(
                    DiagnoseCheckResult("request", request.nonce.isNotBlank(), "Request transport completed"),
                    DiagnoseCheckResult("plan", request.planDocument?.checkIds?.isNotEmpty() == true,
                        request.planDocument?.displayName ?: "Plan snapshot was unavailable"),
                ) + declaredChecks + contextChecks,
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
