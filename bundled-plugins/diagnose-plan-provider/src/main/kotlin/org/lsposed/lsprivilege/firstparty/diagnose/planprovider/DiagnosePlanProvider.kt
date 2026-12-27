package org.lsposed.lsprivilege.firstparty.diagnose.planprovider

import org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlanDocument
import org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlanProviderContract
import org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlanCodec
import org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseCheck
import org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseCheckResult
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.ResourceProvider
import org.lsposed.lsprivilege.plugin.api.ResourceProviderScope
import org.lsposed.lsprivilege.plugin.api.ResourceType

private val planType = ResourceType.of("org.lsposed.lsprivilege.firstparty.diagnose.plan", DiagnosePlanCodec)

class DiagnosePlanProviderDefinition(
    @Suppress("unused") private val pluginContext: PluginContext,
    override val id: String,
) : DiagnosePlanProviderContract {
    override val resourceType: ResourceType<DiagnosePlanDocument> = planType

    override fun open(context: PluginContext): ResourceProvider<DiagnosePlanDocument> = DefaultDiagnosePlanProvider()
}

@Contribution
fun diagnosePlanProviderDefinition(
    pluginContext: PluginContext,
    id: String = "org.lsposed.lsprivilege.firstparty.diagnose.defaultPlan",
): DiagnosePlanProviderContract = DiagnosePlanProviderDefinition(pluginContext, id)

// The SDK must bind the annotated overload, including its optional id.
fun diagnosePlanProviderDefinition(pluginContext: PluginContext): DiagnosePlanProviderContract =
    error("The unannotated overload must not be selected by the generated factory")

@Contribution
class RuntimeDiagnoseCheck : DiagnoseCheck {
    override suspend fun run(context: PluginContext): DiagnoseCheckResult {
        val name = System.getProperty("java.vm.name").orEmpty()
        val version = System.getProperty("java.vm.version").orEmpty()
        val nativeCount = DiagnoseProviderNative.next()
        val privateJnaCount = DiagnoseProviderNative.privateJnaRead()
        return DiagnoseCheckResult(
            id = "runtime",
            passed = name.isNotBlank() && version.isNotBlank() && nativeCount > 0 && privateJnaCount > 0,
            detail = if (name.isBlank()) "Runtime identity is unavailable" else "$name $version; native=$nativeCount; private-jna=$privateJnaCount",
        )
    }
}

private class DefaultDiagnosePlanProvider : ResourceProvider<DiagnosePlanDocument> {
    override suspend fun prepare(scope: ResourceProviderScope<DiagnosePlanDocument>) {
        val uniqueName = "Default checks ${java.util.UUID.randomUUID()}"
        scope.publish(DiagnosePlanDocument.defaultPlan().copy(displayName = uniqueName))
    }
}
