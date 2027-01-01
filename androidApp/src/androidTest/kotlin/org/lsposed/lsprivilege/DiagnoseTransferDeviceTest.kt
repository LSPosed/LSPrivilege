package org.lsposed.lsprivilege

import android.content.ContextWrapper
import android.os.Process
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.onEach
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.data.plugin.AndroidPluginHostBootstrap
import org.lsposed.lsprivilege.data.runhost.client.AndroidPluginRunLauncher
import org.lsposed.lsprivilege.data.runhost.client.AppUidRunHostBinding
import org.lsposed.lsprivilege.data.runhost.client.AppUidRunSessionOwner
import org.lsposed.lsprivilege.data.runhost.client.AppUidRunSessionOwnerFactory
import org.lsposed.lsprivilege.data.runhost.client.RunHostLoggingClientOwner
import org.lsposed.lsprivilege.data.runhost.client.bindAndroidRunHost
import org.lsposed.lsprivilege.logging.rpc.PluginRunRemoteCommand
import org.lsposed.lsprivilege.logging.rpc.PluginRunRemoteEvent
import org.lsposed.lsprivilege.plugin.api.Container
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.host.distribution.*

@RunWith(AndroidJUnit4::class)
class DiagnoseTransferDeviceTest {
    @Test
    fun thirdPartyThreadReturnsClassAndObjectToOriginalReceivers() = runBlocking<Unit> {
        Fixture().use { fixture ->
            val probe = fixture.probe("thread")
            fixture.instance.javaClass.getMethod("resetTransferObject").invoke(fixture.instance)
            val result = withTimeout(60_000) { fixture.executeThread(fixture.container(ExecutionDomain.APP_UID), probe, false) }
            assertNotEquals(Process.myPid().toString(), result[0])
            assertEquals("thread:7:${Process.myPid()}:${System.identityHashCode(probe)}:1", result[1])
            val facts = fixture.instance.javaClass.getMethod("transferObjectFacts").invoke(fixture.instance) as List<*>
            assertEquals("${Process.myPid()}:${facts[0]}:1", result[2])
            assertEquals("diagnose-third-party-callback", result[3])
            assertEquals(1, field(probe, "Calls"))
            assertEquals(1, facts[1])
        }
    }

    @Test
    fun endedRuntimeRejectsRetainedWorkerReceiver() = runBlocking<Unit> {
        Fixture().use { fixture ->
            val probe = fixture.probe("ended")
            var observed: List<String>? = null
            val container = fixture.container(ExecutionDomain.APP_UID) {
                fixture.endedSignal.writeText("terminal observed")
                withTimeout(60_000) {
                    while (true) {
                        val report = fixture.endedReport.takeIf(File::isFile)?.readLines()
                        if (report?.lastOrNull() == "complete") { observed = report; break }
                        delay(5)
                    }
                }
            }
            try {
                val workerPid = withTimeout(60_000) { fixture.executeAfterEnd(container, probe) }
                assertNotEquals(Process.myPid(), workerPid)
                assertEquals(listOf(workerPid.toString(),
                    "org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure", "ContainerCallbackEnded", "0", "complete"), observed)
                assertEquals(0, field(probe, "Calls"))
            } finally {
                fixture.endedSignal.writeText("release retained thread")
            }
        }
    }

    @Test
    fun overlappingThreadCallbacksKeepExactClassAndObjectOrigins() = runBlocking<Unit> {
        Fixture().use { firstFixture -> Fixture().use { secondFixture ->
            val firstProbe = firstFixture.probe("thread-first")
            val secondProbe = secondFixture.probe("thread-second")
            firstFixture.instance.javaClass.getMethod("resetTransferObject").invoke(firstFixture.instance)
            secondFixture.instance.javaClass.getMethod("resetTransferObject").invoke(secondFixture.instance)
            val first = async { firstFixture.executeThread(firstFixture.container(ExecutionDomain.APP_UID), firstProbe, true) }
            val second = async { secondFixture.executeThread(secondFixture.container(ExecutionDomain.SHIZUKU_SHELL), secondProbe, true) }
            try {
                awaitEntered(firstProbe)
                awaitEntered(secondProbe)
                release(secondProbe, "B")
                val secondResult = withTimeout(60_000) { second.await() }
                assertFalse("The App-UID run must still be waiting on its own receiver", first.isCompleted)
                release(firstProbe, "A")
                val firstResult = withTimeout(60_000) { first.await() }
                assertEquals("thread-first:A:${Process.myPid()}:${System.identityHashCode(firstProbe)}:1", firstResult[1])
                assertEquals("thread-second:B:${Process.myPid()}:${System.identityHashCode(secondProbe)}:1", secondResult[1])
                assertNotEquals(firstResult[0], secondResult[0])
                assertNotEquals(Process.myPid().toString(), firstResult[0])
                assertNotEquals(Process.myPid().toString(), secondResult[0])
                val firstFacts = firstFixture.instance.javaClass.getMethod("transferObjectFacts").invoke(firstFixture.instance) as List<*>
                val secondFacts = secondFixture.instance.javaClass.getMethod("transferObjectFacts").invoke(secondFixture.instance) as List<*>
                assertNotSame(firstProbe.javaClass, secondProbe.javaClass)
                assertEquals("${Process.myPid()}:${firstFacts[0]}:1", firstResult[2])
                assertEquals("${Process.myPid()}:${secondFacts[0]}:1", secondResult[2])
                assertEquals(1, firstFacts[1])
                assertEquals(1, secondFacts[1])
                assertEquals(1, field(firstProbe, "Calls"))
                assertEquals(1, field(secondProbe, "Calls"))
            } finally { first.cancelAndJoin(); second.cancelAndJoin() }
        } }
    }

    @Test
    fun classAndObjectReturnToOriginalReceiversAcrossSuspendRecovery() = runBlocking<Unit> {
        Fixture().use { fixture ->
            val probe = fixture.probe("normal")
            fixture.instance.javaClass.getMethod("resetTransferObject").invoke(fixture.instance)
            val result = withTimeout(60_000) { fixture.execute(fixture.container(ExecutionDomain.APP_UID), probe, false) }
            assertNotEquals(Process.myPid().toString(), result[0])
            assertEquals("normal:7:${Process.myPid()}:${System.identityHashCode(probe)}:1", result[1])
            assertEquals(7, field(probe, "Last"))
            assertEquals(1, field(probe, "Calls"))
            val facts = fixture.instance.javaClass.getMethod("transferObjectFacts").invoke(fixture.instance) as List<*>
            assertEquals("${Process.myPid()}:${facts[0]}:1", result[2])
            assertEquals(1, facts[1])
        }
    }

    @Test
    fun cancellingAnEnteredInteractionRunsTheOriginalFinally() = runBlocking<Unit> {
        Fixture().use { fixture ->
            val probe = fixture.probe("cancel")
            val container = fixture.container(ExecutionDomain.APP_UID)
            val execution = async { fixture.execute(container, probe, true) }
            try {
                awaitEntered(probe)
                withTimeout(60_000) { execution.cancelAndJoin() }
                assertTrue(execution.isCancelled)
                assertEquals(true, field(probe, "Finished"))
                assertEquals(1, field(probe, "Calls"))
            } finally { execution.cancelAndJoin() }
        }
    }

    @Test
    fun overlappingAppAndShellRunsKeepTheirOriginalObjects() = runBlocking<Unit> {
        Fixture().use { fixture ->
            val firstProbe = fixture.probe("first")
            val secondProbe = fixture.probe("second")
            val app = fixture.container(ExecutionDomain.APP_UID)
            val shell = fixture.container(ExecutionDomain.SHIZUKU_SHELL)
            val first = async { fixture.execute(app, firstProbe, true) }
            val second = async { fixture.execute(shell, secondProbe, true) }
            try {
                awaitEntered(firstProbe)
                awaitEntered(secondProbe)
                release(secondProbe, "B")
                val secondResult = withTimeout(60_000) { second.await() }
                assertFalse("The App-UID run must still be waiting on its own receiver", first.isCompleted)
                release(firstProbe, "A")
                val firstResult = withTimeout(60_000) { first.await() }
                assertEquals("first:A:${Process.myPid()}:${System.identityHashCode(firstProbe)}:1", firstResult[1])
                assertEquals("second:B:${Process.myPid()}:${System.identityHashCode(secondProbe)}:1", secondResult[1])
                assertNotEquals(Process.myPid().toString(), firstResult[0])
                assertNotEquals(Process.myPid().toString(), secondResult[0])
                assertNotEquals(firstResult[0], secondResult[0])
                assertEquals(1, field(firstProbe, "Calls"))
                assertEquals(1, field(secondProbe, "Calls"))
                assertEquals(true, field(firstProbe, "Finished"))
                assertEquals(true, field(secondProbe, "Finished"))
            } finally { first.cancelAndJoin(); second.cancelAndJoin() }
        }
    }

    private fun field(probe: Any, name: String): Any? = probe.javaClass.getMethod("get$name").invoke(probe)
    private fun release(probe: Any, value: String) = probe.javaClass.getMethod("release", String::class.java).invoke(probe, value)
    private suspend fun awaitEntered(probe: Any) = withTimeout(60_000) {
        while (field(probe, "Entered") != true) delay(10)
    }

    private class Fixture : AutoCloseable {
        private val application = InstrumentationRegistry.getInstrumentation().targetContext
        private val directory = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-transfer-").toFile()
        private val shared = File(requireNotNull(application.getExternalFilesDir(null)), "diagnose-transfer-${java.util.UUID.randomUUID()}")
        private val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = directory.resolve("data").apply { mkdirs() }
            override fun getCodeCacheDir() = directory.resolve("code").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = shared.apply { mkdirs() }
        }
        private val launchers = arrayListOf<AndroidPluginRunLauncher>()
        val endedSignal = directory.resolve("callback-ended.signal")
        val endedReport = directory.resolve("callback-ended.result")
        private val runtime: PluginRuntimeSet
        val instance: Any

        init {
            val bootstrap = AndroidPluginHostBootstrap(context, org.lsposed.lsprivilege.plugin.host.PluginRunLauncher {
                error("Transfer preparation must not launch a worker")
            })
            bootstrap.importBundled()
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            val distribution = manager.distributionInventory().single { item ->
                item.releases.any { it.identity.artifactId == "diagnose" && it.identity.version == "1.0.0" } &&
                    item.releases.none { it.identity.artifactId == "diagnose-plan-provider" }
            }
            val installation = InstalledFeatureIdentity(distribution.archiveSha256,
                distribution.releases.single { it.identity.artifactId == "diagnose" }.identity)
            val (module, declaration) = distribution.declarationCatalog.flatMap { release ->
                release.modules.flatMap { module ->
                    (module.state as? DeclarationCatalogState.Available)?.declarations.orEmpty().map { module to it }
                }
            }.single { (_, declaration) -> declaration.kind == "operation" && declaration.id == "diagnose.container" }
            val caller = StandardPublicationRef(installation, module.moduleId, module.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            manager.putStandardDomain(StandardDomainRecord("diagnose-transfer", ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val prepared = bootstrap.prepareCaller("diagnose-transfer")
            runtime = prepared.runtime
            instance = prepared.create(prepared.plan.caller.metadata.serviceType)
        }

        fun probe(token: String): Any = requireNotNull(instance.javaClass.getMethod("newTransferProbe", String::class.java).invoke(instance, token))

        fun container(domain: ExecutionDomain, afterTerminal: (suspend () -> Unit)? = null): Container {
            val launcher = if (afterTerminal == null) AndroidPluginRunLauncher(application)
            else AndroidPluginRunLauncher(application,
                AppUidRunHostBinding { bindAndroidRunHost(application) },
                AppUidRunSessionOwnerFactory { host, identity, scope, onIncomplete ->
                    val delegate = RunHostLoggingClientOwner(host, identity, scope, onIncomplete)
                    object : AppUidRunSessionOwner by delegate {
                        override fun execute(run: PreparedPluginRun, commands: Flow<PluginRunRemoteCommand>): Flow<PluginRunRemoteEvent> =
                            delegate.execute(run, commands).onEach { event ->
                                if (event is PluginRunRemoteEvent.Terminal) afterTerminal()
                            }
                    }
                })
            launchers += launcher
            return PluginRunCoordinator(directory.toPath().resolve("runs-${domain.name}"), launcher).hostContainer("en", domain)
        }

        @Suppress("UNCHECKED_CAST")
        suspend fun executeThread(container: Container, probe: Any, wait: Boolean): List<String> =
            suspendCoroutineUninterceptedOrReturn { completion ->
                try {
                    instance.javaClass.getMethod("verifyThreadTransfer", Container::class.java, Any::class.java,
                        java.lang.Boolean.TYPE, Continuation::class.java).invoke(instance, container, probe, wait, completion)
                } catch (failure: InvocationTargetException) { throw failure.targetException }
            }

        suspend fun executeAfterEnd(container: Container, probe: Any): Int =
            suspendCoroutineUninterceptedOrReturn { completion ->
                try {
                    instance.javaClass.getMethod("verifyEndedTransfer", Container::class.java, Any::class.java,
                        String::class.java, String::class.java, Continuation::class.java).invoke(instance, container, probe,
                        endedSignal.absolutePath, endedReport.absolutePath, completion)
                } catch (failure: InvocationTargetException) { throw failure.targetException }
            }

        @Suppress("UNCHECKED_CAST")
        suspend fun execute(container: Container, probe: Any, wait: Boolean): List<String> =
            suspendCoroutineUninterceptedOrReturn { completion ->
                try {
                    instance.javaClass.getMethod("verifyTransfer", Container::class.java, Any::class.java,
                        java.lang.Boolean.TYPE, Continuation::class.java).invoke(instance, container, probe, wait, completion)
                } catch (failure: InvocationTargetException) { throw failure.targetException }
            }

        override fun close() {
            launchers.forEach { it.close() }
            runtime.close()
            directory.deleteRecursively()
            shared.deleteRecursively()
        }
    }
}
