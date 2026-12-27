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
import org.lsposed.lsprivilege.data.runhost.client.AppUidPluginRunLauncher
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

    private fun verify(method: String) = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-container-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = directory.resolve("data").apply { mkdirs() }
            override fun getCodeCacheDir(): File = directory.resolve("code").apply { mkdirs() }
        }
        val launcher = AppUidPluginRunLauncher(application)
        var runtime: PluginRuntimeSet? = null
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
            val instance = prepared.create(prepared.plan.caller.metadata.serviceType)
            val container = PluginRunCoordinator(store.resolve("runs"), launcher).attackContainer(prepared.runtime)
            manager.requestFeatureUninstall(caller.installation)
            val pids = withTimeout(60_000) {
                suspendCoroutineUninterceptedOrReturn<List<Int>> { continuation ->
                    try {
                        instance.javaClass.getMethod(method, Container::class.java, Continuation::class.java)
                            .invoke(instance, container, continuation)
                    } catch (failure: InvocationTargetException) { throw failure.targetException }
                }
            }
            assertNotEquals(pids[0], pids[1])
            android.util.Log.i("DiagnoseContainer", "Function graph returned from actual worker: host=${pids[0]}, worker=${pids[1]}")
        } finally {
            runtime?.close()
            launcher.close()
            directory.deleteRecursively()
        }
    }
}
