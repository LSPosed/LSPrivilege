package org.lsposed.lsprivilege

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.data.plugin.AndroidPluginHostBootstrap
import org.lsposed.lsprivilege.data.plugin.androidPluginHostCompatibility
import org.lsposed.lsprivilege.data.runhost.client.*
import org.lsposed.lsprivilege.plugin.api.Container
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.host.distribution.*

@RunWith(AndroidJUnit4::class)
class DiagnoseContainerDeviceTest {
    @Test
    fun capturedFunctionAndObjectGraphExecuteInOriginalAppUidWorker() = verify("verify")

    @Test
    fun bodyFailureKeepsTypeAndRemoteStack() = verify("verifyFailure")

    @Test
    fun capturedServicesKeepOriginalGenerationsAndResourceSnapshot() = verify("verifyFrozenServices")

    @Test
    fun frozenPayloadsSurviveSourceCloseAndWorkerExit() = verify("verifyFrozenPayloads")

    @Test
    fun runtimeArtifactsUseCapturedHostStoreAndOutliveWorker() = verify("verifyRuntimeArtifacts")

    @Test
    fun artifactSourceReadAndCloseFailuresDoNotPublish() = verify("verifyArtifactSourceFailures")

    @Test
    fun normalTerminalStopsOutstandingArtifactObservation() = verify("verifyArtifactTerminalCleanup")

    @Test
    fun graphsAndResourcePayloadCrossBinderParcelLimit() = verify("verifyLargeGraph")

    @Test
    fun cancelledBeforeWorkerStartTerminatesCapturedServices() = verify("verifyCapturedContext", cancelBeforeStart = true)

    private fun verify(method: String, cancelBeforeStart: Boolean = false) = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-container-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = directory.resolve("data").apply { mkdirs() }
            override fun getCodeCacheDir(): File = directory.resolve("code").apply { mkdirs() }
        }
        val launcher = AppUidPluginRunLauncher(application)
        var runtime: PluginRuntimeSet? = null
        var newRuntime: PluginRuntimeSet? = null
        try {
            val bootstrap = AndroidPluginHostBootstrap(context, launcher)
            bootstrap.importBundled()
            val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
            val manager = PluginManager(store, androidPluginHostCompatibility())
            val candidates = manager.distributionInventory().flatMap { distribution ->
                distribution.declarationCatalog.flatMap { feature -> feature.bundles.flatMap { bundle ->
                    (bundle.state as? DeclarationCatalogState.Available)?.declarations.orEmpty()
                        .filter { it.kind == "operation" && it.id == "diagnose.container" }.map { declaration ->
                            StandardPublicationRef(InstalledFeatureIdentity(distribution.archiveSha256, standardId(feature.featureId)),
                                standardId(bundle.bundleId), bundle.bundle.sha256, declaration.kind, declaration.id,
                                requireNotNull(declaration.publication).publicationId)
                        }
                } }
            }
            val caller = candidates.single { it.installation.featureId == standardId(
                "org.lsposed.lsprivilege.firstparty:diagnose:osgifeature:android:1.0.0") }
            manager.setFeatureGloballyEnabled(caller.installation, true)
            manager.putStandardDomain(StandardDomainRecord("diagnose-container", ExecutionDomain.APP_UID,
                setOf(caller.installation), caller), 0)
            val prepared = bootstrap.prepareCaller("diagnose-container")
            runtime = prepared.runtime
            if (method in setOf("verifyFrozenPayloads", "verifyRuntimeArtifacts", "verifyArtifactSourceFailures",
                    "verifyArtifactTerminalCleanup")) prepared.runtime.openDataRuntime(
                org.lsposed.lsprivilege.data.plugin.AndroidPluginDocumentIo(context.contentResolver))
            val instance = prepared.create(prepared.plan.caller.metadata.serviceType)
            var newInstance: Any? = null
            suspend fun invokeNoArgs(target: Any, name: String): Any? = suspendCoroutineUninterceptedOrReturn { continuation ->
                try { target.javaClass.getMethod(name, Continuation::class.java).invoke(target, continuation) }
                catch (failure: InvocationTargetException) { throw failure.targetException }
            }
            if (method == "verifyFrozenPayloads") invokeNoArgs(instance, "prepareFrozenPayloads")
            if (method == "verifyFrozenServices") {
                val oldRoot = java.nio.file.Paths.get(invokeNoArgs(instance, "prepareFrozenServices") as String)
                Files.write(oldRoot.resolve("settings-migration-release"), byteArrayOf(1))
                check(bootstrap.migrateSettings(caller.installation, "diagnose-container", "diagnose.settings-v0-v1").status == PluginMigrationTerminalStatus.COMMITTED)
                Files.write(oldRoot.resolve("storage-migration-release"), byteArrayOf(1))
                check(bootstrap.migrateStorage(caller.installation, "diagnose-container", "diagnose.storage-v0-v1").status == PluginMigrationTerminalStatus.COMMITTED)
                val reopened = bootstrap.prepareCaller("diagnose-container")
                newRuntime = reopened.runtime
                newInstance = reopened.create(reopened.plan.caller.metadata.serviceType)
                invokeNoArgs(newInstance, "checkNewGeneration")
            }
            var cancelledPreparation: PreparedPluginRun? = null
            var workerBindingAttempted = false
            val capturedLauncher = if (cancelBeforeStart) PluginRunLauncher { snapshot ->
                val physical = snapshot.prepareForPhysicalRun().also { cancelledPreparation = it }
                AppUidPluginRunHandle(application,
                    kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Job().apply { cancel() }),
                    kotlinx.coroutines.sync.Mutex(), java.util.concurrent.atomic.AtomicReference(null),
                    AppUidRunHostBinding { workerBindingAttempted = true; error("Cancelled run must not bind a worker") },
                    AppUidRunSessionOwnerFactory { _, _, _, _ -> error("Cancelled run must not open transport") },
                    physical)
            } else if (method == "verifyFrozenPayloads") PluginRunLauncher { snapshot ->
                runBlocking { invokeNoArgs(instance, "closeCapturedPayloads") }
                launcher.start(snapshot)
            } else if (method == "verifyFrozenServices") PluginRunLauncher { snapshot ->
                runBlocking { invokeNoArgs(instance, "deleteCapturedResource") }
                launcher.start(snapshot)
            } else launcher
            val container = PluginRunCoordinator(store.resolve("runs"), capturedLauncher).attackContainer(prepared.runtime)
            manager.requestFeatureUninstall(caller.installation)
            val pids = try { withTimeout(60_000) {
                suspendCoroutineUninterceptedOrReturn<List<Int>> { continuation ->
                    try {
                        instance.javaClass.getMethod(method, Container::class.java, Continuation::class.java)
                            .invoke(instance, container, continuation)
                    } catch (failure: InvocationTargetException) { throw failure.targetException }
                }
            }
            } catch (failure: org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure) {
                if (!cancelBeforeStart) throw failure
                val physical = requireNotNull(cancelledPreparation) { "Failure occurred before the cancelled launcher" }
                check(!workerBindingAttempted)
                val inputFailure = runCatching { physical.inputs.first().payload.open().close() }.exceptionOrNull()
                check(inputFailure is IllegalStateException && inputFailure.message == "prepared plugin run is closed")
                return@runBlocking
            }
            check(!cancelBeforeStart) { "Cancelled run unexpectedly executed its body" }
            if (newInstance != null) {
                invokeNoArgs(newInstance, "checkNewGeneration")
            }
            assertNotEquals(pids[0], pids[1])
            android.util.Log.i("DiagnoseContainer", "Function graph returned from actual worker: host=${pids[0]}, worker=${pids[1]}")
        } finally {
            newRuntime?.close()
            runtime?.close()
            launcher.close()
            directory.deleteRecursively()
        }
    }
}
