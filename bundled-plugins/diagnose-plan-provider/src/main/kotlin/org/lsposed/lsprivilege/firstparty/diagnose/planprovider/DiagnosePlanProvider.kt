package org.lsposed.lsprivilege.firstparty.diagnose.planprovider

import org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlanDocument
import org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlanProviderContract
import org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseCheck
import org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseCheckResult
import org.lsposed.lsprivilege.plugin.api.Contribution
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.ResourceProvider
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.ResourceProviderScope
import org.lsposed.lsprivilege.plugin.api.ResourceType

private val planType = ResourceType.of<DiagnosePlanDocument>("org.lsposed.lsprivilege.firstparty.diagnose.plan")

class DiagnosePlanProviderDefinition(
    @Suppress("unused") private val pluginContext: PluginContext,
    override val id: String,
) : DiagnosePlanProviderContract {
    override val resourceType: ResourceType<DiagnosePlanDocument> = planType

    override fun open(context: PluginContext): ResourceProvider<DiagnosePlanDocument> {
        nextOpenFailure.getAndSet(null)?.let { throw it }
        val release = context.plugin.release
        val installationKey = "${release.groupId}:${release.artifactId}:${release.version}:${release.variant}@${context.plugin.archiveSha256}"
        return DefaultDiagnosePlanProvider(release.version, installationKey)
    }

    companion object {
        @JvmField val nextOpenFailure = java.util.concurrent.atomic.AtomicReference<RuntimeException>()
    }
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

private class DefaultDiagnosePlanProvider(
    private val featureVersion: String,
    private val installationKey: String,
) : ResourceProvider<DiagnosePlanDocument>, AutoCloseable {
    init {
        constructionCount.incrementAndGet()
        constructionCountByInstallation.computeIfAbsent(installationKey) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
    }

    override suspend fun prepare(scope: ResourceProviderScope<DiagnosePlanDocument>) {
        prepareCount.incrementAndGet()
        prepareCountByInstallation.computeIfAbsent(installationKey) { java.util.concurrent.atomic.AtomicInteger() }.incrementAndGet()
        if (pausePreparation.get()) {
            preparationEntered.countDown()
            try { kotlinx.coroutines.awaitCancellation() } finally { preparationCancelled.countDown() }
        }
        val uniqueName = "Default checks [$featureVersion] ${java.util.UUID.randomUUID()}"
        scope.publish(DiagnosePlanDocument.defaultPlan().copy(displayName = uniqueName))
    }

    override fun close() { closeCount.incrementAndGet() }

    companion object {
        @JvmField val pausePreparation = java.util.concurrent.atomic.AtomicBoolean()
        @JvmField val preparationEntered = java.util.concurrent.CountDownLatch(1)
        @JvmField val preparationCancelled = java.util.concurrent.CountDownLatch(1)
        @JvmField val constructionCountByInstallation = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
        @JvmField val prepareCountByInstallation = java.util.concurrent.ConcurrentHashMap<String, java.util.concurrent.atomic.AtomicInteger>()
        @JvmField val constructionCount = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val prepareCount = java.util.concurrent.atomic.AtomicInteger()
        @JvmField val closeCount = java.util.concurrent.atomic.AtomicInteger()
    }
}
