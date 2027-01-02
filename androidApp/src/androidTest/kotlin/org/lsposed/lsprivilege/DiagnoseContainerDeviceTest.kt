package org.lsposed.lsprivilege

import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ExportWriteResult
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ExportSink
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.FrozenExportSource
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ResourceExportView
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.data.plugin.AndroidPluginHostBootstrap
import org.lsposed.lsprivilege.data.plugin.androidPluginHostCompatibility
import org.lsposed.lsprivilege.data.runhost.client.*
import org.lsposed.lsprivilege.plugin.api.Container
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.Exporter
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.host.distribution.*

@RunWith(AndroidJUnit4::class)
class DiagnoseContainerDeviceTest {

    private fun installation(distribution: InstalledPluginDistribution, artifactId: String) =
        InstalledFeatureIdentity( distribution.releases.single { it.identity.id == artifactId }.identity)
    private fun publication(distribution: InstalledPluginDistribution, artifactId: String, kind: String, id: String, implementationId: String? = null): StandardPublicationRef {
        val (release, bundle, declaration) = distribution.declarationCatalog.flatMap { release ->
            release.modules.flatMap { bundle ->
                (bundle.state as DeclarationCatalogState.Available).declarations.map { Triple(release, bundle, it) }
            }
        }.single { (release, _, declaration) -> release.release.id == artifactId && declaration.kind == kind &&
            (if (kind == "contribution") declaration.contract?.id == id else declaration.id == id) &&
            (implementationId == null || declaration.id == implementationId) }
        return StandardPublicationRef(installation(distribution, artifactId), bundle.moduleId,
            declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
    }

    private suspend fun createPlan(definition: Any): Unit = suspendCoroutineUninterceptedOrReturn { continuation ->
        try { definition.javaClass.getMethod("createPlan", Continuation::class.java).invoke(definition, continuation) }
        catch (failure: InvocationTargetException) { throw failure.targetException }
    }

    @Test
    fun attackDefinitionTransfersOriginalUiStateAndRespectsExecutionAdmission() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-attack-session-").toRealPath().toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = directory.resolve("data").apply { mkdirs() }
            override fun getFilesDir() = directory.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = directory.resolve("cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?): File = directory.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = directory.resolve("code").apply { mkdirs() }
        }
        val launcher = AndroidPluginRunLauncher(application)
        var terminalReady = kotlinx.coroutines.CompletableDeferred<Unit>()
        var deliverTerminal = kotlinx.coroutines.CompletableDeferred<Unit>()
        var starts = 0
        val gatedLauncher = PluginRunLauncher { snapshot ->
            starts++
            val actual = launcher.start(snapshot)
            object : PluginRunHandle by actual {
                override suspend fun await(): PluginRunTerminal {
                    val terminal = actual.await()
                    // Hold delivery of the real worker terminal while checking Host admission.
                    terminalReady.complete(Unit)
                    deliverTerminal.await()
                    return terminal
                }
            }
        }
        try {
            val bootstrap = AndroidPluginHostBootstrap(context, gatedLauncher)
            bootstrap.importBundled()
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            val inventory = manager.distributionInventory()
            val callerDistribution = inventory.single { distribution -> distribution.releases.any {
                it.identity.id == "diagnose"
            } && distribution.releases.none { it.identity.id == "diagnose-plan-provider" } }
            val providerDistribution = inventory.single { distribution -> distribution.releases.any {
                it.identity.id == "diagnose-plan-provider"
            } }
            val attack = publication(callerDistribution, "diagnose", "contribution", "lsprivilege.attack",
                "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition")
            val operation = publication(callerDistribution, "diagnose", "operation", "diagnose.run.v1")
            val provider = publication(providerDistribution, "diagnose-plan-provider", "contribution", "diagnose.planProviders")
            val visible = setOf(installation(callerDistribution, "diagnose"), installation(providerDistribution, "diagnose-plan-provider"))
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            val domain = "diagnose-attack-session"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, visible, attack,
                selections = listOf(
                    StandardCallerSelection(attack.installation, "operation", "diagnose.run.v1", operation),
                    StandardCallerSelection(attack.installation, "extension-point", "diagnose.planProviders", provider),
                )), 0)
            val captured = bootstrap.prepareCaller(domain)
            captured.runtime.use { runtime ->
                runtime.openDataRuntime(org.lsposed.lsprivilege.data.plugin.AndroidPluginDocumentIo(context.contentResolver)).use { data ->
                    runtime.openAttackHost(data, runtime.runCoordinator(data, directory.toPath().resolve("runs"), gatedLauncher),
                        domain, ExecutionDomain.APP_UID).use { host ->
                        val handle = host.open(captured.plan.caller.exactReference)
                        try {
                            val definition = handle.definition
                            createPlan(handle.definition)
                            val execution = async { handle.execute() }
                            try {
                                withTimeout(60_000) { terminalReady.await() }
                                org.junit.Assert.assertTrue(runCatching { handle.execute() }
                                    .exceptionOrNull() is IllegalStateException)
                                deliverTerminal.complete(Unit)
                                withTimeout(10_000) { execution.await() }
                            } finally {
                                deliverTerminal.complete(Unit)
                                execution.cancel()
                                execution.join()
                            }
                            handle.infrastructureFailure?.let { throw it }
                            val delivered = handle.outcome
                                ?: error("Expected the real Diagnose result: ${handle.outcome}")
                            val report = definition.javaClass.getMethod("getReport").invoke(definition) as androidx.compose.runtime.State<*>
                            org.junit.Assert.assertEquals(delivered, report.value)
                            org.junit.Assert.assertSame(definition, handle.definition)
                            org.junit.Assert.assertSame(delivered, handle.outcome)
                            org.junit.Assert.assertEquals(1, starts)
                            org.junit.Assert.assertEquals(1, definition.javaClass.getMethod("getParameterReads").invoke(definition))
                            org.junit.Assert.assertEquals("main", definition.javaClass.getMethod("getParameterThread").invoke(definition))
                            org.junit.Assert.assertEquals("main", definition.javaClass.getMethod("getCallbackThread").invoke(definition))
                            org.junit.Assert.assertEquals(android.os.Process.myPid(), definition.javaClass.getMethod("getCallbackPid").invoke(definition))
                            org.junit.Assert.assertNotEquals(android.os.Process.myPid(), definition.javaClass.getMethod("getWorkerPid").invoke(definition))
                            handle.close()
                            org.junit.Assert.assertTrue(runCatching { handle.execute() }.exceptionOrNull() is IllegalStateException)
                        } finally { handle.close() }
                        terminalReady = kotlinx.coroutines.CompletableDeferred()
                        deliverTerminal = kotlinx.coroutines.CompletableDeferred()
                        val closing = host.open(captured.plan.caller.exactReference)
                        try {
                            createPlan(closing.definition)
                            val direct = async { closing.execute() }
                            try {
                                withTimeout(60_000) { terminalReady.await() }
                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main.immediate) {
                                    val rejected = runCatching { closing.close() }.exceptionOrNull()
                                    org.junit.Assert.assertTrue(rejected is IllegalStateException)
                                    withTimeout(10_000) { closing.closeAndJoin() }
                                }
                                withTimeout(10_000) { direct.join() }
                                org.junit.Assert.assertTrue("Closing must cancel and join a direct execute call", direct.isCancelled)
                                org.junit.Assert.assertNull(closing.outcome)
                                org.junit.Assert.assertEquals(2, starts)
                            } finally {
                                deliverTerminal.complete(Unit)
                                direct.cancel()
                                direct.join()
                            }
                        } finally { closing.closeAndJoin() }
                    }
                }
            }
        } finally {
            deliverTerminal.complete(Unit)
            launcher.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun capturedFunctionAndObjectGraphExecuteInOriginalAppUidWorker() = verify("verify")

    @Test
    fun hostCallableExecutesWithoutPluginIdentityOrInputs() = verify("verifyHostOnly")

    @Test
    fun hostCallableDiscoversCapturedPluginKType() = verify("verifyHostOnlyForeignType")

    @Test
    fun boundSuspendMethodReferenceUsesFrozenPluginGraph() = verify("verifyBoundMethod")

    @Test
    fun precompiledLibraryLambdaExecutesAndReturnsWithoutSerializable() = verify("verifyPrecompiledCallable")

    @Test
    fun workerFirstLoadsBothNativeVersionsAfterWithdrawalAndClose() = verify("verifyLateNative")

    @Test
    fun independentlyCompiledCallablesKeepBothVersionsAfterWithdrawal() = verify("verifyVersionedCallables")

    @Test
    fun independentlyPreparedGraphsKeepClassesAndFrozenServices() = verify("verifyIndependentGraphs")

    @Test
    fun ordinaryFunctionValuesKeepGenericResultsAndIsolateCaptureMutations() = verify("verifyOrdinaryCallable")

    @Test
    fun inFlightCancellationFinishesWorkerCleanupBeforeReturning() = verify("verifyInFlightCancellation")

    @Test
    fun cancellingPartialArtifactUploadClosesSourceWithoutPublishing() = verify("verifyArtifactTransferCancellation")

    @Test
    fun workerDeathDuringArtifactUploadDoesNotPublishAndReleasesStore() = verify("verifyArtifactTransferDeath")

    @Test
    fun workerDeathReportsInfrastructureFailureAndReleasesRunSlot() = verify("verifyWorkerDeath")

    @Test
    fun bodyFailureKeepsTypeAndRemoteStack() = verify("verifyFailure")

    @Test
    fun resultEncodingFailureKeepsSideEffectsAndReleasesRunSlot() = verify("verifyResultEncodingFailure")

    @Test
    fun bodyFailureKeepsOriginAndFallsBackWhenItsFieldsCannotTransfer() = verify("verifyBodyFailureBoundaries")

    @Test
    fun capturedServicesKeepSharedDomainAndResourceSnapshot() = verify("verifyFrozenServices")

    @Test
    fun staticPluginEnvWithoutContextFieldsRestoresCapturedServices() = verify("verifyStaticEnvironment")

    @Test
    fun frozenPayloadsSurviveSourceCloseAndWorkerExit() = verify("verifyFrozenPayloads")

    @Test
    fun runtimeArtifactsUseCapturedHostStoreAndOutliveWorker() = verify("verifyRuntimeArtifacts")

    @Test
    fun artifactSourceReadAndCloseFailuresDoNotPublish() = verify("verifyArtifactSourceFailures")

    @Test
    fun normalTerminalStopsOutstandingArtifactObservation() = verify("verifyArtifactTerminalCleanup")

    @Test
    fun exporterContributionConsumesFrozenSourcesAcrossContainer() = verify("verifyFrozenExports")

    @Test
    fun graphsAndResourcePayloadCrossBinderParcelLimit() = verify("verifyLargeGraph")

    @Test
    fun cancelledBeforeWorkerStartTerminatesCapturedServices() = verify("verifyCapturedContext", cancelBeforeStart = true)

    @Test
    fun attackDefinitionInputFailureKeepsConfigurationAndAllowsRetry() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-attack-close-").toRealPath().toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = directory.resolve("data").apply { mkdirs() }
            override fun getFilesDir() = directory.resolve("files").apply { mkdirs() }
            override fun getCacheDir() = directory.resolve("cache").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?): File = directory.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir(): File = directory.resolve("code").apply { mkdirs() }
        }
        val launcher = AndroidPluginRunLauncher(application)
        try {
            val bootstrap = AndroidPluginHostBootstrap(context, launcher)
            bootstrap.importBundled()
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            val inventory = manager.distributionInventory()
            val callerDistribution = inventory.single { distribution -> distribution.releases.any {
                it.identity.id == "diagnose"
            } && distribution.releases.none { it.identity.id == "diagnose-plan-provider" } }
            val providerDistribution = inventory.single { distribution -> distribution.releases.any {
                it.identity.id == "diagnose-plan-provider"
            } }
            val attack = publication(callerDistribution, "diagnose", "contribution", "lsprivilege.attack",
                "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition")
            val operation = publication(callerDistribution, "diagnose", "operation", "diagnose.run.v1")
            val provider = publication(providerDistribution, "diagnose-plan-provider", "contribution", "diagnose.planProviders")
            val visible = setOf(installation(callerDistribution, "diagnose"), installation(providerDistribution, "diagnose-plan-provider"))
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            manager.putStandardDomain(StandardDomainRecord("diagnose-attack-close", ExecutionDomain.APP_UID, visible, attack,
                selections = listOf(
                    StandardCallerSelection(attack.installation, "operation", "diagnose.run.v1", operation),
                    StandardCallerSelection(attack.installation, "extension-point", "diagnose.planProviders", provider),
                )), 0)
            val captured = bootstrap.prepareCaller("diagnose-attack-close")
            captured.runtime.use { runtime ->
                runtime.openDataRuntime(org.lsposed.lsprivilege.data.plugin.AndroidPluginDocumentIo(context.contentResolver)).use { data ->
                    val coordinator = runtime.runCoordinator(data, directory.toPath().resolve("runs"), launcher)
                    runtime.openAttackHost(data, coordinator, "diagnose-attack-close", ExecutionDomain.APP_UID).use { host ->
                        val handle = host.open(host.entries().single { it.id == "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition" }.exactRef)
                        try {
                            val definition = handle.definition
                            withTimeout(10_000) { handle.execute() }
                            org.junit.Assert.assertNotNull(handle.inputFailureState.value)
                            org.junit.Assert.assertEquals(org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackPhase.Idle, handle.phase.value)
                            org.junit.Assert.assertNull(handle.outcome)
                            createPlan(handle.definition)
                            withTimeout(60_000) { handle.execute() }
                            check(handle.infrastructureFailure == null) { "${handle.infrastructureFailure}" }
                            val delivered = handle.outcome
                                ?: error("Diagnose must deliver its real business result: ${handle.outcome}")
                            val report = definition.javaClass.getMethod("getReport").invoke(definition) as androidx.compose.runtime.State<*>
                            org.junit.Assert.assertEquals(delivered, report.value)
                            val reads = definition.javaClass.getMethod("getParameterReads")
                            org.junit.Assert.assertEquals(2, reads.invoke(definition))
                            org.junit.Assert.assertEquals(android.os.Process.myPid(), definition.javaClass.getMethod("getCallbackPid").invoke(definition))
                            org.junit.Assert.assertNotEquals(android.os.Process.myPid(), definition.javaClass.getMethod("getWorkerPid").invoke(definition))
                            org.junit.Assert.assertEquals("main", definition.javaClass.getMethod("getParameterThread").invoke(definition))
                            org.junit.Assert.assertEquals("main", definition.javaClass.getMethod("getCallbackThread").invoke(definition))
                            handle.close()
                            org.junit.Assert.assertSame(delivered, handle.outcome)
                            org.junit.Assert.assertEquals(delivered, report.value)
                            handle.close()
                        } finally { handle.close() }
                    }
                }
            }
        } finally {
            launcher.close()
            directory.deleteRecursively()
        }
    }

    @Test
    fun incompatibleHostApiIsRejectedBeforeCallerCreation() = verify("verify", incompatibleHostApi = true)

    @Test
    fun blockedOutputQueueCannotHoldContainerTerminal() = runBlocking<Unit> {
        val logger = org.lsposed.lsprivilege.logging.runtime.Log4jRuntime.getLogger("diagnose.blocked-output")
            as org.apache.logging.log4j.core.Logger
        val sink = logger.context.configuration.appenders.values.single { it.name.startsWith("RUN_PRIVATE_FILE_DRAIN") }
            as org.apache.logging.log4j.core.appender.AbstractAppender
        val release = java.util.concurrent.CountDownLatch(1)
        val entered = java.util.concurrent.CountDownLatch(1)
        val filter = object : org.apache.logging.log4j.core.filter.AbstractFilter() {
            override fun filter(event: org.apache.logging.log4j.core.LogEvent): org.apache.logging.log4j.core.Filter.Result {
                if (event.loggerName == "container-blocked-writer") {
                    entered.countDown()
                    release.await()
                }
                return org.apache.logging.log4j.core.Filter.Result.NEUTRAL
            }
        }
        sink.addFilter(filter)
        try {
            verify("verifyBlockedLogWriter")
            org.junit.Assert.assertEquals(0L, entered.count)
        } finally {
            release.countDown()
            sink.removeFilter(filter)
        }
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val products = org.lsposed.lsprivilege.data.logging.AndroidLogProducts.forApplication(application)
        val prefix = withTimeout(10_000) { requireNotNull(products.latestPrivatePrefix()) }
        withTimeout(10_000) {
            while (File("/proc/self/fd").listFiles().orEmpty().any {
                runCatching { Files.readSymbolicLink(it.toPath()).toString() == prefix.file.absolutePath }.getOrDefault(false)
            }) kotlinx.coroutines.delay(25)
        }
        org.junit.Assert.assertTrue(prefix.file.readText().contains("Diagnose blocked writer"))
    }

    @Test
    fun failedPrivateWriterDoesNotPoisonNextContainer() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val products = org.lsposed.lsprivilege.data.logging.AndroidLogProducts.forApplication(application)
        verify("verifyLogExport", failPrivateWriter = true)
        org.junit.Assert.assertNull(withTimeout(10_000) { products.latestPrivatePrefix() })
        verify("verifyLogExport")
        val prefix = withTimeout(10_000) { requireNotNull(products.latestPrivatePrefix()) }
        val text = prefix.file.readText()
        org.junit.Assert.assertTrue(text.contains("diagnose-export-cause"))
        org.junit.Assert.assertFalse(text.contains("RunHost logging incomplete"))
    }

    @Test
    fun completedWorkerLogExportsItsFlushedPrivateFile() = runBlocking<Unit> {
        verify("verifyLogExport")
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val products = org.lsposed.lsprivilege.data.logging.AndroidLogProducts.forApplication(application)
        val prefix = withTimeout(10_000) { requireNotNull(products.latestPrivatePrefix()) }
        val exported = File.createTempFile("diagnose-export-", ".log", application.cacheDir)
        try {
            org.lsposed.lsprivilege.data.logging.copyRunPrivatePrefix(prefix, exported)
            val text = exported.readText()
            repeat(32) { org.junit.Assert.assertTrue(text.contains("Diagnose exported record $it\n")) }
            org.junit.Assert.assertTrue(text.contains("Diagnose exported throwable"))
            org.junit.Assert.assertTrue(text.contains("diagnose-export-cause"))
            org.junit.Assert.assertEquals(prefix.byteLength, exported.length())
            val runId = prefix.file.name.removePrefix("g1-").removeSuffix(".log")
            val media = android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val columns = arrayOf(android.provider.MediaStore.MediaColumns._ID)
            val displayName = "lsprivilege-run-$runId-g1.log"
            val uri = withTimeout(10_000) {
                var found: android.net.Uri? = null
                while (found == null) {
                    application.contentResolver.query(media, columns, "_display_name LIKE ? AND is_pending=0",
                        arrayOf("$displayName%"), null)?.use { cursor ->
                        if (cursor.moveToFirst()) found = android.content.ContentUris.withAppendedId(media, cursor.getLong(0))
                    }
                    if (found == null) kotlinx.coroutines.delay(25)
                }
                requireNotNull(found)
            }
            try {
                val published = requireNotNull(application.contentResolver.openInputStream(uri)).use { it.readBytes() }
                org.junit.Assert.assertArrayEquals(exported.readBytes(), published)
            } finally { application.contentResolver.delete(uri, null, null) }
        } finally { exported.delete() }
    }

    @Test
    fun logBurstReportsLossWithoutReplacingContainerResult() {
        val since = "%.3f".format(java.util.Locale.ROOT, System.currentTimeMillis() / 1000.0)
        verify("verifyLogBurst")
        runBlocking { withTimeout(10_000) {
            org.lsposed.lsprivilege.logging.runtime.Log4jRuntime.requestOutputBarrier().await()
        } }
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val logs = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            automation.executeShellCommand("logcat -d --pid=${android.os.Process.myPid()} -T $since"),
        ).bufferedReader().use { it.readText() }
        org.junit.Assert.assertTrue("Worker log loss must reach the Host barrier", logs.contains("worker-log-loss"))
    }

    @Test
    fun shizukuSharesDirectoryAndAtomicSettingsWithApp() =
        verify("verifySharedDirectory", executionDomain = ExecutionDomain.SHIZUKU_SHELL)

    @Test
    fun shizukuExecutesFrozenPayloadsAndReturnsReadableSnapshots() =
        verify("verifyFrozenPayloads", executionDomain = ExecutionDomain.SHIZUKU_SHELL)

    @Test
    fun slowKrpcConsumerResumesWithoutDisconnect() = verifyKrpcConsumer("resume")

    @Test
    fun slowKrpcConsumerDoesNotBlockRunCancellation() = verifyKrpcConsumer("cancel")

    @Test
    fun slowKrpcConsumerDoesNotBlockLauncherClose() = verifyKrpcConsumer("close")

    @Test
    fun shizukuSlowConsumerDoesNotBlockCancellation() = verifyKrpcConsumer("cancel", ExecutionDomain.SHIZUKU_SHELL)

    @Test
    fun shizukuSlowConsumerDoesNotBlockLauncherClose() = verifyKrpcConsumer("close", ExecutionDomain.SHIZUKU_SHELL)

    @Test
    fun shizukuClientDeathReleasesWorker() = verifyKrpcConsumer("client-death", ExecutionDomain.SHIZUKU_SHELL)

    @Test
    fun shizukuWorkerDeathReleasesPausedLogConsumer() = verifyKrpcConsumer("worker-death", ExecutionDomain.SHIZUKU_SHELL)

    @Test
    fun appWorkerDeathReleasesPausedLogConsumer() = verifyKrpcConsumer("worker-death")

    private fun verifyKrpcConsumer(action: String, executionDomain: ExecutionDomain = ExecutionDomain.APP_UID) = runBlocking<Unit> {
        fun shellWorkerPids(): Set<Int> = android.os.ParcelFileDescriptor.AutoCloseInputStream(
            InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
                "pidof org.lsposed.lsprivilege:runhost-shell")
        ).bufferedReader().use { input ->
            input.readText().trim().takeIf { it.isNotEmpty() }?.split(Regex("\\s+"))?.map(String::toInt)?.toSet().orEmpty()
        }
        val shellPidsBefore = if (action == "worker-death" && executionDomain == ExecutionDomain.SHIZUKU_SHELL)
            shellWorkerPids() else emptySet()
        val paused = kotlinx.coroutines.CompletableDeferred<Unit>()
        val resume = kotlinx.coroutines.CompletableDeferred<Unit>()
        val started = kotlinx.coroutines.CompletableDeferred<Pair<PluginRunHandle, AutoCloseable>>()
        val ownerReady = kotlinx.coroutines.CompletableDeferred<RunHostLoggingClientOwner>()
        val peerReady = kotlinx.coroutines.CompletableDeferred<android.os.IBinder>()
        val received = java.util.concurrent.CopyOnWriteArrayList<String>()
        val incomplete = java.util.concurrent.CopyOnWriteArrayList<String>()
        val workerIdentity = kotlinx.coroutines.CompletableDeferred<Pair<Int, Int>>()
        val terminalObserved = kotlinx.coroutines.CompletableDeferred<Unit>()
        val factory = AppUidRunSessionOwnerFactory { host, identity, scope, onIncomplete ->
            peerReady.complete(host.asBinder())
            RunHostLoggingClientOwner(host, identity, scope, { reason ->
                incomplete.add(reason)
                onIncomplete(reason)
            }, loggingFlow = { _, client, run, replies ->
                client.connect(run, replies).onEach { item ->
                    val record = (item as? org.lsposed.lsprivilege.logging.rpc.WorkerLogItem.Record)?.value
                    if (record?.message?.startsWith("Diagnose kRPC identity ") == true) {
                        val parts = record.message.removePrefix("Diagnose kRPC identity ").split(" ")
                        workerIdentity.complete(parts[0].toInt() to parts[1].toInt())
                    }
                    if (record?.message?.startsWith("Diagnose kRPC consumer ") == true) {
                        if (received.isEmpty()) {
                            paused.complete(Unit)
                            resume.await()
                        }
                        received.add(record.message)
                    }
                }
            }).also { ownerReady.complete(it) }.let { owner ->
                object : AppUidRunSessionOwner by owner {
                    override fun execute(run: PreparedPluginRun,
                        commands: kotlinx.coroutines.flow.Flow<org.lsposed.lsprivilege.logging.rpc.PluginRunRemoteCommand>,
                    ) = owner.execute(run, commands).onEach { event ->
                        if (event is org.lsposed.lsprivilege.logging.rpc.PluginRunRemoteEvent.Terminal) {
                            terminalObserved.complete(Unit)
                        }
                    }
                }
            }
        }
        val execution = async(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                verify(if (action == "resume" || action == "client-death") "verifyKrpcSlowConsumer" else "verifyKrpcWaitingConsumer",
                    sessionOwnerFactory = factory, executionDomain = executionDomain,
                    onRunStarted = { handle, launcher -> started.complete(handle to launcher) })
            }
        }
        try {
            withTimeout(30_000L) {
                kotlinx.coroutines.selects.select<Unit> {
                    paused.onAwait { }
                    execution.onAwait { result ->
                        result.getOrThrow()
                        error("Worker returned before reaching the paused consumer")
                    }
                }
            }
            kotlinx.coroutines.delay(300L)
            check(!execution.isCompleted && received.isEmpty()) { "Paused consumer did not hold its call" }
            val (handle, launcher) = started.await()
            val (workerPid, workerUid) = workerIdentity.await()
            if (executionDomain == ExecutionDomain.SHIZUKU_SHELL) check(workerUid == 2000)
            if (action == "client-death") {
                withTimeout(5_000L) { terminalObserved.await() }
                check(!resume.isCompleted && !execution.isCompleted)
                // External adb verification checks this exact PID after the instrumentation process dies.
                android.util.Log.i("DiagnoseContainer", "Shizuku client-death ready: worker=$workerPid uid=$workerUid terminal=true drain=paused")
                android.os.Process.killProcess(android.os.Process.myPid())
                kotlinx.coroutines.awaitCancellation()
            }
            val actionStarted = android.os.SystemClock.elapsedRealtime()
            when (action) {
                "resume" -> resume.complete(Unit)
                "cancel" -> handle.requestStop()
                "close" -> launcher.close()
                "worker-death" -> {
                    check(workerPid != android.os.Process.myPid())
                    val kill = if (executionDomain == ExecutionDomain.SHIZUKU_SHELL) {
                        check(workerUid == 2000)
                        check(workerPid in shellWorkerPids())
                        "kill -9 $workerPid"
                    } else {
                        check(workerUid == android.os.Process.myUid())
                        "run-as org.lsposed.lsprivilege kill -9 $workerPid"
                    }
                    android.os.ParcelFileDescriptor.AutoCloseInputStream(
                        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(kill)
                    ).use { it.readBytes() }
                }
                else -> error("Unknown action: $action")
            }
            val result = withTimeout(25_000L) { execution.await() }
            val actionMillis = android.os.SystemClock.elapsedRealtime() - actionStarted
            if (action == "resume") {
                result.getOrThrow()
                check(received.toList() == (0 until 160).map { "Diagnose kRPC consumer $it" }) {
                    "Resumed stream lost or reordered records: ${received.size}"
                }
                check(incomplete.isEmpty()) { "Resumed transport reported failure: $incomplete" }
            } else {
                check(if (action == "cancel") result.exceptionOrNull() is kotlinx.coroutines.CancellationException
                    else result.exceptionOrNull() is RunInfrastructureFailure) { "Expected cancelled run, got $result" }
                check(!resume.isCompleted) { "Cleanup depended on releasing the slow consumer" }
                check(actionMillis < 5_000L) { "Cancellation still waited for the worker log barrier: ${actionMillis}ms" }
            }
            withTimeout(5_000L) { ownerReady.await().completion.join() }
            check(!peerReady.await().isBinderAlive) { "Worker survived completed cleanup" }
            if (action == "worker-death") {
                withTimeout(5_000L) {
                    while (File("/proc/$workerPid").exists()) kotlinx.coroutines.delay(10)
                }
                val terminal = handle.await()
                handle.requestStop()
                check(handle.await() === terminal) { "Late stop replaced the worker-death terminal" }
                check(incomplete.isNotEmpty()) { "Worker death was reported as a complete log drain" }
                if (executionDomain == ExecutionDomain.SHIZUKU_SHELL) {
                    val workspace = "/data/local/tmp/org.lsposed.lsprivilege-runhost/plugin-run/sessions/${terminal.runId}"
                    val remaining = android.os.ParcelFileDescriptor.AutoCloseInputStream(
                        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(
                            "ls -1a ${workspace.substringBeforeLast('/')}")
                    ).bufferedReader().use { it.readText() }
                    check("." in remaining.lineSequence() && ".." in remaining.lineSequence()) { "Cannot inspect shell workspaces: $remaining" }
                    check(terminal.runId !in remaining.lineSequence()) { "Dead worker retained workspace: $workspace" }
                    withTimeout(5_000L) {
                        while ((shellWorkerPids() - shellPidsBefore).isNotEmpty()) kotlinx.coroutines.delay(10)
                    }
                } else {
                    val application = InstrumentationRegistry.getInstrumentation().targetContext
                    check(!application.noBackupFilesDir.resolve("plugin-run/sessions/${terminal.runId}").exists())
                }
                android.util.Log.i("DiagnoseContainer", "Worker death verified: pid=$workerPid uid=$workerUid run=${terminal.runId} workspace=removed log=incomplete")
            }
            android.util.Log.i("DiagnoseContainer", "kRPC slow consumer $action: received=${received.size}, action=${actionMillis}ms, worker exited")
        } finally {
            resume.complete(Unit)
            if (started.isCompleted) started.await().second.close()
            execution.cancel()
        }
    }

    private fun verify(method: String, cancelBeforeStart: Boolean = false, incompatibleHostApi: Boolean = false,
        failPrivateWriter: Boolean = false, sessionOwnerFactory: AppUidRunSessionOwnerFactory? = null,
        onRunStarted: (PluginRunHandle, AutoCloseable) -> Unit = { _, _ -> },
        executionDomain: ExecutionDomain = ExecutionDomain.APP_UID,
    ) = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-container-").toFile()
        val sharedRoot = Files.createDirectory(requireNotNull(application.getExternalFilesDir(null)).toPath()
            .resolve("diagnose-shared-${java.util.UUID.randomUUID()}"))
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = directory.resolve("data").apply { mkdirs() }
            override fun getCodeCacheDir(): File = directory.resolve("code").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?): File = sharedRoot.toFile()
        }
        val actualLauncher = if (sessionOwnerFactory == null) AndroidPluginRunLauncher(application)
            else AndroidPluginRunLauncher(application, AppUidRunHostBinding { bindAndroidRunHost(application) }, sessionOwnerFactory,
                shellHostBinding = AppUidRunHostBinding { bindAndroidRunHost(application, ExecutionDomain.SHIZUKU_SHELL) })
        var rejectedLogPath: File? = null
        val launcher = object : PluginRunLauncher, AutoCloseable {
            override fun start(snapshot: FrozenRunSnapshot): PluginRunHandle {
                if (failPrivateWriter) {
                    val path = File(application.filesDir, "logs/runs/g1-${snapshot.runId}.log")
                    check(!path.exists() && path.mkdirs())
                    rejectedLogPath = path
                }
                return actualLauncher.start(snapshot).also { onRunStarted(it, actualLauncher) }
            }
            override fun close() = actualLauncher.close()
        }
        var runtime: PluginRuntimeSet? = null
        var newRuntime: PluginRuntimeSet? = null
        try {
            val bootstrap = AndroidPluginHostBootstrap(context, launcher)
            bootstrap.importBundled()
            val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
            val manager = PluginManager(store)
            if (method == "verifyVersionedCallables" || method == "verifyLateNative") {
                val archive = directory.resolve("diagnose-2.0.0-android.zip")
                InstrumentationRegistry.getInstrumentation().context.assets.open("lsprivilege-plugins/archives/0000.zip").use { input ->
                    archive.outputStream().use(input::copyTo)
                }
                manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                    PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            var callerDistribution = manager.distributionInventory().filter { distribution ->
                distribution.releases.any { it.identity.id == "diagnose" } &&
                    distribution.releases.none { it.identity.id == "diagnose-plan-provider" }
            }.minBy { distribution -> distribution.releases.single { it.identity.id == "diagnose" }.identity.versionCode }
            if (incompatibleHostApi) {
                fun rewrite(bytes: ByteArray, change: (String, ByteArray) -> ByteArray): ByteArray =
                    java.io.ByteArrayOutputStream().also { result ->
                        java.util.zip.ZipOutputStream(result).use { output ->
                            java.util.zip.ZipInputStream(bytes.inputStream()).use { input ->
                                while (true) {
                                    val entry = input.nextEntry ?: break
                                    output.putNextEntry(java.util.zip.ZipEntry(entry.name))
                                    output.write(change(entry.name, input.readBytes()))
                                    output.closeEntry()
                                }
                            }
                        }
                    }.toByteArray()
                val altered = rewrite(Files.readAllBytes(callerDistribution.directory.resolve("archive.zip"))) { name, bytes ->
                    if (!name.endsWith(".jar")) bytes else rewrite(bytes) { nested, content ->
                        if (nested != "META-INF/lsprivilege/plugin.conf") content else {
                            val description = org.json.JSONObject(content.decodeToString())
                            description.getJSONObject("hostApi").put("contract", "fixture:incompatible-api:99")
                            description.toString().encodeToByteArray()
                        }
                    }
                }
                val archive = directory.resolve("incompatible-host-api.zip").toPath()
                Files.write(archive, altered)
                callerDistribution = manager.installDistribution(PathPluginArchiveSource(archive,
                    PluginArchiveSourceFact(PluginArchiveSourceKind.LOCAL_USER)))
            }
            val callerIdentity = InstalledFeatureIdentity(
                callerDistribution.releases.single { it.identity.id == "diagnose" }.identity)
            val publications = manager.managementSnapshot().standardPlugins.flatMap { (identity, distribution) ->
                distribution.declarationCatalog.filter { it.release == identity.release }.flatMap { release -> release.modules.flatMap { bundle ->
                    (bundle.state as? DeclarationCatalogState.Available)?.declarations.orEmpty()
                        .filter { it.kind == "operation" && it.id in setOf("diagnose.container", "diagnose.versionCallable", "diagnose.independentCallable") }.map { declaration ->
                            StandardPublicationRef(InstalledFeatureIdentity( release.release),
                                bundle.moduleId, declaration.kind, declaration.id,
                                requireNotNull(declaration.publication).publicationId)
                        }
                } }
            }
            val caller = publications.single { it.declarationId == "diagnose.container" &&
                it.installation == callerIdentity }
            val callablePublications = if (method == "verifyVersionedCallables" || method == "verifyLateNative") listOf(
                publications.single { it.declarationId == "diagnose.versionCallable" && it.installation == caller.installation },
                publications.single { it.declarationId == "diagnose.versionCallable" && it.installation.release.versionCode == caller.installation.release.versionCode + 1L },
                publications.single { it.declarationId == "diagnose.independentCallable" },
            ).let { if (method == "verifyLateNative") it.take(2) else it } else if (method == "verifyOrdinaryCallable" || method == "verifyPrecompiledCallable") listOf(
                publications.single { it.declarationId == "diagnose.independentCallable" },
            ) else emptyList()
            val visible = (callablePublications.map { it.installation } + caller.installation).toSet()
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            manager.putStandardDomain(StandardDomainRecord("diagnose-container", ExecutionDomain.APP_UID,
                visible, caller), 0)
            if (incompatibleHostApi) {
                val failure = runCatching { bootstrap.prepareCaller("diagnose-container") }.exceptionOrNull()
                check(failure is IllegalArgumentException && failure.message.orEmpty().startsWith("IncompatibleHostApi:")) {
                    "Incompatible Host API must fail before caller creation: $failure"
                }
                return@runBlocking
            }
            val prepared = bootstrap.prepareCaller("diagnose-container")
            if (method == "verifySharedDirectory") {
                check(prepared.runtime.environment.settingsStorageRoot == sharedRoot.resolve("plugin-state"))
                check(requireNotNull(prepared.runtime.environment.contextRoot).startsWith(directory.toPath()))
            }
            runtime = prepared.runtime
            if (method in setOf("verifyFrozenPayloads", "verifyRuntimeArtifacts", "verifyArtifactSourceFailures",
                    "verifyArtifactTerminalCleanup", "verifyFrozenExports", "verifyInFlightCancellation", "verifyWorkerDeath",
                    "verifyArtifactTransferCancellation", "verifyArtifactTransferDeath")) prepared.runtime.openDataRuntime(
                org.lsposed.lsprivilege.data.plugin.AndroidPluginDocumentIo(context.contentResolver))
            val instance = prepared.create(prepared.plan.caller.metadata.serviceType)
            val callables = callablePublications.map { publication ->
                val route = prepared.plan.providers.single { it.publication == publication }
                val owner = prepared.runtime.create(publication, route.metadata.serviceType)
                owner.javaClass.getMethod(when (method) { "verifyOrdinaryCallable" -> "captureOrdinary"; "verifyLateNative" -> "captureNative"; "verifyPrecompiledCallable" -> "capturePrecompiled"; else -> "capture" }).invoke(owner)
            }
            var newInstance: Any? = null
            suspend fun invokeNoArgs(target: Any, name: String): Any? = suspendCoroutineUninterceptedOrReturn { continuation ->
                try { target.javaClass.getMethod(name, Continuation::class.java).invoke(target, continuation) }
                catch (failure: InvocationTargetException) { throw failure.targetException }
            }
            if (method == "verifySharedDirectory") {
                manager.putStandardDomain(StandardDomainRecord("diagnose-shared-other", ExecutionDomain.APP_UID, visible, caller), 0)
                val other = bootstrap.prepareCaller("diagnose-shared-other")
                newRuntime = other.runtime
                newInstance = other.create(other.plan.caller.metadata.serviceType)
                invokeNoArgs(newInstance, "checkSharedDirectoryIsolation")
            }
            if (method == "verifyFrozenPayloads") invokeNoArgs(instance, "prepareFrozenPayloads")
            if (method == "verifyStaticEnvironment") invokeNoArgs(instance, "prepareStaticEnvironment")
            if (method == "verifyFrozenServices" || method == "verifyIndependentGraphs") {
                invokeNoArgs(instance, "prepareFrozenServices")
                val nextDomain = if (method == "verifyIndependentGraphs") "diagnose-container-other" else "diagnose-container"
                if (method == "verifyIndependentGraphs") manager.putStandardDomain(
                    StandardDomainRecord(nextDomain, ExecutionDomain.APP_UID, visible, caller), 0)
                val reopened = bootstrap.prepareCaller(nextDomain)
                newRuntime = reopened.runtime
                newInstance = reopened.create(reopened.plan.caller.metadata.serviceType)
                invokeNoArgs(newInstance, if (method == "verifyIndependentGraphs") "prepareIndependentServices" else "updateSharedServices")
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
            } else if (method == "verifyHostOnly" || method == "verifyHostOnlyForeignType") PluginRunLauncher { snapshot ->
                val descriptor = snapshot.preparation.descriptor
                if (method == "verifyHostOnly") check(descriptor.graphs.isEmpty() && descriptor.inputFacts().isEmpty())
                else check(descriptor.graphs.size == 1 && descriptor.inputFacts().isNotEmpty())
                check(snapshot.invocation.graph.services.isEmpty() && snapshot.invocation.graph.types.all { it.source == "host" })
                launcher.start(snapshot)
            } else if (method == "verifyFrozenPayloads") PluginRunLauncher { snapshot ->
                runBlocking { invokeNoArgs(instance, "closeCapturedPayloads") }
                launcher.start(snapshot)
            } else if (method == "verifyFrozenServices") PluginRunLauncher { snapshot ->
                runBlocking { invokeNoArgs(instance, "deleteCapturedResource") }
                launcher.start(snapshot)
            } else if (method == "verifyIndependentGraphs") PluginRunLauncher { snapshot ->
                check(snapshot.preparation.descriptor.graphs.size == 2)
                val types = snapshot.invocation.graph.types.filter { it.name.contains("DiagnoseContainer") }
                check(types.groupBy { it.name }.values.any { group -> group.map { it.graphId }.distinct().size == 2 })
                runBlocking { invokeNoArgs(instance, "deleteCapturedResource") }
                launcher.start(snapshot)
            } else if (method == "verifyPrecompiledCallable") PluginRunLauncher { snapshot ->
                val libraryTypes = snapshot.invocation.graph.types.filter { it.name.startsWith("org.apache.commons.lang3.function.FailableFunction") }
                check(libraryTypes.isNotEmpty() && libraryTypes.all { it.source != "host" })
                check(libraryTypes.any { it.name != "org.apache.commons.lang3.function.FailableFunction" })
                android.util.Log.i("DiagnoseContainer", "Precompiled library graph types: $libraryTypes")
                launcher.start(snapshot)
            } else if (method == "verifyVersionedCallables") PluginRunLauncher { snapshot ->
                val types = snapshot.invocation.graph.types
                val repeatedNames = types.filter { it.name.contains("DiagnoseVersionCallable") }
                    .groupBy { it.name }.values.filter { it.map { type -> type.source }.distinct().size == 2 }
                check(repeatedNames.isNotEmpty()) { "Same-name callable graph lost its exact source identities" }
                check(types.any { it.name.contains("DiagnoseIndependentCallable") && it.source != "host" })
                launcher.start(snapshot)
            } else launcher
            val coordinator = PluginRunCoordinator(store.resolve("runs"), capturedLauncher)
            val container = if (method == "verifyHostOnly" || method == "verifyHostOnlyForeignType" ||
                executionDomain == ExecutionDomain.SHIZUKU_SHELL) coordinator.hostContainer("en", executionDomain)
                else coordinator.attackContainer(prepared.runtime)
            visible.forEach { manager.requestFeatureUninstall(it) }
            if (method == "verifyLateNative") prepared.runtime.close()
            if (method == "verifyIndependentGraphs") {
                val second = requireNotNull(newInstance)
                @Suppress("UNCHECKED_CAST")
                val other = second.javaClass.getMethod("captureIndependentGraph").invoke(second) as suspend () -> List<Any>
                val services = second.javaClass.getMethod("capturedIndependentServices").invoke(second) as List<*>
                prepared.runtime.close()
                requireNotNull(newRuntime).close()
                val result = withTimeout(60_000) {
                    suspendCoroutineUninterceptedOrReturn<List<Int>> { continuation ->
                        try {
                            instance.javaClass.getMethod(method, Container::class.java, kotlin.jvm.functions.Function1::class.java, Continuation::class.java)
                                .invoke(instance, container, other, continuation)
                        } catch (failure: InvocationTargetException) { throw failure.targetException }
                    }
                }
                check(result[0] != result[1])
                @Suppress("UNCHECKED_CAST")
                val hostOnly = org.lsposed.lsprivilege.diagnose.host.DiagnoseHostCallable.captureServices(
                    services[0] as androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>,
                    services[1] as PluginStorage, services[2] as ResourceLibrary, services[3] as ResourceRef<*>)
                val serviceLauncher = PluginRunLauncher { snapshot ->
                    check(snapshot.preparation.descriptor.graphs.size == 1)
                    check(snapshot.invocation.graph.types.all { it.source == "host" })
                    runBlocking { invokeNoArgs(second, "deleteCapturedResource") }
                    launcher.start(snapshot)
                }
                val servicesResult = withTimeout(60_000) { PluginRunCoordinator(store.resolve("runs"), serviceLauncher)
                    .hostContainer("en").execute(hostOnly) }
                check(servicesResult[0] != servicesResult[1])
                android.util.Log.i("DiagnoseContainer", "Independent graphs: host=${result[0]}, worker=${result[1]}, servicesWorker=${servicesResult[1]}")
                return@runBlocking
            }
            if (method == "verifyFrozenExports") {
                withTimeout(60_000) { verifyExports(instance, prepared.runtime, launcher, store) }
                return@runBlocking
            }
            val pids = try { withTimeout(60_000) {
                suspendCoroutineUninterceptedOrReturn<List<Int>> { continuation ->
                    try {
                        if (method == "verifyHostOnly" || method == "verifyHostOnlyForeignType") {
                            val foreignType = if (method == "verifyHostOnlyForeignType")
                                instance.javaClass.getMethod("hostOnlyForeignType").invoke(instance) as kotlin.reflect.KType else null
                            val callable = org.lsposed.lsprivilege.diagnose.host.DiagnoseHostCallable.capture(foreignType)
                            instance.javaClass.getMethod("verifyHostOnly", Container::class.java, kotlin.jvm.functions.Function1::class.java, Continuation::class.java)
                                .invoke(instance, container, callable, continuation)
                        } else if (method == "verifyVersionedCallables" || method == "verifyOrdinaryCallable" || method == "verifyLateNative" || method == "verifyPrecompiledCallable") {
                            instance.javaClass.getMethod(method, Container::class.java, List::class.java, Continuation::class.java)
                                .invoke(instance, container, callables, continuation)
                        } else instance.javaClass.getMethod(method, Container::class.java, Continuation::class.java)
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
            if (method == "verifyFrozenServices") {
                invokeNoArgs(requireNotNull(newInstance), "checkSharedWorkerWrite")
            }
            if (method == "verifySharedDirectory") {
                invokeNoArgs(requireNotNull(newInstance), "checkSharedDirectoryIsolation")
                android.util.Log.i("DiagnoseContainer", "Shared directory verified: root=$sharedRoot host=${pids[0]} worker=${pids[1]} uid=${pids[2]} count=80 lock/mmap/native/rename=passed")
            }
            assertNotEquals(pids[0], pids[1])
            if (executionDomain == ExecutionDomain.SHIZUKU_SHELL) check(pids[2] == 2000) {
                "Shizuku ran with the wrong UID: ${pids[2]}"
            }
            android.util.Log.i("DiagnoseContainer", "Function graph returned from actual worker: host=${pids[0]}, worker=${pids[1]}")
            if (method == "verifyWorkerDeath") android.util.Log.i("DiagnoseContainer", "Execution after worker death: nextWorker=${pids[2]}")
        } finally {
            runCatching { check(sharedRoot.toFile().deleteRecursively()) }.onFailure {
                    android.util.Log.w("DiagnoseContainer", "Could not remove shared-directory test inputs", it)
            }
            newRuntime?.close()
            runtime?.close()
            launcher.close()
            rejectedLogPath?.let { check(it.delete()) }
            directory.deleteRecursively()
        }
    }

    private suspend fun verifyExports(instance: Any, runtime: PluginRuntimeSet, launcher: PluginRunLauncher,
        storeRoot: java.nio.file.Path) {
        val inputs = instance.javaClass.getMethod("exportInputs").invoke(instance) as List<*>
        val library = inputs[0] as HostManagedResourceLibrary
        @Suppress("UNCHECKED_CAST") val type = inputs[1] as ResourceType<Any>
        val artifacts = inputs[2] as ArtifactStore
        val bytes = "export-content|${android.os.Process.myPid()}".encodeToByteArray()
        var output = java.io.ByteArrayOutputStream()
        val io = object : PluginDataIo {
            override suspend fun openImport(request: PluginDataImportRequest): ArtifactReader? = error("No import picker in this scenario")
            override suspend fun openExport(request: PluginDataExportRequest): PluginDataExportTarget {
                output = java.io.ByteArrayOutputStream()
                return PluginDataExportTarget("diagnose-container-export", object : ArtifactWriter {
                    override fun write(buffer: ByteArray, offset: Int, length: Int) = output.write(buffer, offset, length)
                    override fun finish() = output.size().toLong()
                    override fun close() = Unit
                })
            }
        }
        val exporter = runtime.plan.providers.single { it.exactReference.extensionPointId == "lsprivilege.exporter" }.exactReference
        val coordinator = ExportCoordinator(artifacts, io, resolveExporter = { selected ->
            check(selected == exporter)
            object : Exporter {
                override suspend fun export(source: FrozenExportSource, sink: ExportSink): ExportWriteResult {
                    val container = PluginRunCoordinator(storeRoot.resolve("runs"), PluginRunLauncher { snapshot ->
                        source.close()
                        launcher.start(snapshot)
                    }).attackContainer(runtime)
                    val reply = suspendCoroutineUninterceptedOrReturn<List<Any>> { continuation ->
                        try { instance.javaClass.getMethod("verifyFrozenExport", Container::class.java,
                            FrozenExportSource::class.java, Continuation::class.java).invoke(instance, container, source, continuation) }
                        catch (failure: InvocationTargetException) { throw failure.targetException }
                    }
                    assertNotEquals(reply[0], reply[1])
                    android.util.Log.i("DiagnoseContainer", "Frozen exporter ${source.javaClass.simpleName}: host=${reply[0]}, worker=${reply[1]}")
                    val result = reply[2] as ByteArray
                    val writer = sink.writer()
                    writer.write(result, 0, result.size)
                    return ExportWriteResult.Completed(writer.finish())
                }
            }
        })
        for (view in ResourceExportView.entries) {
            val created = library.importEncodedFromHost(type, HostResourceEncodedImportRequest(bytes,
                type.defaultContract, type.defaultContract, null,
                ResourceOrigin.ExternalImport("source.txt", "text/plain", runSha256(bytes), null), ResourceDisplayMetadata()))
                as ResourceMutationResult.Committed
            val fact = coordinator.exportResource(library, created.record.ref, exporter, "resource.txt", view)
            check(fact.status == ExportStatus.COMPLETED) { fact.toString() }
            check(output.toByteArray().contentEquals("Diagnose report\n".encodeToByteArray() + bytes))
            check(library.delete(created.record.ref, created.record.ref.revision) == ResourceDeleteResult.Deleted)
        }
        val ref = (artifacts.ingest("diagnose.container.export", "Export content", "text/plain", object : ReadablePayload {
            override fun open(): ArtifactReader {
                val stream = bytes.inputStream()
                return object : ArtifactReader {
                    override val size = bytes.size.toLong()
                    override fun read(buffer: ByteArray, offset: Int, length: Int) = stream.read(buffer, offset, length)
                    override fun close() = stream.close()
                }
            }
        }) as ArtifactIngestResult.Committed).ref
        check(coordinator.exportArtifact(ref, exporter, "artifact.txt").status == ExportStatus.COMPLETED)
        check(output.toByteArray().contentEquals("Diagnose report\n".encodeToByteArray() + bytes))
        check(coordinator.exportRunResult("diagnose-run", "diagnose-result", ref, exporter, "result.txt").status == ExportStatus.COMPLETED)
        check(output.toByteArray().contentEquals("Diagnose report\n".encodeToByteArray() + bytes))
    }
}
