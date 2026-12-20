package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ArtifactWriter
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExternalEffectState
import org.lsposed.lsprivilege.plugin.api.OperationOutcome
import org.lsposed.lsprivilege.plugin.api.OperationValue
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import java.util.jar.JarEntry
import java.util.jar.JarFile
import java.util.jar.JarOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AttackRuntimeHostTest {
    @Test
    fun `Extension constructor rollback preserves primary and attributes context close`() = runBlocking {
        withFixtureAttackHost("extension-constructor-rollback") { runtime, installed, host, activation ->
            setFixtureFlag(
                runtime,
                installed,
                "dev.lsprivilege.hostfixture.HostFixtureAttackUiProfile",
                "failNextConstructionWithContextClose",
            )

            val primary = assertFailsWith<org.lsposed.lsprivilege.plugin.api.PluginFailure> {
                host.open(activation.attack)
            }

            assertEquals(org.lsposed.lsprivilege.plugin.api.PluginFailurePhase.CONSTRUCT, primary.phase)
            assertTrue(primary.cause?.message?.contains("fixture extension construction failed") == true)
            val close = assertNotNull(primary.findCloseFailure("construct-context"))
            assertEquals(org.lsposed.lsprivilege.plugin.api.PluginFailurePhase.CLOSE, close.phase)
        }
    }

    @Test
    fun `Attack open rollback preserves primary and attributes context close`() = runBlocking {
        withFixtureAttackHost("attack-open-rollback") { runtime, installed, host, activation ->
            setFixtureFlag(
                runtime,
                installed,
                "dev.lsprivilege.hostfixture.HostFixtureAttackDefinition",
                "failNextOpenWithContextClose",
            )

            val primary = assertFailsWith<IllegalStateException> { host.open(activation.attack) }

            assertTrue(primary.message?.contains("fixture Attack open failed") == true)
            val close = assertNotNull(primary.findCloseFailure("rollback-context"))
            assertEquals(org.lsposed.lsprivilege.plugin.api.PluginFailurePhase.CLOSE, close.phase)
        }
    }

    @Test
    fun `Provider open rollback preserves primary and attributes context close`() = runBlocking {
        withFixtureAttackHost("provider-open-rollback") { runtime, installed, host, activation ->
            val handle = host.open(activation.attack)
            try {
                setFixtureFlag(
                    runtime,
                    installed,
                    "dev.lsprivilege.hostfixture.HostFixturePrimaryProviderDefinition",
                    "failNextOpenWithContextClose",
                )

                val primary = assertFailsWith<IllegalStateException> {
                    handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary")
                }

                assertTrue(primary.message?.contains("fixture Provider open failed") == true)
                val close = assertNotNull(primary.findCloseFailure("rollback-open-context"))
                assertEquals(org.lsposed.lsprivilege.plugin.api.PluginFailurePhase.CLOSE, close.phase)
            } finally {
                runCatching { handle.close() }
            }
        }
    }

    @Test
    fun `Operation constructor rollback preserves primary and attributes context close`() = runBlocking {
        withFixtureAttackHost("operation-constructor-rollback") { runtime, installed, _, activation ->
            setFixtureFlag(
                runtime,
                installed,
                "dev.lsprivilege.hostfixture.HostFixtureRunService",
                "failNextConstructionWithContextClose",
            )
            val contextsField = PluginRuntimeSet::class.java.getDeclaredField("contexts").apply { isAccessible = true }
            val contexts = contextsField.get(runtime) as PluginRuntimeContextFactory
            val domain = OperationActivationDomain(activation.attack, activation.hostDomainId)
            val registry = OperationRegistryImpl(runtime.operations, contexts, domain, activation.bindingPlan())
            val caller = activation.operationSelections.single().caller
            val operation = runtime.operations.surfaces.single { it.contractId == "attack" }.operations.single().ref
            val requestClass = runtime.modules.loader(RuntimeModuleId(installed.identity, "main"))
                .loadClass("dev.lsprivilege.hostfixture.HostFixtureRequest")
            val request = requestClass.getConstructor(String::class.java).newInstance("fixture-request")

            val primary = assertFailsWith<IllegalStateException> {
                registry.routeFor(caller, domain).invoke(operation, listOf(request))
            }

            assertTrue(primary.message?.contains("fixture Operation construction failed") == true)
            val close = assertNotNull(primary.findCloseFailure("construct-context"))
            assertEquals(org.lsposed.lsprivilege.plugin.api.PluginFailurePhase.CLOSE, close.phase)
            registry.close()
        }
    }

    @Test
    fun `Attack close failure is attributed without rewriting the delivered outcome`() = runBlocking {
        val root = createTempDirectory("attack-close-failure")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(packageArchive(root.resolve("fixture.glplugin.zip")))
        val installedUi = manager.installExternalSelected(packageUiArchive(root.resolve("fixture-ui.glplugin.zip")))
        val runtime = assertNotNull(
            manager.buildRuntime(
                JvmModuleClassLoaderFactory(),
                PluginRuntimeEnvironment(
                    locale = MutableStateFlow("en-CA"),
                    loggerProvider = org.apache.logging.log4j.LogManager::getLogger,
                ),
            ).runtime,
        )
        val data = runtime.openDataRuntime(object : PluginDataIo {
            override suspend fun openImport(request: PluginDataImportRequest) = null
            override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
        })
        val coordinator = runtime.runCoordinator(
            data,
            root.resolve("runs"),
            PluginRunLauncher(runtime.localRunLauncher(root.resolve("runs"))::start),
        )
        val initial = runtime.openAttackHost(
            data,
            coordinator,
            "close-failure-host",
            ExecutionDomain.APP_UID,
            OperationBindingPlan(domainEnabledInstallations = setOf(installed.identity, installedUi.identity)),
        )
        val activation = initial.defaultActivationRecord(
            initial.entries().single().exactRef,
            "close-failure-host",
            ExecutionDomain.APP_UID,
        )
        initial.close()
        val host = runtime.openAttackHost(
            data,
            coordinator,
            activation.hostDomainId,
            activation.executionDomain,
            activation.bindingPlan(),
        )
        val handle = host.open(host.entries().single().exactRef)
        val sessionClass = runtime.modules.loader(RuntimeModuleId(installed.identity, "main"))
            .loadClass("dev.lsprivilege.hostfixture.HostFixtureAttackSession")
        val failClose = sessionClass.getField("failClose").get(null) as java.util.concurrent.atomic.AtomicBoolean
        val closeCount = sessionClass.getField("closeCount").get(null) as java.util.concurrent.atomic.AtomicInteger
        val before = closeCount.get()
        try {
            handle.selectProfile(handle.uiProfiles.first().exactRef)
            handle.execute()
            val delivered = assertIs<OperationOutcome.Completed<*>>(handle.outcome)
            failClose.set(true)

            val close = assertFailsWith<PluginRuntimeCloseException> { handle.close() }
            val failure = assertIs<org.lsposed.lsprivilege.plugin.api.PluginFailure>(close.failures.single())
            assertEquals(org.lsposed.lsprivilege.plugin.api.PluginFailurePhase.CLOSE, failure.phase)
            assertTrue(failure.subject.endsWith("/session"))
            assertTrue(handle.outcome === delivered, "close failure must not rewrite the delivered business outcome")
            assertEquals(before + 1, closeCount.get())
        } finally {
            failClose.set(false)
            runCatching { handle.close() }
            host.close()
            data.close()
            runtime.close()
        }
    }

    @Test
    fun closingAttackCancelsProviderThatWouldOtherwiseRemainSuspended() = runBlocking {
        val root = createTempDirectory("attack-provider-cancel")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(packageArchive(root.resolve("fixture.glplugin.zip")))
        val installedUi = manager.installExternalSelected(packageUiArchive(root.resolve("fixture-ui.glplugin.zip")))
        val runtimeBuild = manager.buildRuntime(
            JvmModuleClassLoaderFactory(),
            PluginRuntimeEnvironment(
                locale = MutableStateFlow("en-CA"),
                loggerProvider = org.apache.logging.log4j.LogManager::getLogger,
            ),
        )
        val runtime = assertNotNull(runtimeBuild.runtime, runtimeBuild.minimalHostReason)
        val data = runtime.openDataRuntime(object : PluginDataIo {
            override suspend fun openImport(request: PluginDataImportRequest) = null
            override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
        })
        val coordinator = runtime.runCoordinator(
            data,
            root.resolve("runs"),
            PluginRunLauncher(runtime.localRunLauncher(root.resolve("runs"))::start),
        )
        val discoveryHost = runtime.openAttackHost(
            data,
            coordinator,
            "provider-cancel-host",
            ExecutionDomain.APP_UID,
            OperationBindingPlan(domainEnabledInstallations = setOf(installed.identity, installedUi.identity)),
        )
        val activation = discoveryHost.defaultActivationRecord(
            discoveryHost.entries().single().exactRef,
            "provider-cancel-host",
            ExecutionDomain.APP_UID,
        )
        discoveryHost.close()
        val host = runtime.openAttackHost(
            data,
            coordinator,
            "provider-cancel-host",
            ExecutionDomain.APP_UID,
            activation.bindingPlan(),
        )
        val handle = host.open(host.entries().single().exactRef)
        val providerClass = runtime.modules.loader(RuntimeModuleId(installed.identity, "main"))
            .loadClass("dev.lsprivilege.hostfixture.HostFixturePrimaryProviderDefinition")
        val entered = providerClass.getField("prepareEntered").get(null) as java.util.concurrent.CountDownLatch
        val blockNextPrepare = providerClass.getField("blockNextPrepare").get(null) as java.util.concurrent.atomic.AtomicBoolean
        val session = handle.session
        blockNextPrepare.set(true)

        val preparation = async(Dispatchers.IO) {
            runCatching { handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary") }
        }
        try {
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS), "Provider did not enter its suspended prepare")
            val close = async(Dispatchers.IO) { handle.close() }
            withTimeout(5_000) { close.await() }
            assertTrue(preparation.await().isFailure, "closing should cancel the handle-owned provider task")
            val selectedResources = session.javaClass.getMethod("getSelectedResources").invoke(session) as List<*>
            assertTrue(selectedResources.isEmpty(), "cancelled preparation must not update AttackSession")
            host.close()
            data.close()
            runtime.close()
        } finally {
            preparation.cancel()
            runCatching { handle.close() }
            runCatching { host.close() }
            runCatching { discoveryHost.close() }
            runCatching { data.close() }
            runCatching { runtime.close() }
        }
    }

    @Test
    fun closingAttackWaitsForProviderCommitAndPreventsLateSessionCallback() = runBlocking {
        val root = createTempDirectory("attack-provider-close")
        val archive = packageArchive(root.resolve("fixture.glplugin.zip"))
        val uiArchive = packageUiArchive(root.resolve("fixture-ui.glplugin.zip"))
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(archive)
        val installedUi = manager.installExternalSelected(uiArchive)
        val runtimeBuild = manager.buildRuntime(
            JvmModuleClassLoaderFactory(),
            PluginRuntimeEnvironment(
                locale = MutableStateFlow("en-CA"),
                loggerProvider = org.apache.logging.log4j.LogManager::getLogger,
            ),
        )
        val runtime = assertNotNull(runtimeBuild.runtime, runtimeBuild.minimalHostReason)
        val data = runtime.openDataRuntime(object : PluginDataIo {
            override suspend fun openImport(request: PluginDataImportRequest) = null
            override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
        })
        val localLauncher = runtime.localRunLauncher(root.resolve("runs"))
        val coordinator = runtime.runCoordinator(data, root.resolve("runs"), PluginRunLauncher(localLauncher::start))
        val initialBindings = OperationBindingPlan(
            domainEnabledInstallations = setOf(installed.identity, installedUi.identity),
        )
        val discoveryHost = runtime.openAttackHost(
            data,
            coordinator,
            "provider-close-host",
            ExecutionDomain.APP_UID,
            initialBindings,
        )
        val activation = discoveryHost.defaultActivationRecord(
            discoveryHost.entries().single().exactRef,
            "provider-close-host",
            ExecutionDomain.APP_UID,
        )
        discoveryHost.close()
        val host = runtime.openAttackHost(
            data,
            coordinator,
            "provider-close-host",
            ExecutionDomain.APP_UID,
            activation.bindingPlan(),
        )
        val handle = host.open(host.entries().single().exactRef)
        val providerClass = runtime.modules.loader(RuntimeModuleId(installed.identity, "main"))
            .loadClass("dev.lsprivilege.hostfixture.HostFixturePrimaryProviderDefinition")
        val entered = providerClass.getField("encodeEntered").get(null) as java.util.concurrent.CountDownLatch
        val release = providerClass.getField("releaseEncode").get(null) as java.util.concurrent.CountDownLatch
        val blockNextEncode = providerClass.getField("blockNextEncode").get(null) as java.util.concurrent.atomic.AtomicBoolean
        val session = handle.session
        blockNextEncode.set(true)

        var preparation: kotlinx.coroutines.Deferred<Result<Unit>>? = null
        var closing: kotlinx.coroutines.Deferred<Unit>? = null
        try {
            preparation = async(Dispatchers.IO) {
                runCatching { handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary") }
            }
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS), "provider commit codec did not pause")
            val closedField = handle.javaClass.getDeclaredField("closed").apply { isAccessible = true }
            val lifecycleLock = handle.javaClass.getDeclaredField("lifecycleLock")
                .apply { isAccessible = true }
                .get(handle) as java.util.concurrent.locks.ReentrantLock
            closing = async(Dispatchers.IO) { handle.close() }
            withTimeout(5_000) {
                while (true) {
                    if (lifecycleLock.tryLock()) {
                        val closed = try {
                            closedField.getBoolean(handle)
                        } finally {
                            lifecycleLock.unlock()
                        }
                        if (closed) break
                    }
                    yield()
                }
            }
            assertFalse(closing.isCompleted, "close must wait while provider commit is in progress")

            release.countDown()
            val preparationResult = requireNotNull(preparation).await()
            assertIs<IllegalStateException>(preparationResult.exceptionOrNull())
            requireNotNull(closing).await()
            val selectedResources = session.javaClass.getMethod("getSelectedResources").invoke(session) as List<*>
            assertTrue(selectedResources.isEmpty(), "close must prevent a post-close resource callback")

            host.close()
            data.close()
            runtime.close()
        } finally {
            release.countDown()
            runCatching { preparation?.await() }
            runCatching { closing?.await() }
            runCatching { handle.close() }
            runCatching { host.close() }
            runCatching { discoveryHost.close() }
            runCatching { data.close() }
            runCatching { runtime.close() }
        }
    }

    @Test
    fun genericAttackFromInstalledPluginUsesGeneratedOperationAndFrozenAttackRootSnapshot() = runBlocking {
        val root = createTempDirectory("generic-attack-runtime-host")
        val archive = packageArchive(root.resolve("fixture.glplugin.zip"))
        val uiArchive = packageUiArchive(root.resolve("fixture-ui.glplugin.zip"))
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(archive)
        val installedUi = manager.installExternalSelected(uiArchive)
        val build = manager.buildRuntime(
            JvmModuleClassLoaderFactory(),
            PluginRuntimeEnvironment(
                locale = MutableStateFlow("en-CA"),
                loggerProvider = org.apache.logging.log4j.LogManager::getLogger,
            ),
        )
        val runtime = assertNotNull(build.runtime, build.minimalHostReason)
        val snapshots = mutableListOf<FrozenRunSnapshot>()
        val snapshotStarted = CompletableDeferred<Unit>()
        val allowRunComplete = CompletableDeferred<Unit>()
        val data = runtime.openDataRuntime(object : PluginDataIo {
            override suspend fun openImport(request: PluginDataImportRequest) = null
            override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
        })
        val coordinator = runtime.runCoordinator(data, root.resolve("runs"), PluginRunLauncher { snapshot ->
            snapshots += snapshot
            snapshotStarted.complete(Unit)
            TestPluginRunHandle(
                PluginRunTerminal(
                    snapshot.runId,
                    OperationOutcome.Completed(
                        OperationValue.StringValue("fixture-result"),
                        ExternalEffectState.NONE,
                    ),
                    emptyList(),
                    null,
                ),
            ) { allowRunComplete.await() }.also { snapshot.close() }
        })
        val identity = installed.identity
        val plugin = identity.toApiIdentity()
        val uiPlugin = installedUi.identity.toApiIdentity()
        val caller = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            plugin, "main", "lsprivilege.operationSurface", "attack",
        )
        val attackRef = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            plugin, "main", "lsprivilege.attack", "fixture-attack",
        )
        val uiRef = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            plugin, "main", "dev.lsprivilege.hostfixture.attackUiProfile", "fixture-attack",
        )
        val alternateUiRef = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            uiPlugin, "main", "dev.lsprivilege.hostfixture.attackUiProfile", "fixture-alternate",
        )
        val discoveryHost = runtime.openAttackHost(
            data,
            coordinator,
            "fixture-host",
            ExecutionDomain.APP_UID,
            OperationBindingPlan(domainEnabledInstallations = setOf(identity, installedUi.identity)),
        )
        val discoveryEntry = discoveryHost.entries().single()
        assertEquals(attackRef, discoveryEntry.exactRef)
        val activationRecord = discoveryHost.defaultActivationRecord(
            discoveryEntry.exactRef,
            "fixture-host",
            ExecutionDomain.APP_UID,
        )
        discoveryHost.close()
        val uiSelection = activationRecord.extensionSelections.single {
            it.caller == caller && it.extensionPointId == "dev.lsprivilege.hostfixture.attackUiProfile"
        }
        assertEquals(listOf(uiRef, alternateUiRef, alternateUiRef.copy(extensionId = "fixture-attack")), uiSelection.contributions)
        val bindings = activationRecord.bindingPlan()
        val host = runtime.openAttackHost(data, coordinator, "fixture-host", ExecutionDomain.APP_UID, bindings)
        try {
            val entry = host.entries().singleOrNull() ?: error(
                "no Attack entry; modules=${runtime.pluginSet.moduleOrder.map { it.runtimeId() to it.module.extensions.map { e -> e.point to e.id } }}",
            )
            assertEquals(attackRef, entry.exactRef)
            val handle = host.open(entry.exactRef)
            assertEquals(
                listOf(uiRef, alternateUiRef, alternateUiRef.copy(extensionId = "fixture-attack")),
                handle.uiProfiles.map { it.exactRef },
            )
            assertEquals(null, handle.selectedProfile)
            val session = handle.session
            handle.selectProfile(alternateUiRef)
            assertEquals("fixture-attack", handle.profile.attackId)
            assertEquals(session, handle.session, "changing UI profile must preserve the core AttackSession")
            assertFailsWith<IllegalArgumentException> {
                handle.selectProfile(org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
                    uiPlugin, "main", "dev.lsprivilege.hostfixture.attackUiProfile", "not-selected",
                ))
            }
            val primaryProviderClass = runtime.modules.loader(RuntimeModuleId(identity, "main"))
                .loadClass("dev.lsprivilege.hostfixture.HostFixturePrimaryProviderDefinition")
            val unusedProviderClass = runtime.modules.loader(RuntimeModuleId(identity, "main"))
                .loadClass("dev.lsprivilege.hostfixture.HostFixtureUnusedProviderDefinition")
            fun counter(type: Class<*>, name: String) =
                (type.getField(name).get(null) as java.util.concurrent.atomic.AtomicInteger).get()
            assertEquals(0, counter(primaryProviderClass, "constructionCount"), "opening an Attack must not construct providers")
            assertEquals(0, counter(primaryProviderClass, "openCount"))
            assertEquals(0, counter(unusedProviderClass, "constructionCount"), "an unused point must stay unconstructed")

            listOf(
                async(Dispatchers.Default) { handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary") },
                async(Dispatchers.Default) { handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary") },
            ).awaitAll()
            assertEquals(1, counter(primaryProviderClass, "constructionCount"))
            assertEquals(1, counter(primaryProviderClass, "openCount"))
            assertEquals(2, counter(primaryProviderClass, "prepareCount"))
            assertEquals(0, counter(unusedProviderClass, "constructionCount"))
            handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary")
            assertEquals(1, counter(primaryProviderClass, "constructionCount"))
            assertEquals(1, counter(primaryProviderClass, "openCount"), "the opened provider is cached per Attack handle and point")
            assertEquals(3, counter(primaryProviderClass, "prepareCount"))
            assertEquals(0, counter(unusedProviderClass, "constructionCount"), "an untouched point stays opt-in")
            assertEquals(3, (session.javaClass.getMethod("getSelectedResources").invoke(session) as List<*>).size)

            val execution = async { handle.execute() }
            snapshotStarted.await()
            assertFailsWith<IllegalStateException> { handle.selectProfile(uiRef) }
            assertFailsWith<IllegalStateException> { handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary") }
            allowRunComplete.complete(Unit)
            execution.await()

            assertEquals(null, handle.infrastructureFailure, handle.infrastructureFailure?.message)
            val outcomeBeforeProfileChange = handle.outcome
            handle.selectProfile(uiRef)
            assertEquals(session, handle.session, "completed runs may switch UI without replacing their AttackSession")
            assertEquals(outcomeBeforeProfileChange, handle.outcome)
            assertEquals(1, snapshots.size)
            val snapshot = snapshots.single()
            assertEquals(PluginRunKind.ATTACK_ROOT, snapshot.kind)
            assertEquals(caller, snapshot.caller)
            assertEquals("attack", snapshot.operation.contractId)
            assertTrue(snapshot.operation.dispatchKey.startsWith("op."))
            assertEquals(ExecutionDomain.APP_UID, snapshot.executionDomain)
            assertEquals(OperationValue.ObjectValue(mapOf("value" to OperationValue.StringValue("fixture-request"))), snapshot.request)
            assertEquals("en-CA", snapshot.locale)
            val outcome = assertIs<OperationOutcome.Completed<*>>(handle.outcome)
            assertEquals("fixture-result", outcome.value)
            val received = assertIs<OperationOutcome.Completed<*>>(
                handle.session.javaClass.getMethod("getReceived").invoke(handle.session),
            )
            assertEquals("fixture-result", received.value)

            val wrongUiRef = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
                uiPlugin, "main", "dev.lsprivilege.hostfixture.attackUiProfile", "fixture-wrong",
            )
            val wrongBindings = OperationBindingPlan(
                selections = listOf(OperationBindingSelection(caller, "attack", caller)),
                domainEnabledInstallations = setOf(identity, installedUi.identity),
                extensionSelections = listOf(
                    ExtensionBindingSelection(caller, "lsprivilege.attack", listOf(attackRef)),
                    ExtensionBindingSelection(caller, "dev.lsprivilege.hostfixture.attackUiProfile", listOf(wrongUiRef)),
                ),
            )
            val wrongHost = runtime.openAttackHost(
                data, coordinator, "wrong-ui-host", ExecutionDomain.APP_UID, wrongBindings,
            )
            try {
                assertFailsWith<IllegalArgumentException> { wrongHost.open(attackRef) }
            } finally {
                wrongHost.close()
            }

            host.close()
            handle.close()
            val prepareCountAfterClose = counter(primaryProviderClass, "prepareCount")
            assertFailsWith<IllegalStateException> { handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary") }
            assertEquals(prepareCountAfterClose, counter(primaryProviderClass, "prepareCount"))
            data.close()
            runtime.close()
            assertTrue(runCatching { handle.execute() }.isFailure)
        } finally {
            runCatching { host.close() }
            runCatching { data.close() }
            runCatching { runtime.close() }
        }
    }

    @Test
    fun activationStoreRestoresExactProviderPerDomainAndMissingSelectionDoesNotFallback() = runBlocking {
        val root = createTempDirectory("attack-activation-runtime-reopen")
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val core = manager.installExternalSelected(packageArchive(root.resolve("core.glplugin.zip")))
        val ui = manager.installExternalSelected(packageUiArchive(root.resolve("ui.glplugin.zip")))
        val providerV1 = manager.installExternalSelected(
            packageVersionedProviderArchive(root.resolve("provider-v1.glplugin.zip"), 1),
        )
        val providerV2 = manager.installExternalSelected(
            packageVersionedProviderArchive(root.resolve("provider-v2.glplugin.zip"), 2),
        )
        manager.setGloballyEnabled(providerV1.identity, true)
        manager.setGloballyEnabled(providerV2.identity, true)

        val store = PluginActivationStore(root)
        val recordA = activationRecord("activation-a", core, ui, providerV1, providerV2, providerV1)
        val recordB = activationRecord("activation-b", core, ui, providerV1, providerV2, providerV2)
        store.write(recordA)
        store.write(recordB)

        fun environment() = PluginRuntimeEnvironment(
            locale = MutableStateFlow("en-CA"),
            loggerProvider = org.apache.logging.log4j.LogManager::getLogger,
        )

        suspend fun exercise(records: List<PluginActivationRecord>, expectedVersions: List<Long>) {
            val reopenedManager = PluginManager(root, ANDROID_ARM64_HOST)
            val runtime = assertNotNull(
                reopenedManager.buildRuntime(JvmModuleClassLoaderFactory(), environment()).runtime,
            )
            reopenedManager.markReady(runtime.pluginSet)
            val data = runtime.openDataRuntime(object : PluginDataIo {
                override suspend fun openImport(request: PluginDataImportRequest) = null
                override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
            })
            val coordinator = runtime.runCoordinator(
                data,
                root.resolve("runs-${records.first().hostDomainId}"),
                PluginRunLauncher(runtime.localRunLauncher(root.resolve("runs-${records.first().hostDomainId}"))::start),
            )
            try {
                records.zip(expectedVersions).forEach { (record, expectedVersion) ->
                    val restored = PluginActivationStore(root).read(record.hostDomainId)
                    assertEquals(record, restored, "activation record must restore all exact installation refs")
                    val exactRecord = assertNotNull(restored)
                    exactRecord.requireAvailableAttack(
                        runtime.openAttackHost(
                            data,
                            coordinator,
                            exactRecord.hostDomainId,
                            exactRecord.executionDomain,
                            exactRecord.bindingPlan(),
                        ).use { candidateHost -> candidateHost.entries().map { it.exactRef } },
                    )
                    val host = runtime.openAttackHost(
                        data,
                        coordinator,
                        exactRecord.hostDomainId,
                        exactRecord.executionDomain,
                        exactRecord.bindingPlan(),
                    )
                    try {
                        val handle = host.open(exactRecord.attack)
                        val providerIdentity = if (expectedVersion == 1L) providerV1.identity else providerV2.identity
                        fun counter(identity: PluginPackageIdentity, name: String): Int {
                            val definitionClass = runtime.modules.loader(RuntimeModuleId(identity, "main"))
                                .loadClass("dev.lsprivilege.hostfixture.HostFixtureVersionedProviderDefinition")
                            val value = definitionClass.getField(name).get(null)
                            return when (value) {
                                is java.util.concurrent.atomic.AtomicInteger -> value.get()
                                else -> error("unexpected provider counter type for $name")
                            }
                        }
                        val otherIdentity = if (expectedVersion == 1L) providerV2.identity else providerV1.identity
                        val selectedBefore = listOf("constructionCount", "openCount", "prepareCount")
                            .associateWith { counter(providerIdentity, it) }
                        val otherBefore = listOf("constructionCount", "openCount", "prepareCount")
                            .associateWith { counter(otherIdentity, it) }
                        handle.prepareProvider("dev.lsprivilege.hostfixture.provider.primary")
                        val definitionClass = runtime.modules.loader(RuntimeModuleId(providerIdentity, "main"))
                            .loadClass("dev.lsprivilege.hostfixture.HostFixtureVersionedProviderDefinition")
                        val observed = definitionClass.getField("observedVersionCode").get(null) as java.util.concurrent.atomic.AtomicLong
                        assertEquals(expectedVersion, observed.get(), "the exact selected installation must provide the resource")
                        listOf("constructionCount", "openCount", "prepareCount").forEach { name ->
                            assertEquals(selectedBefore.getValue(name) + 1, counter(providerIdentity, name), "$name for selected Provider")
                            assertEquals(otherBefore.getValue(name), counter(otherIdentity, name), "$name for unselected Provider")
                        }
                        handle.close()
                    } finally {
                        host.close()
                    }
                }
            } finally {
                data.close()
                runtime.close()
            }
        }

        exercise(listOf(recordA, recordB), listOf(1L, 2L))
        // Build a fresh Host/runtime and read the persisted records again, rather than
        // only round-tripping the JSON store in isolation.
        exercise(listOf(recordA, recordB), listOf(1L, 2L))

        assertTrue(manager.requestUninstall(providerV1.identity), "inactive exact Provider installation should be removable")
        val reopenedManager = PluginManager(root, ANDROID_ARM64_HOST)
        val runtime = assertNotNull(reopenedManager.buildRuntime(JvmModuleClassLoaderFactory(), environment()).runtime)
        reopenedManager.markReady(runtime.pluginSet)
        val data = runtime.openDataRuntime(object : PluginDataIo {
            override suspend fun openImport(request: PluginDataImportRequest) = null
            override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
        })
        val coordinator = runtime.runCoordinator(
            data,
            root.resolve("runs-missing-provider"),
            PluginRunLauncher(runtime.localRunLauncher(root.resolve("runs-missing-provider"))::start),
        )
        try {
            val unchangedRecord = assertNotNull(PluginActivationStore(root).read(recordA.hostDomainId))
            assertEquals(recordA, unchangedRecord, "uninstall must not rewrite the exact activation record")
            val host = runtime.openAttackHost(
                data,
                coordinator,
                unchangedRecord.hostDomainId,
                unchangedRecord.executionDomain,
                unchangedRecord.bindingPlan(),
            )
            try {
                assertFailsWith<IllegalArgumentException> { host.open(unchangedRecord.attack) }
                val v2Class = runtime.modules.loader(RuntimeModuleId(providerV2.identity, "main"))
                    .loadClass("dev.lsprivilege.hostfixture.HostFixtureVersionedProviderDefinition")
                val v2Prepared = v2Class.getField("prepareCount").get(null) as java.util.concurrent.atomic.AtomicInteger
                assertEquals(0, v2Prepared.get(), "missing exact Provider must not fall back to the remaining version")
            } finally {
                host.close()
            }
        } finally {
            data.close()
            runtime.close()
        }
    }

    @Test
    fun attackDiscoveryLeavesZeroAndMultipleCandidatesUnselected() = runBlocking {
        suspend fun entriesFor(attackCount: Int): List<AttackRuntimeEntry> {
            val root = createTempDirectory("attack-candidates-$attackCount")
            val manager = PluginManager(root, ANDROID_ARM64_HOST)
            val installed = manager.installExternalSelected(packageArchive(root.resolve("fixture.glplugin.zip"), attackCount))
            val runtime = assertNotNull(
                manager.buildRuntime(
                    JvmModuleClassLoaderFactory(),
                    PluginRuntimeEnvironment(
                        locale = MutableStateFlow("en-CA"),
                        loggerProvider = org.apache.logging.log4j.LogManager::getLogger,
                    ),
                ).runtime,
            )
            manager.markReady(runtime.pluginSet)
            val data = runtime.openDataRuntime(object : PluginDataIo {
                override suspend fun openImport(request: PluginDataImportRequest) = null
                override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
            })
            val coordinator = runtime.runCoordinator(
                data,
                root.resolve("runs"),
                PluginRunLauncher(runtime.localRunLauncher(root.resolve("runs"))::start),
            )
            val host = runtime.openAttackHost(
                data,
                coordinator,
                "candidate-domain-$attackCount",
                ExecutionDomain.APP_UID,
                OperationBindingPlan(domainEnabledInstallations = setOf(installed.identity)),
            )
            return try {
                host.entries().also { entries ->
                    assertNull(
                        PluginActivationStore(root).read("candidate-domain-$attackCount"),
                        "discovery must not persist an implicit Attack choice",
                    )
                    if (attackCount == 1) {
                        val record = host.defaultActivationRecord(
                            entries.single().exactRef,
                            "candidate-domain-$attackCount",
                            ExecutionDomain.APP_UID,
                        )
                        assertEquals(entries.single().exactRef, record.attack)
                    }
                }
            } finally {
                host.close()
                data.close()
                runtime.close()
            }
        }

        assertTrue(entriesFor(0).isEmpty(), "zero candidates must not produce a default Attack activation")
        assertEquals(1, entriesFor(1).size, "a sole candidate can seed its own exact activation")
        val multiple = entriesFor(2)
        assertEquals(2, multiple.size)
        assertEquals(2, multiple.map { it.exactRef }.distinct().size, "multiple candidates remain explicit exact choices")
    }

    private fun activationRecord(
        domain: String,
        core: InstalledPluginPackage,
        ui: InstalledPluginPackage,
        providerV1: InstalledPluginPackage,
        providerV2: InstalledPluginPackage,
        selectedProvider: InstalledPluginPackage,
    ): PluginActivationRecord {
        val caller = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            core.identity.toApiIdentity(), "main", "lsprivilege.operationSurface", "attack",
        )
        val attack = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            core.identity.toApiIdentity(), "main", "lsprivilege.attack", "fixture-attack",
        )
        val uiRef = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            ui.identity.toApiIdentity(), "main", "dev.lsprivilege.hostfixture.attackUiProfile", "fixture-attack",
        )
        val providerRef = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(
            selectedProvider.identity.toApiIdentity(), "main", "dev.lsprivilege.hostfixture.provider.primary", "provider-${selectedProvider.identity.versionCode}",
        )
        val enabled = setOf(core.identity, ui.identity, providerV1.identity, providerV2.identity)
        return PluginActivationRecord(
            hostDomainId = domain,
            executionDomain = ExecutionDomain.APP_UID,
            domainEnabledInstallations = enabled,
            attack = attack,
            operationSelections = listOf(OperationBindingSelection(caller, "attack", caller)),
            extensionSelections = listOf(
                ExtensionBindingSelection(caller, "lsprivilege.attack", listOf(attack)),
                ExtensionBindingSelection(caller, "dev.lsprivilege.hostfixture.attackUiProfile", listOf(uiRef)),
                ExtensionBindingSelection(caller, "dev.lsprivilege.hostfixture.provider.primary", listOf(providerRef)),
            ),
        )
    }

    private suspend fun withFixtureAttackHost(
        name: String,
        block: suspend (
            PluginRuntimeSet,
            InstalledPluginPackage,
            AttackRuntimeHost,
            PluginActivationRecord,
        ) -> Unit,
    ) {
        val root = createTempDirectory(name)
        val manager = PluginManager(root, ANDROID_ARM64_HOST)
        val installed = manager.installExternalSelected(packageArchive(root.resolve("fixture.glplugin.zip")))
        val installedUi = manager.installExternalSelected(packageUiArchive(root.resolve("fixture-ui.glplugin.zip")))
        val runtime = assertNotNull(
            manager.buildRuntime(
                JvmModuleClassLoaderFactory(),
                PluginRuntimeEnvironment(
                    locale = MutableStateFlow("en-CA"),
                    loggerProvider = org.apache.logging.log4j.LogManager::getLogger,
                ),
            ).runtime,
        )
        val data = runtime.openDataRuntime(object : PluginDataIo {
            override suspend fun openImport(request: PluginDataImportRequest) = null
            override suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter? = null
        })
        val coordinator = runtime.runCoordinator(
            data,
            root.resolve("runs"),
            PluginRunLauncher(runtime.localRunLauncher(root.resolve("runs"))::start),
        )
        val discovery = runtime.openAttackHost(
            data,
            coordinator,
            name,
            ExecutionDomain.APP_UID,
            OperationBindingPlan(domainEnabledInstallations = setOf(installed.identity, installedUi.identity)),
        )
        val activation = discovery.defaultActivationRecord(
            discovery.entries().single().exactRef,
            name,
            ExecutionDomain.APP_UID,
        )
        discovery.close()
        val host = runtime.openAttackHost(
            data,
            coordinator,
            activation.hostDomainId,
            activation.executionDomain,
            activation.bindingPlan(),
        )
        try {
            block(runtime, installed, host, activation)
        } finally {
            runCatching { host.close() }
            runCatching { data.close() }
            runCatching { runtime.close() }
        }
    }

    private fun setFixtureFlag(
        runtime: PluginRuntimeSet,
        installed: InstalledPluginPackage,
        className: String,
        fieldName: String,
    ) {
        val type = runtime.modules.loader(RuntimeModuleId(installed.identity, "main")).loadClass(className)
        val flag = type.getField(fieldName).get(null) as java.util.concurrent.atomic.AtomicBoolean
        flag.set(true)
    }

    private fun Throwable.findCloseFailure(subjectFragment: String): org.lsposed.lsprivilege.plugin.api.PluginFailure? {
        val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Throwable, Boolean>())
        fun visit(error: Throwable?): org.lsposed.lsprivilege.plugin.api.PluginFailure? {
            if (error == null || !seen.add(error)) return null
            if (error is org.lsposed.lsprivilege.plugin.api.PluginFailure &&
                error.phase == org.lsposed.lsprivilege.plugin.api.PluginFailurePhase.CLOSE &&
                subjectFragment in error.subject
            ) {
                return error
            }
            error.suppressed.forEach { visit(it)?.let { found -> return found } }
            return visit(error.cause)
        }
        return visit(this)
    }

    private fun packageArchive(path: Path, attackCount: Int = 1): Path {
        require(attackCount in 0..2)
        val source = Path.of(requireNotNull(System.getProperty("lsprivilege.host.fixture.jar")))
        val codeRoot = path.resolveSibling("fixture-core.jar")
        val codeBytes = writeCoreFixtureJar(source, codeRoot)
        val operationFragment = resourceText("META-INF/lsprivilege/operations/dev.lsprivilege.hostfixture_main_attack.json")
            .trim().replaceFirst("{\"moduleId\":\"main\",", "{")
        val descriptorPath = "META-INF/lsprivilege/operation-descriptors/dev.lsprivilege.hostfixture_main_attack.json"
        val descriptorBytes = resourceBytes(descriptorPath)
        val manifest = """
            {"format":2,"apiVersion":2,
             "plugin":{"groupId":"dev.lsprivilege.hostfixture","pluginId":"dev.lsprivilege.hostfixture","versionCode":1,"versionName":"Host fixture"},
             "target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},
             "hostApi":{"major":2,"minMinor":0},
             "files":[{"path":"fixture.jar","usage":"code","sha256":"${sha256(codeBytes)}"},{"path":"$descriptorPath","usage":"module-registration","sha256":"${sha256(descriptorBytes)}"}],
             "main":{"id":"main","loading":"REQUIRED","dependencies":[],"codeRoots":["fixture.jar"],
               "extensionPoints":[
                 {"id":"lsprivilege.attack","interfaceClass":"org.lsposed.lsprivilege.plugin.api.AttackDefinition","cardinality":"MANY"},
                 {"id":"dev.lsprivilege.hostfixture.attackUiProfile","interfaceClass":"org.lsposed.lsprivilege.plugin.ui.AttackUiProfile","cardinality":"MANY"},
                 {"id":"dev.lsprivilege.hostfixture.provider.primary","interfaceClass":"org.lsposed.lsprivilege.plugin.api.ProviderDefinition","cardinality":"ONE"},
                 {"id":"dev.lsprivilege.hostfixture.provider.unused","interfaceClass":"org.lsposed.lsprivilege.plugin.api.ProviderDefinition","cardinality":"ONE"}],
               "extensions":[
                 ${if (attackCount >= 1) "{\"point\":\"lsprivilege.attack\",\"id\":\"fixture-attack\",\"implementationClass\":\"dev.lsprivilege.hostfixture.HostFixtureAttackDefinition\",\"properties\":{\"operationContractId\":\"attack\"}}," else ""}
                 ${if (attackCount >= 1) "{\"point\":\"dev.lsprivilege.hostfixture.attackUiProfile\",\"id\":\"fixture-attack\",\"implementationClass\":\"dev.lsprivilege.hostfixture.HostFixtureAttackUiProfile\",\"properties\":{}}," else ""}
                 ${if (attackCount >= 2) "{\"point\":\"lsprivilege.attack\",\"id\":\"fixture-attack-2\",\"implementationClass\":\"dev.lsprivilege.hostfixture.HostFixtureSecondAttackDefinition\",\"properties\":{\"operationContractId\":\"attack\"}}," else ""}
                 ${if (attackCount >= 2) "{\"point\":\"dev.lsprivilege.hostfixture.attackUiProfile\",\"id\":\"fixture-attack-2\",\"implementationClass\":\"dev.lsprivilege.hostfixture.HostFixtureSecondAttackUiProfile\",\"properties\":{}}," else ""}
                 {"point":"dev.lsprivilege.hostfixture.provider.primary","id":"primary-provider","implementationClass":"dev.lsprivilege.hostfixture.HostFixturePrimaryProviderDefinition","properties":{}},
                 {"point":"dev.lsprivilege.hostfixture.provider.unused","id":"unused-provider","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureUnusedProviderDefinition","properties":{}},
                 $operationFragment
               ],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent()
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry("plugin.conf")); zip.write(manifest.encodeToByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry("fixture.jar")); zip.write(codeBytes); zip.closeEntry()
            zip.putNextEntry(ZipEntry(descriptorPath)); zip.write(descriptorBytes); zip.closeEntry()
        }
        return path
    }

    private fun resourceText(name: String): String = resourceBytes(name).decodeToString()

    private fun resourceBytes(name: String): ByteArray =
        requireNotNull(Thread.currentThread().contextClassLoader.getResourceAsStream(name)) { "missing KSP resource $name" }
            .use { it.readBytes() }

    private fun packageUiArchive(path: Path): Path {
        val source = Path.of(requireNotNull(System.getProperty("lsprivilege.host.fixture.jar")))
        val uiCodePath = path.resolveSibling("fixture-ui.jar")
        val uiCode = writeAlternateUiJar(source, uiCodePath)
        val manifest = """
            {"format":2,"apiVersion":2,
             "plugin":{"groupId":"dev.lsprivilege.hostfixture","pluginId":"dev.lsprivilege.hostfixture-ui","versionCode":1,"versionName":"Host fixture UI"},
             "target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},
             "hostApi":{"major":2,"minMinor":0},
             "files":[{"path":"fixture-ui.jar","usage":"code","sha256":"${sha256(uiCode)}"}],
             "main":{"id":"main","loading":"REQUIRED",
               "dependencies":[{"groupId":"dev.lsprivilege.hostfixture","pluginId":"dev.lsprivilege.hostfixture","moduleId":"main","version":{"minVersionCode":1}}],
               "codeRoots":["fixture-ui.jar"],"extensionPoints":[],"extensions":[
                 {"point":"dev.lsprivilege.hostfixture.attackUiProfile","id":"fixture-alternate","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureAlternateAttackUiProfile","properties":{}},
                 {"point":"dev.lsprivilege.hostfixture.attackUiProfile","id":"fixture-attack","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureAlternateAttackUiProfile","properties":{}},
                 {"point":"dev.lsprivilege.hostfixture.attackUiProfile","id":"fixture-wrong","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureWrongAttackUiProfile","properties":{}}
               ],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent()
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry("plugin.conf")); zip.write(manifest.encodeToByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry("fixture-ui.jar")); zip.write(uiCode); zip.closeEntry()
        }
        return path
    }

    private fun packageVersionedProviderArchive(path: Path, versionCode: Long): Path {
        val source = Path.of(requireNotNull(System.getProperty("lsprivilege.host.fixture.jar")))
        val codePath = path.resolveSibling("versioned-provider-$versionCode.jar")
        val codeBytes = JarFile(source.toFile()).use { input ->
            JarOutputStream(Files.newOutputStream(codePath)).use { output ->
                val prefix = "dev/lsprivilege/hostfixture/HostFixtureVersionedProviderDefinition"
                input.entries().asSequence().filter { !it.isDirectory && it.name.startsWith(prefix) && it.name.endsWith(".class") }
                    .forEach { entry ->
                    output.putNextEntry(JarEntry(entry.name))
                    input.getInputStream(entry).use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
            Files.readAllBytes(codePath)
        }
        val manifest = """
            {"format":2,"apiVersion":2,
             "plugin":{"groupId":"dev.lsprivilege.hostfixture","pluginId":"versioned-provider","versionCode":$versionCode,"versionName":"Versioned Provider $versionCode"},
             "target":{"platform":"ANDROID","architecture":"ARM64","minimumPlatformVersion":31},
             "hostApi":{"major":2,"minMinor":0},
             "files":[{"path":"provider.jar","usage":"code","sha256":"${sha256(codeBytes)}"}],
             "main":{"id":"main","loading":"REQUIRED",
               "dependencies":[{"groupId":"dev.lsprivilege.hostfixture","pluginId":"dev.lsprivilege.hostfixture","moduleId":"main","version":{"minVersionCode":1,"maxVersionCode":1}}],
               "codeRoots":["provider.jar"],"extensionPoints":[],"extensions":[
                 {"point":"dev.lsprivilege.hostfixture.provider.primary","id":"provider-$versionCode","implementationClass":"dev.lsprivilege.hostfixture.HostFixtureVersionedProviderDefinition","properties":{}}
               ],"nativeLibraries":[],"resources":[],"i18n":[]},"content":[]}
        """.trimIndent()
        ZipOutputStream(Files.newOutputStream(path)).use { zip ->
            zip.putNextEntry(ZipEntry("plugin.conf")); zip.write(manifest.encodeToByteArray()); zip.closeEntry()
            zip.putNextEntry(ZipEntry("provider.jar")); zip.write(codeBytes); zip.closeEntry()
        }
        return path
    }

    private fun writeAlternateUiJar(source: Path, destination: Path): ByteArray {
        val classEntries = listOf(
            "dev/lsprivilege/hostfixture/HostFixtureAlternateAttackUiProfile.class",
            "dev/lsprivilege/hostfixture/HostFixtureWrongAttackUiProfile.class",
        )
        JarFile(source.toFile()).use { input ->
            JarOutputStream(Files.newOutputStream(destination)).use { output ->
                classEntries.forEach { name ->
                    val entry = requireNotNull(input.getJarEntry(name)) { "missing fixture class $name" }
                    output.putNextEntry(JarEntry(name))
                    input.getInputStream(entry).use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
        }
        return Files.readAllBytes(destination)
    }

    private fun writeCoreFixtureJar(source: Path, destination: Path): ByteArray {
        val excluded = setOf(
            "dev/lsprivilege/hostfixture/HostFixtureAlternateAttackUiProfile.class",
            "dev/lsprivilege/hostfixture/HostFixtureWrongAttackUiProfile.class",
        )
        JarFile(source.toFile()).use { input ->
            JarOutputStream(Files.newOutputStream(destination)).use { output ->
                input.entries().asSequence().filterNot {
                    it.isDirectory || it.name in excluded ||
                        it.name.startsWith("dev/lsprivilege/hostfixture/HostFixtureVersionedProviderDefinition")
                }.forEach { entry ->
                    output.putNextEntry(JarEntry(entry.name))
                    input.getInputStream(entry).use { it.copyTo(output) }
                    output.closeEntry()
                }
            }
        }
        return Files.readAllBytes(destination)
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }
}

private class TestPluginRunHandle(
    private val terminal: PluginRunTerminal,
    private val beforeReturn: suspend () -> Unit = {},
) : PluginRunHandle {
    override suspend fun await(): PluginRunTerminal {
        beforeReturn()
        return terminal
    }
    override fun requestStop() = Unit
    override fun close() = Unit
}
