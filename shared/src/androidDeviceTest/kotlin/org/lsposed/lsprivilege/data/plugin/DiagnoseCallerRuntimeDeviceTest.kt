package org.lsposed.lsprivilege.data.plugin

import android.content.Context
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ArtifactIngestResult
import org.lsposed.lsprivilege.plugin.api.ArtifactReader
import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import org.lsposed.lsprivilege.plugin.api.ResourceContractId
import org.lsposed.lsprivilege.plugin.api.ResourceExportView
import org.lsposed.lsprivilege.plugin.api.ResourceLibrary
import org.lsposed.lsprivilege.plugin.api.ResourceMutationResult
import org.lsposed.lsprivilege.plugin.api.ResourceType
import org.lsposed.lsprivilege.plugin.api.ResourceUpdateRequest
import org.lsposed.lsprivilege.plugin.api.ResourceDeleteResult
import org.lsposed.lsprivilege.plugin.api.read
import org.lsposed.lsprivilege.plugin.api.snapshot
import org.lsposed.lsprivilege.plugin.api.ResourceReadResult
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.host.distribution.*

@RunWith(AndroidJUnit4::class)
class DiagnoseCallerRuntimeDeviceTest {

    @Test
    fun resourceRecoveryRejectsMismatchedMetadataAndKeepsCommittedBytes() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-recovery-output-facts-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        var runtime: PluginRuntimeSet? = null
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-recovery-output-facts"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Data admission must stay local") })
                .prepareCaller(domain)
            runtime = captured.runtime

            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Resource migration must stay local") })
            val operation = captured.create(captured.plan.caller.metadata.serviceType)
            @Suppress("UNCHECKED_CAST")
            val type = operation.javaClass.getMethod("planResourceType").invoke(operation) as ResourceType<Any>
            val library = operation.javaClass.getMethod("resourceLibrary").invoke(operation) as ResourceLibrary
            fun value(name: String): Any = requireNotNull(type.codec).decode(
                """{"schemaRevision":1,"displayName":"$name","checkIds":["app-uid"],"notes":""}""".encodeToByteArray())
            val original = (library.create(type, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(value("before migration")))
                as ResourceMutationResult.Committed).record
            val committed = bootstrap.migrateResources(installation, "diagnose.plan-to-legacy")
            assertEquals(PluginMigrationTerminalStatus.COMMITTED, committed.status)
            val contract = ResourceContractId("${type.id}.legacy")
            val compatible = type.copy(defaultContract = contract, acceptedContracts = type.acceptedContracts + contract)
            val published = library.query(compatible).single { it.ref.id == original.ref.id }
            val ledger = context.noBackupFilesDir.resolve("plugin-runtime/plugin-state/plugin-migrations")
                .walkTopDown().filter { it.isFile && it.extension == "json" }.single()
            val committedLedger = ledger.readText()
            val exactOutput = org.json.JSONObject(committedLedger).getJSONArray("outputs").getJSONObject(0)
            assertEquals(original.ref.id, exactOutput.getString("id"))
            assertEquals(contract.value, exactOutput.getString("contract"))
            val database = root.walkTopDown().single { it.isFile && it.name == "resources.db" }
            val content = database.parentFile.parentFile.resolve("object-store/objects/${exactOutput.getString("key")}.object")
            assertTrue(content.toString(), content.isFile)
            val committedBytes = content.readBytes()
            assertEquals(exactOutput.getLong("length"), committedBytes.size.toLong())
            assertEquals(exactOutput.getString("digest"), java.security.MessageDigest.getInstance("SHA-256")
                .digest(committedBytes).joinToString("") { "%02x".format(it) })
            manager.setFeatureGloballyEnabled(installation, false)
            for ((field, mismatch) in listOf("contract" to "diagnose.mismatched.contract",
                "mediaType" to "application/x-diagnose-mismatched")) {
                // Reconstruct one pending ledger with only this output fact changed; authority and bytes stay real.
                val interrupted = org.json.JSONObject(committedLedger).put("state", "PREPARED")
                    .put("failureCode", org.json.JSONObject.NULL).put("cleanupFailures", org.json.JSONArray())
                val output = interrupted.getJSONArray("outputs").getJSONObject(0)
                check(output.getString(field) != mismatch)
                output.put(field, mismatch)
                assertEquals(exactOutput.getString("key"), output.getString("key"))
                assertEquals(exactOutput.getString("digest"), output.getString("digest"))
                assertEquals(exactOutput.getLong("length"), output.getLong("length"))
                ledger.writeText(interrupted.toString())
                // Original Host recovery precedes caller capture; a missing domain cannot load migration code.
                val failure = runCatching { bootstrap.prepareCaller("diagnose-recovery-missing-domain") }.exceptionOrNull()
                assertTrue(failure.toString(), failure is StandardPreparationException)
                assertEquals(StandardPreparationFailureCode.DOMAIN_MISSING, (failure as StandardPreparationException).code)
                val recovered = org.json.JSONObject(ledger.readText())
                assertEquals("FAILED", recovered.getString("state"))
                assertEquals("MIGRATION_PROCESS_DIED", recovered.getString("failureCode"))
                assertEquals(0, recovered.getJSONArray("cleanupFailures").length())
                assertEquals(mismatch, recovered.getJSONArray("outputs").getJSONObject(0).getString(field))
                assertArrayEquals(committedBytes, content.readBytes())
                assertEquals(published, library.query(compatible).single { it.ref.id == original.ref.id })
                assertEquals("before migration", (library.read<PlanHeading>(published.ref) as ResourceReadResult.Value).value.displayName)
                assertEquals("before migration", (library.read<PlanHeading>(original.ref) as ResourceReadResult.Value).value.displayName)
            }
            val repeated = bootstrap.migrateResources(installation, "diagnose.plan-to-legacy")
            assertEquals(PluginMigrationTerminalStatus.ALREADY_COMMITTED, repeated.status)
            assertEquals(committed.idempotencyKey, repeated.idempotencyKey)
            assertEquals(committed.outputs, repeated.outputs)
            assertEquals(published, library.query(compatible).single { it.ref.id == original.ref.id })
        } finally {
            runtime?.close()
            root.deleteRecursively()
        }
    }


    @Test
    fun migrationCleanupFailuresPreserveCommittedResourceAndRecoverThroughOriginalHost() = runBlocking<Unit> {
        suspend fun scenario(terminalWriteFailure: Boolean) {
            val application = InstrumentationRegistry.getInstrumentation().targetContext
            val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-migration-terminal-").toFile()
            val context = object : ContextWrapper(application) {
                override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
                override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
            }
            var runtime: PluginRuntimeSet? = null
            val migrationRuntimes = mutableListOf<PluginRuntimeSet>()
            val dataOwners = mutableListOf<PluginDataRuntime>()
            var implementation: Class<*>? = null
            var previousHook: Any? = null
            var hookConfigured = false
            var ledgerDirectory: java.nio.file.Path? = null
            var originalPermissions: Set<java.nio.file.attribute.PosixFilePermission>? = null
            try {
                val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
                val archive = root.resolve("diagnose.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                    PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
                val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
                val bundle = distribution.declarationCatalog.single().bundles.single()
                val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                    .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
                val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
                manager.setFeatureGloballyEnabled(installation, true)
                val domain = "diagnose-migration-terminal"
                manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
                val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Data admission must stay local") })
                    .prepareCaller(domain)
                runtime = captured.runtime

                val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Resource migration must stay local") })
                val operation = captured.create(captured.plan.caller.metadata.serviceType)
                @Suppress("UNCHECKED_CAST")
                val type = operation.javaClass.getMethod("planResourceType").invoke(operation) as ResourceType<Any>
                val library = operation.javaClass.getMethod("resourceLibrary").invoke(operation) as ResourceLibrary
                fun value(name: String): Any = requireNotNull(type.codec).decode(
                    """{"schemaRevision":1,"displayName":"$name","checkIds":["app-uid"],"notes":""}""".encodeToByteArray())
                val original = (library.create(type, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(value("before migration")))
                    as ResourceMutationResult.Committed).record
                val ledgerRoot = context.noBackupFilesDir.resolve("plugin-runtime/plugin-state/plugin-migrations")
                val environment = PluginRuntimeEnvironment(kotlinx.coroutines.flow.MutableStateFlow("en"),
                    { name -> org.apache.logging.log4j.LogManager.getLogger(name) },
                    contextRoot = context.noBackupFilesDir.toPath().resolve("plugin-runtime/plugin-context"),
                    preferencesStoreFactory = ::androidPluginPreferencesStore)
                val prepare = bootstrap.javaClass.getDeclaredMethod("prepareCaptured",
                    PluginManager::class.java, StandardPreparationInput::class.java, PluginRuntimeEnvironment::class.java)
                    .apply { isAccessible = true }
                var closesBefore = 0
                val failed = try {
                    manager.migrateResources(installation, "diagnose.plan-to-legacy") { input ->
                        val prepared = try { prepare.invoke(bootstrap, manager, input, environment) }
                            catch (failure: InvocationTargetException) { throw failure.targetException }
                        val selected = (prepared as PluginRuntimeSet.Companion.PreparedCaller).runtime
                        migrationRuntimes += selected
                        dataOwners += selected.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver))
                        val actual = selected.plan.caller.metadata.declaredProductType
                        implementation = actual
                        previousHook = actual.getField("onClose").get(null)
                        closesBefore = (actual.getField("closes").get(null) as java.util.concurrent.atomic.AtomicInteger).get()
                        val closeAction: () -> Unit = {
                            val ledger = ledgerRoot.walkTopDown().filter { it.isFile && it.extension == "json" }.single()
                            check(org.json.JSONObject(ledger.readText()).getString("state") == "PREPARED")
                            if (terminalWriteFailure) {
                                val directory = ledger.parentFile.toPath()
                                ledgerDirectory = directory
                                originalPermissions = Files.getPosixFilePermissions(directory)
                                Files.setPosixFilePermissions(directory, setOf(
                                    java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                                    java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE))
                            } else error("Diagnose intentional migration close failure")
                        }
                        actual.getField("onClose").set(null, closeAction)
                        hookConfigured = true
                        selected
                    }
                } finally {
                    ledgerDirectory?.let { Files.setPosixFilePermissions(it, requireNotNull(originalPermissions)) }
                    if (hookConfigured) implementation?.getField("onClose")?.set(null, previousHook)
                }
                assertEquals(failed.toString(), PluginMigrationTerminalStatus.FAILED, failed.status)
                assertEquals(if (terminalWriteFailure) "MIGRATION_TERMINAL_WRITE_FAILED" else "MIGRATION_CLOSE_FAILED", failed.failureCode)
                assertEquals(listOf(original.ref.id), failed.outputs)
                assertTrue(failed.cleanupFailures.single().contains(
                    if (terminalWriteFailure) "MIGRATION_TERMINAL_WRITE_FAILED" else "migration-runtime"))
                val closeCount = requireNotNull(implementation).getField("closes").get(null) as java.util.concurrent.atomic.AtomicInteger
                assertEquals(closesBefore + 1, closeCount.get())
                val contract = ResourceContractId("${type.id}.legacy")
                val compatible = type.copy(defaultContract = contract, acceptedContracts = type.acceptedContracts + contract)
                val published = library.query(compatible).single { it.ref.id == original.ref.id }
                assertEquals(original.ref.revision + 1, published.ref.revision)
                assertEquals(contract, published.ref.contract)
                assertEquals("before migration", (library.read<PlanHeading>(published.ref) as ResourceReadResult.Value).value.displayName)
                assertEquals("before migration", (library.read<PlanHeading>(original.ref) as ResourceReadResult.Value).value.displayName)
                val ledger = ledgerRoot.walkTopDown().filter { it.isFile && it.extension == "json" }.single()
                val beforeRecovery = ledger.readText()
                assertEquals(if (terminalWriteFailure) "PREPARED" else "FAILED", org.json.JSONObject(beforeRecovery).getString("state"))
                val reopened = bootstrap.prepareCaller(domain)
                migrationRuntimes += reopened.runtime
                val recoveredOperation = reopened.create(reopened.plan.caller.metadata.serviceType)
                val recoveredLibrary = recoveredOperation.javaClass.getMethod("resourceLibrary").invoke(recoveredOperation) as ResourceLibrary
                assertEquals(published, recoveredLibrary.query(compatible).single { it.ref.id == original.ref.id })
                assertEquals("before migration", (recoveredLibrary.read<PlanHeading>(published.ref) as ResourceReadResult.Value).value.displayName)
                if (terminalWriteFailure) {
                    val recoveredLedger = org.json.JSONObject(ledger.readText())
                    assertEquals("COMMITTED", recoveredLedger.getString("state"))
                    assertTrue(recoveredLedger.isNull("failureCode"))
                } else assertEquals(beforeRecovery, ledger.readText())
                val repeated = bootstrap.migrateResources(installation, "diagnose.plan-to-legacy")
                assertEquals(PluginMigrationTerminalStatus.ALREADY_COMMITTED, repeated.status)
                assertEquals(failed.idempotencyKey, repeated.idempotencyKey)
                assertEquals(failed.outputs, repeated.outputs)
                assertTrue(repeated.cleanupFailures.isEmpty())
                assertEquals(published, recoveredLibrary.query(compatible).single { it.ref.id == original.ref.id })
            } finally {
                ledgerDirectory?.let { Files.setPosixFilePermissions(it, requireNotNull(originalPermissions)) }
                if (hookConfigured) implementation?.getField("onClose")?.set(null, previousHook)
                dataOwners.asReversed().forEach { it.close() }
                migrationRuntimes.asReversed().forEach { it.close() }
                runtime?.close()
                root.deleteRecursively()
            }
        }
        scenario(terminalWriteFailure = false)
        scenario(terminalWriteFailure = true)
    }


    @Test
    fun resourceMigrationRejectsInvalidOutputsAndSkipsRepeatedBusinessConstruction() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-resource-migration-validation-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        var runtime: PluginRuntimeSet? = null
        val migrationRuntimes = mutableListOf<PluginRuntimeSet>()
        val dataOwners = mutableListOf<PluginDataRuntime>()
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-resource-migration-validation"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Data admission must stay local") })
                .prepareCaller(domain)
            runtime = captured.runtime

            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Resource migration must stay local") })
            val operation = captured.create(captured.plan.caller.metadata.serviceType)
            @Suppress("UNCHECKED_CAST")
            val type = operation.javaClass.getMethod("planResourceType").invoke(operation) as ResourceType<Any>
            val library = operation.javaClass.getMethod("resourceLibrary").invoke(operation) as ResourceLibrary
            fun value(name: String): Any = requireNotNull(type.codec).decode(
                """{"schemaRevision":1,"displayName":"$name","checkIds":["app-uid"],"notes":""}""".encodeToByteArray())
            val original = (library.create(type, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(value("before migration")))
                as ResourceMutationResult.Committed).record
            val databaseFile = root.walkTopDown().single { it.isFile && it.name == "resources.db" }
            fun storedFacts(): Pair<Long, Set<String>> = BundledSQLiteDriver().open(databaseFile.absolutePath).use { database ->
                val generation = database.prepare("SELECT generation FROM resource_authority WHERE id = 1").use {
                    check(it.step()); it.getLong(0)
                }
                val objects = database.prepare("SELECT `key` FROM resource_objects").use { query ->
                    buildSet { while (query.step()) add(query.getText(0)) }
                }
                generation to objects
            }
            val before = storedFacts()
            val environment = PluginRuntimeEnvironment(kotlinx.coroutines.flow.MutableStateFlow("en"),
                { name -> org.apache.logging.log4j.LogManager.getLogger(name) },
                contextRoot = context.noBackupFilesDir.toPath().resolve("plugin-runtime/plugin-context"),
                preferencesStoreFactory = ::androidPluginPreferencesStore)
            val prepare = bootstrap.javaClass.getDeclaredMethod("prepareCaptured",
                PluginManager::class.java, StandardPreparationInput::class.java, PluginRuntimeEnvironment::class.java)
                .apply { isAccessible = true }
            suspend fun migrate(wrongContract: Boolean, rejectCodec: Boolean, expectedCounts: List<Int>): PluginMigrationResult {
                var implementation: Class<*>? = null
                var codec: Any? = null
                var initial = emptyList<Int>()
                var previousWrong = false
                var previousDecoding = true
                var wrongConfigured = false
                var codecConfigured = false
                fun counts(): List<Int> = listOf("instances", "prepares", "payloadOpens", "closes").map {
                    (requireNotNull(implementation).getField(it).get(null) as java.util.concurrent.atomic.AtomicInteger).get()
                } + (requireNotNull(codec).javaClass.getMethod("getDecodeCalls").invoke(codec)
                    as java.util.concurrent.atomic.AtomicInteger).get()
                try {
                    val result = manager.migrateResources(installation, "diagnose.plan-to-legacy") { input ->
                        val prepared = try { prepare.invoke(bootstrap, manager, input, environment) }
                            catch (failure: InvocationTargetException) { throw failure.targetException }
                        val selected = (prepared as PluginRuntimeSet.Companion.PreparedCaller).runtime
                        migrationRuntimes += selected
                        dataOwners += selected.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver))
                        val implementationType = selected.plan.caller.metadata.declaredProductType
                        implementation = implementationType
                        previousWrong = implementationType.getField("wrongContract").getBoolean(null)
                        implementationType.getField("wrongContract").setBoolean(null, wrongContract)
                        wrongConfigured = true
                        val codecType = selected.plan.providers.single {
                            it.publication.declarationId == "org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlanCodec"
                        }.metadata.declaredProductType
                        val selectedCodec = codecType.getField("INSTANCE").get(null)
                        codec = selectedCodec
                        previousDecoding = codecType.getMethod("getDecodingAllowed").invoke(selectedCodec) as Boolean
                        codecType.getMethod("setDecodingAllowed", Boolean::class.javaPrimitiveType)
                            .invoke(selectedCodec, !rejectCodec)
                        codecConfigured = true
                        initial = counts()
                        selected
                    }
                    assertEquals(expectedCounts, counts().zip(initial) { after, before -> after - before })
                    assertTrue(result.cleanupFailures.toString(), result.cleanupFailures.isEmpty())
                    return result
                } finally {
                    if (wrongConfigured) implementation?.getField("wrongContract")?.setBoolean(null, previousWrong)
                    if (codecConfigured) codec?.let { it.javaClass.getMethod("setDecodingAllowed", Boolean::class.javaPrimitiveType)
                        .invoke(it, previousDecoding) }
                }
            }
            for ((wrongContract, rejectCodec) in listOf(true to false, false to true)) {
                val rejected = migrate(wrongContract, rejectCodec,
                    if (wrongContract) listOf(1, 1, 0, 1, 0) else listOf(1, 1, 1, 1, 1))
                assertEquals(rejected.toString(), PluginMigrationTerminalStatus.FAILED, rejected.status)
                assertEquals("MIGRATION_PREPARE_FAILED", rejected.failureCode)
                assertEquals(before, storedFacts())
                assertEquals(original, library.query(type).single { it.ref.id == original.ref.id })
                assertEquals("before migration", (library.read<PlanHeading>(original.ref) as ResourceReadResult.Value).value.displayName)
            }
            val committed = migrate(false, false, listOf(1, 1, 1, 1, 1))
            assertEquals(PluginMigrationTerminalStatus.COMMITTED, committed.status)
            val contract = ResourceContractId("${type.id}.legacy")
            val compatible = type.copy(defaultContract = contract, acceptedContracts = type.acceptedContracts + contract)
            val published = library.query(compatible).single { it.ref.id == original.ref.id }
            assertEquals(original.ref.revision + 1, published.ref.revision)
            assertEquals(contract, published.ref.contract)
            val committedFacts = storedFacts()
            val repeated = migrate(false, true, listOf(0, 0, 0, 0, 0))
            assertEquals(PluginMigrationTerminalStatus.ALREADY_COMMITTED, repeated.status)
            assertEquals(committed.idempotencyKey, repeated.idempotencyKey)
            assertEquals(committed.outputs, repeated.outputs)
            assertEquals(committedFacts, storedFacts())
            assertEquals(published, library.query(compatible).single { it.ref.id == original.ref.id })
            assertEquals("before migration", (library.read<PlanHeading>(published.ref) as ResourceReadResult.Value).value.displayName)
        } finally {
            dataOwners.asReversed().forEach { it.close() }
            migrationRuntimes.asReversed().forEach { it.close() }
            runtime?.close()
            root.deleteRecursively()
        }
    }


    @Test
    fun settingsOutputValidationReleasesManagerLockAndTimesOutWithoutPublishing() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-settings-deadline-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val runtimes = mutableListOf<PluginRuntimeSet>()
        val dataOwners = mutableListOf<PluginDataRuntime>()
        var migration: kotlinx.coroutines.Deferred<PluginMigrationResult>? = null
        var contender: Thread? = null
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-settings-deadline"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Data admission must stay local") })
                .prepareCaller(domain)
            runtimes += captured.runtime

            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Settings migration must stay local") })
            fun versionOperation(runtime: PluginRuntimeSet): Any {
                val route = runtime.plan.providers.single { it.publication.declarationId == "diagnose.version" }
                return runtime.create(route.publication, route.metadata.serviceType)
            }
            suspend fun invoke(operation: Any, method: String, vararg arguments: Any?): Any? =
                suspendCoroutineUninterceptedOrReturn { continuation ->
                    try {
                        operation.javaClass.methods.single { it.name == method && it.parameterCount == arguments.size + 1 }
                            .invoke(operation, *(arguments.toList() + continuation).toTypedArray())
                    } catch (failure: InvocationTargetException) { throw failure.targetException }
                }
            val original = versionOperation(captured.runtime)
            invoke(original, "setDomainMarker", "before")
            val release = java.nio.file.Paths.get(original.javaClass.getMethod("storagePath", String::class.java)
                .invoke(original, "settings-migration-release") as String)
            Files.write(release, byteArrayOf(1))
            fun authorities(): Map<String, String> = root.walkTopDown()
                .filter { it.isFile && it.name == "settings-authority.json" }
                .associate { it.relativeTo(root).path to it.readText() }
            val before = authorities()
            val environment = PluginRuntimeEnvironment(kotlinx.coroutines.flow.MutableStateFlow("en"),
                { name -> org.apache.logging.log4j.LogManager.getLogger(name) },
                contextRoot = context.noBackupFilesDir.toPath().resolve("plugin-runtime/plugin-context"),
                preferencesStoreFactory = ::androidPluginPreferencesStore)
            val prepare = bootstrap.javaClass.getDeclaredMethod("prepareCaptured",
                PluginManager::class.java, StandardPreparationInput::class.java, PluginRuntimeEnvironment::class.java)
                .apply { isAccessible = true }
            val entered = kotlinx.coroutines.CompletableDeferred<Pair<java.nio.file.Path, kotlinx.coroutines.Job>>()
            val exited = kotlinx.coroutines.CompletableDeferred<Unit>()
            val running = async(kotlinx.coroutines.Dispatchers.Default) {
                manager.migrateSettings(installation, domain, "diagnose.settings-v0-v1",
                    { path, scope ->
                        check(path.fileName.toString().startsWith(".migration-"))
                        val delegate = androidPluginPreferencesStore(path, scope)
                        object : androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences> by delegate {
                            override val data = kotlinx.coroutines.flow.flow<androidx.datastore.preferences.core.Preferences> {
                                entered.complete(path to requireNotNull(scope.coroutineContext[kotlinx.coroutines.Job]))
                                try { kotlinx.coroutines.awaitCancellation() }
                                finally { exited.complete(Unit) }
                            }
                        }
                    }, 3_000,
                    { input ->
                        val prepared = try { prepare.invoke(bootstrap, manager, input, environment) }
                            catch (failure: InvocationTargetException) { throw failure.targetException }
                        val runtime = (prepared as PluginRuntimeSet.Companion.PreparedCaller).runtime
                        runtimes += runtime
                        dataOwners += runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver))
                        runtime
                    })
            }
            migration = running
            val (staged, validationOwner) = withTimeout(10_000) { entered.await() }
            assertTrue(Files.isRegularFile(staged))
            assertTrue(Files.size(staged) > 0)
            val snapshot = kotlinx.coroutines.CompletableDeferred<PluginManagementSnapshot>()
            // A separate thread prevents a reentrant Manager lock from disguising the defect.
            contender = kotlin.concurrent.thread(name = "diagnose-manager-during-validation") {
                try { snapshot.complete(manager.managementSnapshot()) }
                catch (failure: Throwable) { snapshot.completeExceptionally(failure) }
            }
            val management = withTimeout(1_000) { snapshot.await() }
            assertTrue(installation in (management.standardFeatureManagement as FeatureManagementDiagnostic.Valid).state.enabled)
            assertTrue(!running.isCompleted)
            assertTrue(!exited.isCompleted)
            val failed = withTimeout(10_000) { running.await() }
            assertEquals(failed.toString(), PluginMigrationTerminalStatus.FAILED, failed.status)
            assertEquals("MIGRATION_OUTPUT_VALIDATION_FAILED", failed.failureCode)
            assertTrue(failed.cleanupFailures.toString(), failed.cleanupFailures.isEmpty())
            assertTrue(exited.isCompleted)
            assertTrue(!validationOwner.isActive)
            assertTrue(Files.notExists(staged))
            assertEquals(before, authorities())
            val ledger = context.noBackupFilesDir.resolve("plugin-runtime/plugin-state/plugin-migrations")
                .walkTopDown().filter { it.isFile && it.extension == "json" }.single()
            val terminal = org.json.JSONObject(ledger.readText())
            assertEquals("FAILED", terminal.getString("state"))
            assertEquals("MIGRATION_OUTPUT_VALIDATION_FAILED", terminal.getString("failureCode"))
            assertEquals(0, terminal.getJSONArray("cleanupFailures").length())
            assertEquals("before", invoke(original, "domainSettings"))
            val reopened = bootstrap.prepareCaller(domain).also { runtimes += it.runtime }
            assertEquals("before", invoke(versionOperation(reopened.runtime), "domainSettings"))
            val objectDirectory = staged.parent.resolve("data-migration-objects/objects").toFile()
            assertTrue(objectDirectory.toString(), objectDirectory.isDirectory)
            assertTrue(objectDirectory.listFiles()?.isEmpty() == true)
        } finally {
            migration?.cancel()
            migration?.join()
            contender?.join(5_000)
            check(contender?.isAlive != true) { "Manager read did not terminate after migration cleanup" }
            dataOwners.asReversed().forEach { it.close() }
            runtimes.asReversed().forEach { it.close() }
            root.deleteRecursively()
        }
    }


    @Test
    fun storageMigrationCancellationDeadlineAndLiveRecoveryUseOriginalHost() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-migration-lifecycle-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val runtimes = mutableListOf<PluginRuntimeSet>()
        val dataOwners = mutableListOf<PluginDataRuntime>()
        val tasks = mutableListOf<kotlinx.coroutines.Job>()
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-migration-lifecycle"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Migration must stay local") })
            suspend fun reopen(): Any {
                val prepared = bootstrap.prepareCaller(domain)
                runtimes += prepared.runtime
                val route = prepared.plan.providers.single { it.publication.declarationId == "diagnose.version" }
                return prepared.runtime.create(route.publication, route.metadata.serviceType)
            }
            suspend fun invoke(operation: Any, method: String, vararg arguments: Any?): Any? =
                suspendCoroutineUninterceptedOrReturn { continuation ->
                    try {
                        operation.javaClass.methods.single { it.name == method && it.parameterCount == arguments.size + 1 }
                            .invoke(operation, *(arguments.toList() + continuation).toTypedArray())
                    } catch (failure: InvocationTargetException) { throw failure.targetException }
                }
            val original = reopen()
            invoke(original, "setDomainMarker", "before")
            val gate = File(original.javaClass.getMethod("storagePath", String::class.java)
                .invoke(original, "storage-migration-gate") as String)
            val release = gate.resolveSibling("storage-migration-release")
            val finished = gate.resolveSibling("storage-migration-finished")
            val closed = gate.resolveSibling("storage-migration-closed")
            val authority = root.walkTopDown().single { it.isFile && it.name == "storage-authority.json" }
            val before = authority.readText()
            val ledgerRoot = context.noBackupFilesDir.resolve("plugin-runtime/plugin-state/plugin-migrations")
            fun ledgers(): List<File> = ledgerRoot.walkTopDown().filter { it.isFile && it.extension == "json" }.toList()
            fun objectFiles(): List<File> = authority.parentFile.resolve("migration-objects/objects")
                .listFiles()?.filter { it.isFile }.orEmpty()
            suspend fun awaitGate(task: kotlinx.coroutines.Deferred<PluginMigrationResult>) = withTimeout(10_000) {
                while (!gate.isFile) {
                    check(!task.isCompleted) { "Migration ended before prepare gate: ${task.await()}" }
                    kotlinx.coroutines.delay(10)
                }
            }
            val cancelled = async(kotlinx.coroutines.Dispatchers.Default) {
                bootstrap.migrateStorage(installation, domain, "diagnose.storage-v0-v1")
            }.also { tasks += it }
            awaitGate(cancelled)
            val pending = ledgers().single()
            val pendingBytes = pending.readText()
            assertEquals("PREPARING", org.json.JSONObject(pendingBytes).getString("state"))
            val frozenFiles = objectFiles().associate { it.name to it.readBytes().toList() }
            assertTrue(frozenFiles.isNotEmpty())
            assertEquals("before", invoke(reopen(), "domainStorage"))
            assertEquals(pendingBytes, pending.readText())
            assertEquals(frozenFiles, objectFiles().associate { it.name to it.readBytes().toList() })
            assertTrue(!cancelled.isCompleted)
            cancelled.cancel()
            cancelled.join()
            assertTrue(runCatching { cancelled.await() }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            val terminal = org.json.JSONObject(pending.readText())
            assertEquals("FAILED", terminal.getString("state"))
            assertEquals("MIGRATION_PREPARE_FAILED", terminal.getString("failureCode"))
            assertEquals(0, terminal.getJSONArray("cleanupFailures").length())
            assertEquals(1, ledgers().size)
            assertEquals(1L, finished.length())
            assertEquals(1L, closed.length())
            assertEquals(before, authority.readText())
            assertEquals("before", invoke(reopen(), "domainStorage"))
            assertTrue(objectFiles().isEmpty())

            check(gate.delete())
            val environment = PluginRuntimeEnvironment(kotlinx.coroutines.flow.MutableStateFlow("en"),
                { name -> org.apache.logging.log4j.LogManager.getLogger(name) },
                contextRoot = context.noBackupFilesDir.toPath().resolve("plugin-runtime/plugin-context"),
                preferencesStoreFactory = ::androidPluginPreferencesStore)
            val prepare = bootstrap.javaClass.getDeclaredMethod("prepareCaptured",
                PluginManager::class.java, StandardPreparationInput::class.java, PluginRuntimeEnvironment::class.java)
                .apply { isAccessible = true }
            val timed = async(kotlinx.coroutines.Dispatchers.Default) {
                manager.migrateStorage(installation, domain, "diagnose.storage-v0-v1",
                    ::androidPluginPreferencesStore, 1_000,
                    { input ->
                        val prepared = try { prepare.invoke(bootstrap, manager, input, environment) }
                            catch (failure: InvocationTargetException) { throw failure.targetException }
                        val runtime = (prepared as PluginRuntimeSet.Companion.PreparedCaller).runtime
                        runtimes += runtime
                        dataOwners += runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver))
                        runtime
                    })
            }.also { tasks += it }
            awaitGate(timed)
            val timeout = withTimeout(10_000) { timed.await() }
            assertEquals(timeout.toString(), PluginMigrationTerminalStatus.FAILED, timeout.status)
            assertEquals("MIGRATION_PREPARE_FAILED", timeout.failureCode)
            assertTrue(timeout.cleanupFailures.isEmpty())
            assertEquals(2L, finished.length())
            assertEquals(2L, closed.length())
            assertEquals(before, authority.readText())
            assertEquals(2, ledgers().size)
            assertTrue(ledgers().all { org.json.JSONObject(it.readText()).getString("state") == "FAILED" })
            assertEquals("before", invoke(reopen(), "domainStorage"))
            assertTrue(objectFiles().isEmpty())

            release.writeBytes(byteArrayOf(1))
            val committed = bootstrap.migrateStorage(installation, domain, "diagnose.storage-v0-v1")
            assertEquals(PluginMigrationTerminalStatus.COMMITTED, committed.status)
            assertEquals(timeout.idempotencyKey, committed.idempotencyKey)
            assertTrue(committed.cleanupFailures.isEmpty())
            assertEquals(3L, finished.length())
            assertEquals(3L, closed.length())
            assertEquals("migrated:before", invoke(reopen(), "domainStorage"))
            assertEquals("before", invoke(original, "domainStorage"))
        } finally {
            tasks.forEach { it.cancel() }
            tasks.forEach { it.join() }
            dataOwners.asReversed().forEach { it.close() }
            runtimes.asReversed().forEach { it.close() }
            root.deleteRecursively()
        }
    }


    @Test
    fun storageLayoutRecoveryPreservesPublishedDataThroughOriginalHost() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-storage-recovery-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val runtimes = mutableListOf<PluginRuntimeSet>()
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-storage-recovery"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Storage recovery must stay local") })
            suspend fun reopen(): Any {
                val prepared = bootstrap.prepareCaller(domain)
                runtimes += prepared.runtime
                val route = prepared.plan.providers.single { it.publication.declarationId == "diagnose.version" }
                return prepared.runtime.create(route.publication, route.metadata.serviceType)
            }
            fun path(operation: Any, relative: String): File =
                File(operation.javaClass.getMethod("storagePath", String::class.java).invoke(operation, relative) as String)
            suspend fun marker(operation: Any): Any? = suspendCoroutineUninterceptedOrReturn { continuation ->
                try { operation.javaClass.getMethod("domainStorage", Continuation::class.java).invoke(operation, continuation) }
                catch (failure: InvocationTargetException) { throw failure.targetException }
            }
            val original = reopen()
            val active = path(original, "domain-marker.txt").parentFile
            val generations = active.parentFile
            val storage = generateSequence(generations) { it.parentFile }.first { it.name == "data-generations" }.parentFile
            val relative = generations.relativeTo(storage.resolve("data-generations"))
            val authority = storage.resolve("authorities").resolve(relative)
            val legacy = storage.resolve("data").resolve(relative)
            val authorityFile = authority.resolve("storage-authority.json")
            check(authorityFile.isFile)
            // Reconstruct an interrupted initial move in this real domain, with entries on both sides.
            active.resolve("already-moved.txt").writeText("first")
            legacy.mkdirs()
            legacy.resolve("domain-marker.txt").writeText("second")
            authority.resolve("storage-layout-preparing").writeText(active.name)
            check(authorityFile.delete())
            val resumed = reopen()
            assertEquals(active, path(resumed, "domain-marker.txt").parentFile)
            assertEquals("second", marker(resumed))
            assertEquals("first", path(resumed, "already-moved.txt").readText())
            assertTrue(!legacy.resolve("domain-marker.txt").exists())
            assertTrue(!authority.resolve("storage-layout-preparing").exists())

            val before = authorityFile.readText()
            val next = "generation-${org.json.JSONObject(before).getLong("generation") + 1}"
            val unpublished = generations.resolve(next).apply { mkdirs() }
            unpublished.resolve("partial.txt").writeText("partial")
            val ledger = authority.resolve("storage-migration-preparing")
            ledger.writeText(next)
            val recovered = reopen()
            assertEquals("second", marker(recovered))
            assertEquals(before, authorityFile.readText())
            assertTrue(!unpublished.exists())
            assertTrue(!ledger.exists())

            path(recovered, "storage-migration-release").writeBytes(byteArrayOf(1))
            val migrated = bootstrap.migrateStorage(installation, domain, "diagnose.storage-v0-v1")
            assertEquals(PluginMigrationTerminalStatus.COMMITTED, migrated.status)
            assertTrue(migrated.cleanupFailures.isEmpty())
            val publishedAuthority = authorityFile.readText()
            val published = generations.resolve(org.json.JSONObject(publishedAuthority).getString("activeDirectory"))
            check(published != active && published.isDirectory)
            // The authority was committed by the real migration; only its unfinished cleanup is injected.
            ledger.writeText(published.name)
            val afterCommit = reopen()
            assertEquals(published, path(afterCommit, "domain-marker.txt").parentFile)
            assertEquals("migrated:second", marker(afterCommit))
            assertEquals("first", path(afterCommit, "already-moved.txt").readText())
            assertEquals(publishedAuthority, authorityFile.readText())
            assertTrue(!ledger.exists())
            assertEquals("second", marker(resumed))
        } finally {
            runtimes.asReversed().forEach { it.close() }
            root.deleteRecursively()
        }
    }


    @Test
    fun settingsMigrationRejectsCorruptStagingAndRetriesThroughOriginalHost() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-settings-validation-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val runtimes = mutableListOf<PluginRuntimeSet>()
        val dataOwners = mutableListOf<PluginDataRuntime>()
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-settings-validation"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Data admission must stay local") })
                .prepareCaller(domain)
            runtimes += captured.runtime

            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Settings migration must stay local") })
            fun versionOperation(runtime: PluginRuntimeSet): Any {
                val route = runtime.plan.providers.single { it.publication.declarationId == "diagnose.version" }
                return runtime.create(route.publication, route.metadata.serviceType)
            }
            suspend fun invoke(operation: Any, method: String, vararg arguments: Any?): Any? =
                suspendCoroutineUninterceptedOrReturn { continuation ->
                    try {
                        operation.javaClass.methods.single { it.name == method && it.parameterCount == arguments.size + 1 }
                            .invoke(operation, *(arguments.toList() + continuation).toTypedArray())
                    } catch (failure: InvocationTargetException) { throw failure.targetException }
                }
            val original = versionOperation(captured.runtime)
            invoke(original, "setDomainMarker", "before")
            val release = java.nio.file.Paths.get(original.javaClass.getMethod("storagePath", String::class.java)
                .invoke(original, "settings-migration-release") as String)
            Files.write(release, byteArrayOf(1))
            fun authorities(): Map<String, String> = root.walkTopDown()
                .filter { it.isFile && it.name == "settings-authority.json" }
                .associate { it.relativeTo(root).path to it.readText() }
            val before = authorities()
            val environment = PluginRuntimeEnvironment(kotlinx.coroutines.flow.MutableStateFlow("en"),
                { name -> org.apache.logging.log4j.LogManager.getLogger(name) },
                contextRoot = context.noBackupFilesDir.toPath().resolve("plugin-runtime/plugin-context"),
                preferencesStoreFactory = ::androidPluginPreferencesStore)
            val prepare = bootstrap.javaClass.getDeclaredMethod("prepareCaptured",
                PluginManager::class.java, StandardPreparationInput::class.java, PluginRuntimeEnvironment::class.java)
                .apply { isAccessible = true }
            var validations = 0
            var damagedPath: java.nio.file.Path? = null
            val failed = manager.migrateSettings(installation, domain, "diagnose.settings-v0-v1",
                { path, scope ->
                    check(path.fileName.toString().startsWith(".migration-")) { "Unexpected validation path: $path" }
                    validations++
                    damagedPath = path
                    // Corrupt only the authority's staged file; the real plugin still returns typed Preferences.
                    Files.write(path, "not-preferences-protobuf".encodeToByteArray())
                    androidPluginPreferencesStore(path, scope)
                }, environment.settingsMigrationTimeoutMillis,
                { input ->
                    val prepared = try { prepare.invoke(bootstrap, manager, input, environment) }
                        catch (failure: InvocationTargetException) { throw failure.targetException }
                    val runtime = (prepared as PluginRuntimeSet.Companion.PreparedCaller).runtime
                    runtimes += runtime
                    dataOwners += runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver))
                    runtime
                })
            assertEquals(failed.toString(), PluginMigrationTerminalStatus.FAILED, failed.status)
            assertEquals("MIGRATION_OUTPUT_VALIDATION_FAILED", failed.failureCode)
            assertTrue(failed.cleanupFailures.toString(), failed.cleanupFailures.isEmpty())
            assertEquals(1, validations)
            assertTrue(Files.notExists(requireNotNull(damagedPath)))
            assertEquals(before, authorities())
            assertEquals("before", invoke(original, "domainSettings"))
            val afterFailure = bootstrap.prepareCaller(domain).also { runtimes += it.runtime }
            assertEquals("before", invoke(versionOperation(afterFailure.runtime), "domainSettings"))
            val retry = bootstrap.migrateSettings(installation, domain, "diagnose.settings-v0-v1")
            assertEquals(retry.toString(), PluginMigrationTerminalStatus.COMMITTED, retry.status)
            assertEquals(failed.idempotencyKey, retry.idempotencyKey)
            val afterCommit = bootstrap.prepareCaller(domain).also { runtimes += it.runtime }
            assertEquals("migrated:before", invoke(versionOperation(afterCommit.runtime), "domainSettings"))
            assertEquals("before", invoke(original, "domainSettings"))
            assertEquals(PluginMigrationTerminalStatus.ALREADY_COMMITTED,
                bootstrap.migrateSettings(installation, domain, "diagnose.settings-v0-v1").status)
            val emptyDomain = "$domain-empty"
            manager.putStandardDomain(StandardDomainRecord(emptyDomain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val empty = bootstrap.migrateSettings(installation, emptyDomain, "diagnose.settings-empty")
            assertEquals(empty.toString(), PluginMigrationTerminalStatus.COMMITTED, empty.status)
            assertTrue(empty.cleanupFailures.toString(), empty.cleanupFailures.isEmpty())
            val emptyAuthority = root.walkTopDown().filter { it.isFile && it.name == "settings-authority.json" }
                .single { org.json.JSONObject(it.readText()).optString("dataMigrationKey") == empty.idempotencyKey }
            val emptyData = emptyAuthority.parentFile.resolve(org.json.JSONObject(emptyAuthority.readText()).getString("dataFile"))
            assertEquals(0L, emptyData.length())
            assertTrue(emptyData.isFile)
            val emptyContext = bootstrap.prepareCaller(emptyDomain).also { runtimes += it.runtime }
            assertEquals(null, invoke(versionOperation(emptyContext.runtime), "domainSettings"))

        } finally {
            dataOwners.asReversed().forEach { it.close() }
            runtimes.asReversed().forEach { it.close() }
            root.deleteRecursively()
        }
    }

    @Test
    fun resourceMigrationRejectsConcurrentRevisionWithoutReplacingCapturedValues() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-resource-migration-cas-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        var runtime: PluginRuntimeSet? = null
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-resource-migration-cas"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Data admission must stay local") })
                .prepareCaller(domain)
            runtime = captured.runtime

            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Resource migration must stay local") })
            val operation = captured.create(captured.plan.caller.metadata.serviceType)
            @Suppress("UNCHECKED_CAST")
            val type = operation.javaClass.getMethod("planResourceType").invoke(operation) as ResourceType<Any>
            val library = operation.javaClass.getMethod("resourceLibrary").invoke(operation) as ResourceLibrary
            fun value(name: String): Any = requireNotNull(type.codec).decode(
                """{"schemaRevision":1,"displayName":"$name","checkIds":["app-uid"],"notes":""}""".encodeToByteArray())
            val original = (library.create(type, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(value("before migration")))
                as ResourceMutationResult.Committed).record
            val frozen = (library.snapshot<PlanHeading>(original.ref) as ResourceReadResult.Value).value
            val migrated = bootstrap.migrateResources(installation, "diagnose.plan-to-legacy")
            assertEquals(migrated.toString(), PluginMigrationTerminalStatus.COMMITTED, migrated.status)
            val contract = ResourceContractId("${type.id}.legacy")
            val migratedRef = original.ref.copy(revision = original.ref.revision + 1, contract = contract)
            assertEquals("before migration", (library.read<PlanHeading>(migratedRef) as ResourceReadResult.Value).value.displayName)
            assertEquals(PluginMigrationTerminalStatus.ALREADY_COMMITTED,
                bootstrap.migrateResources(installation, "diagnose.plan-to-legacy").status)
            val compatible = type.copy(defaultContract = contract, acceptedContracts = type.acceptedContracts + contract)
            var release: java.nio.file.Path? = null
            val racing = async(kotlinx.coroutines.Dispatchers.Default) {
                bootstrap.migrateResources(installation, "diagnose.plan-stale")
            }
            try {
                val gate = withTimeout(10_000) {
                    var path: File? = null
                    while (path == null) {
                        check(!racing.isCompleted) { "Migration ended before its capture gate: ${racing.await()}" }
                        path = root.walkTopDown().singleOrNull { it.isFile && it.name == "migration-gate" }
                        if (path == null) kotlinx.coroutines.delay(10)
                    }
                    path.toPath()
                }
                release = gate.resolveSibling("migration-release")
                val updated = (library.update(compatible, ResourceUpdateRequest(migratedRef, migratedRef.revision,
                    value("concurrent update"))) as ResourceMutationResult.Committed).record
                Files.write(requireNotNull(release), byteArrayOf(1))
                val result = withTimeout(10_000) { racing.await() }
                assertEquals(result.toString(), PluginMigrationTerminalStatus.STALE, result.status)
                val current = library.query(compatible).single { it.ref.id == original.ref.id }
                assertEquals(updated.ref, current.ref)
                assertEquals("concurrent update", (library.read<PlanHeading>(updated.ref) as ResourceReadResult.Value).value.displayName)
                assertEquals("before migration", frozen.read().displayName)
                assertEquals("before migration", (library.read<PlanHeading>(original.ref) as ResourceReadResult.Value).value.displayName)
                assertEquals(updated.digest, current.digest)
            } finally {
                release?.let { Files.write(it, byteArrayOf(1)) }
                racing.cancel()
                racing.join()
            }
        } finally {
            runtime?.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun resourceBindingsUseExactMatcherAndPreserveCommitsAfterHookFailure() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-resource-bindings-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val runtimes = mutableListOf<PluginRuntimeSet>()
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.codecBinding" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-resource-bindings"

            fun publication(id: String): StandardPublicationRef {
                val item = (bundle.state as DeclarationCatalogState.Available).declarations.single { it.id == id && it.publication != null }
                return StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                    item.kind, item.id, requireNotNull(item.publication).publicationId)
            }
            fun open(suffix: String, matcher: String? = null): Any {
                val id = "$domain-$suffix"
                val selections = matcher?.let {
                    listOf(StandardCallerSelection(caller, "extension-point", "diagnose.boundMatcher", publication(it)))
                }.orEmpty()
                manager.putStandardDomain(StandardDomainRecord(id, ExecutionDomain.APP_UID, setOf(installation), caller,
                    selections = selections), 0)
                val prepared = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Resource bindings must stay local") })
                    .prepareCaller(id)
                runtimes += prepared.runtime
                return prepared.create(prepared.plan.caller.metadata.serviceType)
            }
            suspend fun invoke(operation: Any, method: String, parameter: Any): Any? = suspendCoroutineUninterceptedOrReturn { continuation ->
                val type = if (parameter is Boolean) Boolean::class.javaPrimitiveType else String::class.java
                try { operation.javaClass.getMethod(method, type, Continuation::class.java).invoke(operation, parameter, continuation) }
                catch (failure: InvocationTargetException) { throw failure.targetException }
            }
            suspend fun records(operation: Any): Int = suspendCoroutineUninterceptedOrReturn { continuation ->
                try { operation.javaClass.getMethod("boundRecordCount", Continuation::class.java).invoke(operation, continuation) }
                catch (failure: InvocationTargetException) { throw failure.targetException }
            }
            @Suppress("UNCHECKED_CAST")
            fun counts(operation: Any) = operation.javaClass.getMethod("bindingCounts").invoke(operation) as List<Int>
            val ambiguous = open("ambiguous")
            val before = records(ambiguous)
            val failure = runCatching { invoke(ambiguous, "roundTripWithHooks", false) }.exceptionOrNull()
            assertTrue("Expected exact matcher selection failure: $failure", failure != null &&
                generateSequence(failure) { it.cause }.any { it.message.orEmpty().contains("AmbiguousExtensionSelection") })
            assertEquals(List(6) { 0 }, counts(ambiguous))
            assertEquals(before, records(ambiguous))
            val accepted = open("accepted", "diagnose.matcher.accept")
            for (failAfterCommit in listOf(false, true)) {
                val previous = records(accepted)
                val result = invoke(accepted, "roundTripWithHooks", failAfterCommit) as List<*>
                assertTrue((result[0] as String).startsWith("normalized:"))
                assertTrue((result[1] as String).startsWith("primary:"))
                assertEquals(previous + 1, records(accepted))
            }
            val acceptedCounts = counts(accepted)
            assertTrue(acceptedCounts[0] > 0)
            assertEquals(0, acceptedCounts[1])
            assertEquals(2, acceptedCounts[2])
            assertEquals(0, acceptedCounts[3])
            assertEquals(2, acceptedCounts[4])
            assertEquals(2, acceptedCounts[5])
            val rejected = open("rejected", "diagnose.matcher.reject")
            val existing = records(rejected)
            assertEquals(listOf("RESOURCE_MATCH_REJECTED"), invoke(rejected, "roundTripWithHooks", false))
            assertEquals(existing, records(rejected))
            assertEquals(listOf(0, 1, 0, 1, 1, 0), counts(rejected))
            val undeclared = open("undeclared")
            val unsupported = runCatching { invoke(undeclared, "roundTrip", "diagnose.bound.undeclared") }.exceptionOrNull()
            assertTrue("Runtime support must not bypass static admission: $unsupported", unsupported != null &&
                generateSequence(unsupported) { it.cause }.any { it.message.orEmpty().contains("UnsupportedResourceContract") })
            assertEquals(listOf(0, 0, 0, 0, 0), undeclared.javaClass.getMethod("counts").invoke(undeclared))
        } finally {
            runtimes.asReversed().forEach { it.close() }
            root.deleteRecursively()
        }
    }

    @Test
    fun dataImportAndExporterFailuresPreserveSourcesAndReportExactFacts() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-data-failures-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        var runtime: PluginRuntimeSet? = null
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-data-failures"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Data admission must stay local") })
                .prepareCaller(domain)
            runtime = captured.runtime

            var beforeExport: (suspend () -> Unit)? = null
            var importMode = "normal"
            var exportMode = "normal"
            var importBytes = "immutable input".encodeToByteArray()
            var importOpens = 0
            var exportOpens = 0
            var output = java.io.ByteArrayOutputStream()
            val io = object : PluginDataIo {
                override suspend fun openImport(request: PluginDataImportRequest): ArtifactReader? {
                    importOpens++
                    when (importMode) {
                        "dismiss" -> return null
                        "open-failure" -> error("Diagnose import open failure")
                        "cancel" -> throw kotlinx.coroutines.CancellationException("Diagnose import cancellation")
                    }
                    val input = importBytes.inputStream()
                    return object : ArtifactReader {
                        override val size = importBytes.size.toLong()
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            if (importMode == "read-failure") error("Diagnose import read failure")
                            return input.read(buffer, offset, length)
                        }
                        override fun close() = input.close()
                    }
                }
                override suspend fun openExport(request: PluginDataExportRequest): PluginDataExportTarget {
                    exportOpens++
                    beforeExport?.invoke()
                    beforeExport = null
                    when (exportMode) {
                        "open-failure" -> error("Diagnose export open failure")
                        "cancel" -> throw kotlinx.coroutines.CancellationException("Diagnose export cancellation")
                    }
                    output = java.io.ByteArrayOutputStream()
                    return PluginDataExportTarget("diagnose://export", object : org.lsposed.lsprivilege.plugin.api.ArtifactWriter {
                        override fun write(buffer: ByteArray, offset: Int, length: Int) {
                            if (exportMode == "partial") {
                                if (length > 0) output.write(buffer, offset, 1)
                                error("Diagnose partially written destination")
                            }
                            output.write(buffer, offset, length)
                        }
                        override fun finish() = output.size().toLong()
                        override fun close() = Unit
                    })
                }
            }
            val legacyBytes = "original legacy Artifact bytes".encodeToByteArray()
            val legacy = context.noBackupFilesDir.toPath().resolve("plugin-runtime/plugin-data/objects/artifact")
                .resolve("${dataSha256(legacyBytes)}.blob")
            Files.createDirectories(legacy.parent)
            Files.write(legacy, legacyBytes)
            val legacyFailure = assertThrows(IllegalArgumentException::class.java) { captured.runtime.openDataRuntime(io) }
            assertTrue(legacyFailure.message.orEmpty().contains("legacy data"))
            assertArrayEquals(legacyBytes, Files.readAllBytes(legacy))
            Files.delete(legacy)
            captured.runtime.openDataRuntime(io).use { data ->
                val kind = "diagnose.import-failure"
                suspend fun import() = data.imports.import(PluginDataImportRequest(kind, null), "input.bin", "application/octet-stream")
                for (mode in listOf("dismiss", "open-failure", "read-failure", "cancel")) {
                    importMode = mode
                    val result = runCatching { import() }
                    when (mode) {
                        "dismiss" -> assertEquals(ArtifactImportResult.Cancelled, result.getOrThrow())
                        "cancel" -> assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
                        else -> {
                            val failed = result.getOrThrow() as ArtifactImportResult.Failed
                            if (mode == "open-failure") assertEquals("ARTIFACT_IMPORT_SOURCE_OPEN_FAILED", failed.code)
                        }
                    }
                    assertTrue(data.artifacts.observe(kind).first().isEmpty())
                }
                importMode = "normal"
                val exporter = captured.plan.providers.single {
                    it.exactReference.extensionPointId == "lsprivilege.exporter"
                }.exactReference
                val missing = exporter.copy(extensionId = "diagnose.missing-exporter")
                val opensBefore = importOpens
                val unadmitted = data.imports.import(PluginDataImportRequest(kind, missing), "input.bin", "application/octet-stream")
                    as ArtifactImportResult.Failed
                assertEquals("ARTIFACT_IMPORTER_NOT_ADMITTED", unadmitted.code)
                assertEquals(opensBefore, importOpens)
                assertTrue(data.artifacts.observe(kind).first().isEmpty())
                val ref = (import() as ArtifactImportResult.Committed).ref
                val stored = data.artifacts.observe(kind).first().single()
                assertEquals(importBytes.size.toLong(), stored.size)
                assertEquals(org.lsposed.lsprivilege.plugin.api.ArtifactRetention.PERSISTENT, stored.retention)
                assertTrue(stored.available)
                suspend fun readSource(): ByteArray = data.artifacts.open(ref).use { reader ->
                    val out = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(7)
                    while (true) {
                        val count = reader.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        out.write(buffer, 0, count)
                    }
                    out.toByteArray()
                }
                for (mode in listOf("partial", "open-failure", "cancel")) {
                    exportMode = mode
                    val result = runCatching { data.exports.exportArtifact(ref) }
                    if (mode == "cancel") assertTrue(result.exceptionOrNull() is kotlinx.coroutines.CancellationException)
                    else {
                        val fact = result.getOrThrow()
                        assertEquals(ExportStatus.FAILED, fact.status)
                        assertEquals(0L, fact.bytesWritten)
                        assertEquals(mode == "partial", fact.partial)
                        assertEquals(if (mode == "partial") "EXPORT_INFRASTRUCTURE_FAILED" else "EXPORT_DESTINATION_OPEN_FAILED", fact.failureCode)
                        if (mode == "partial") {
                            assertEquals(1, output.size())
                            assertEquals("diagnose://export", fact.destinationFact)
                        }
                    }
                    assertArrayEquals(importBytes, readSource())
                }
                exportMode = "normal"
                val exporterClass = captured.runtime.contribution(exporter, org.lsposed.lsprivilege.plugin.api.Exporter::class.java).javaClass
                val finish = exporterClass.getField("finishSink")
                val adjustment = exporterClass.getField("reportedLengthAdjustment")
                try {
                    finish.setBoolean(null, false)
                    val unfinished = data.exports.exportArtifact(ref, exporter)
                    assertEquals("EXPORT_SINK_NOT_FINISHED", unfinished.failureCode)
                    assertEquals(ExportStatus.FAILED, unfinished.status)
                    finish.setBoolean(null, true)
                    adjustment.setLong(null, 1)
                    val wrongLength = data.exports.exportArtifact(ref, exporter)
                    assertEquals("EXPORT_LENGTH_MISMATCH", wrongLength.failureCode)
                    assertEquals(ExportStatus.FAILED, wrongLength.status)
                    val before = exportOpens
                    assertEquals("EXPORTER_NOT_ADMITTED", data.exports.exportArtifact(ref, missing).failureCode)
                    assertEquals(before, exportOpens)
                    assertArrayEquals(importBytes, readSource())
                } finally {
                    finish.setBoolean(null, true)
                    adjustment.setLong(null, 0)
                }
                val success = data.exports.exportRunResult("diagnose-run", "report", ref, exporter)
                assertEquals(ExportStatus.COMPLETED, success.status)
                assertEquals("run:diagnose-run:report", success.sourceIdentity)
                assertEquals(exporter, success.exporterIdentity)
                assertArrayEquals("Diagnose report\n".encodeToByteArray() + importBytes, output.toByteArray())
                data.artifacts.open(ref).use { reader ->
                    assertEquals(org.lsposed.lsprivilege.plugin.api.ArtifactDeleteResult.Deleted, data.artifacts.delete(ref))
                    val retained = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(7)
                    while (true) {
                        val count = reader.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        retained.write(buffer, 0, count)
                    }
                    assertArrayEquals(importBytes, retained.toByteArray())
                }
                assertTrue(data.artifacts.delete(ref) is org.lsposed.lsprivilege.plugin.api.ArtifactDeleteResult.Missing)
                val operation = captured.create(captured.plan.caller.metadata.serviceType)
                val library = operation.javaClass.getMethod("resourceLibrary").invoke(operation) as ResourceLibrary
                @Suppress("UNCHECKED_CAST")
                val type = operation.javaClass.getMethod("planResourceType").invoke(operation) as ResourceType<Any>
                importBytes = """{"schemaRevision":1,"displayName":"frozen export","checkIds":["app-uid"],"notes":""}""".encodeToByteArray()
                val imported = data.importResource(PluginDataImportRequest(type.id, null, sourceContract = type.defaultContract),
                    library, type, "plan.json", "application/json") as PlatformResourceImportResult.Completed<Any>
                val record = (imported.mutation as ResourceMutationResult.Committed).record
                val origin = record.origin as org.lsposed.lsprivilege.plugin.api.ResourceOrigin.ExternalImport
                assertEquals("plan.json", origin.originalName)
                assertEquals("application/json", origin.mediaType)
                assertEquals(dataSha256(importBytes), origin.digest)
                val frozenBytes = library.freeze(record.ref).bytes
                beforeExport = {
                    assertEquals(ResourceDeleteResult.Deleted, library.delete(record.ref, record.ref.revision))
                }
                val resourceFact = data.exports.exportResource(library, record.ref, exporter, "plan.json")
                assertEquals(ExportStatus.COMPLETED, resourceFact.status)
                assertEquals("resource:${record.ref.id}:${record.ref.revision}:CURRENT_CONTENT:${record.ref.contract}:${record.digest}",
                    resourceFact.sourceIdentity)
                assertEquals(exporter, resourceFact.exporterIdentity)
                assertArrayEquals("Diagnose report\n".encodeToByteArray() + frozenBytes, output.toByteArray())
                assertTrue(library.read(type, record.ref, record.ref.revision) is ResourceReadResult.Missing)
                importBytes = ByteArray(0)
                val empty = (import() as ArtifactImportResult.Committed).ref
                val emptyRecord = data.artifacts.observe(kind).first().single { it.ref == empty }
                assertEquals(0L, emptyRecord.size)
                assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", empty.digest)
                data.artifacts.open(empty).use { assertEquals(-1, it.read(ByteArray(1), 0, 1)) }
            }
        } finally {
            runtime?.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun artifactViewsShareExactRecordsAndPreserveInFlightPublication() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-artifact-views-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val runtimes = mutableListOf<PluginRuntimeSet>()
        val dataViews = mutableListOf<PluginDataRuntime>()
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-artifact-views"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Data admission must stay local") })
                .prepareCaller(domain)
            runtimes += captured.runtime

            val io = object : PluginDataIo {
                override suspend fun openImport(request: PluginDataImportRequest): ArtifactReader? = error("Unexpected import UI")
                override suspend fun openExport(request: PluginDataExportRequest): PluginDataExportTarget? = error("Unexpected export UI")
            }
            val first = captured.runtime.openDataRuntime(io).also(dataViews::add)
            val kind = "diagnose.shared-artifact"
            val changes = kotlinx.coroutines.channels.Channel<List<org.lsposed.lsprivilege.plugin.api.ArtifactRecord>>(1)
            val observer = launch {
                first.artifacts.observe(kind).collect { changes.send(it) }
            }
            val releaseRead = java.util.concurrent.CountDownLatch(1)
            val enteredRead = kotlinx.coroutines.CompletableDeferred<Unit>()
            val bytes = "publication remains owned while another runtime opens".encodeToByteArray()
            val ingest = async(kotlinx.coroutines.Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
                first.artifacts.ingest(kind, "shared.bin", "application/octet-stream", object : ReadablePayload {
                    override fun open(): ArtifactReader = object : ArtifactReader {
                        override val size = bytes.size.toLong()
                        private var position = 0
                        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                            enteredRead.complete(Unit)
                            check(releaseRead.await(10, java.util.concurrent.TimeUnit.SECONDS)) { "Timed out opening second runtime" }
                            if (position == bytes.size) return -1
                            val count = minOf(length, bytes.size - position)
                            bytes.copyInto(buffer, offset, position, position + count)
                            position += count
                            return count
                        }
                        override fun close() = Unit
                    }
                })
            }
            try {
                assertTrue(withTimeout(10_000) { changes.receive() }.isEmpty())
                ingest.start()
                withTimeout(10_000) { enteredRead.await() }
                val secondCapture = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Artifact CRUD must stay local") })
                    .prepareCaller(domain)
                runtimes += secondCapture.runtime
                val second = secondCapture.runtime.openDataRuntime(io).also(dataViews::add)
                assertTrue(second.artifacts.observe(kind).first().isEmpty())
                releaseRead.countDown()
                val ref = (withTimeout(10_000) { ingest.await() } as ArtifactIngestResult.Committed).ref
                assertEquals(ref, withTimeout(10_000) { changes.receive() }.single().ref)
                assertEquals(ref, second.artifacts.observe(kind).first().single().ref)
                val forged = ref.copy(digest = "0".repeat(64))
                assertTrue(second.artifacts.pin(forged, true) is org.lsposed.lsprivilege.plugin.api.ArtifactPinResult.Conflict)
                assertTrue(second.artifacts.delete(forged) is org.lsposed.lsprivilege.plugin.api.ArtifactDeleteResult.Conflict)
                assertEquals(org.lsposed.lsprivilege.plugin.api.ArtifactRetention.PERSISTENT,
                    first.artifacts.observe(kind).first().single().retention)
                val pinned = second.artifacts.pin(ref, true) as org.lsposed.lsprivilege.plugin.api.ArtifactPinResult.Updated
                assertEquals(ref, pinned.record.ref)
                assertEquals(org.lsposed.lsprivilege.plugin.api.ArtifactRetention.PINNED,
                    withTimeout(10_000) { changes.receive() }.single().retention)
                second.artifacts.open(ref).use { reader ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(17)
                    while (true) {
                        val count = reader.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    assertArrayEquals(bytes, output.toByteArray())
                }
                assertEquals(org.lsposed.lsprivilege.plugin.api.ArtifactDeleteResult.Deleted, second.artifacts.delete(ref))
                assertTrue(withTimeout(10_000) { changes.receive() }.isEmpty())
            } finally {
                releaseRead.countDown()
                ingest.cancel()
                ingest.join()
                observer.cancel()
                observer.join()
                changes.close()
            }
        } finally {
            dataViews.asReversed().forEach { it.close() }
            runtimes.asReversed().forEach { it.close() }
            root.deleteRecursively()
        }
    }

    @Test
    fun dataCoordinatorsRetainPendingWorkAndRejectAfterExplicitClose() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-data-owner-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        var runtime: PluginRuntimeSet? = null
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-data-owner"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Data admission must stay local") })
                .prepareCaller(domain)
            runtime = captured.runtime
            val operation = captured.create(captured.plan.caller.metadata.serviceType)
            @Suppress("UNCHECKED_CAST")
            val type = operation.javaClass.getMethod("planResourceType").invoke(operation) as ResourceType<Any>
            val library = operation.javaClass.getMethod("resourceLibrary").invoke(operation) as ResourceLibrary
            val value = requireNotNull(type.codec).decode(
                """{"schemaRevision":1,"displayName":"pending export","checkIds":["app-uid"],"notes":""}""".encodeToByteArray())
            val record = (library.create(type, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(value))
                as ResourceMutationResult.Committed).record
            val importEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            val exportEntered = kotlinx.coroutines.CompletableDeferred<Unit>()
            var importCalls = 0
            var exportCalls = 0
            val io = object : PluginDataIo {
                override suspend fun openImport(request: PluginDataImportRequest): ArtifactReader? {
                    importCalls++
                    importEntered.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
                override suspend fun openExport(request: PluginDataExportRequest): PluginDataExportTarget? {
                    exportCalls++
                    exportEntered.complete(Unit)
                    kotlinx.coroutines.awaitCancellation()
                }
            }
            captured.runtime.openDataRuntime(io).use { data ->
                val imports = data.imports
                val exports = data.exports
                val pendingImport = async {
                    imports.import(PluginDataImportRequest("diagnose.pending", null), "pending.bin", "application/octet-stream")
                }
                try {
                    withTimeout(10_000) { importEntered.await() }
                    assertThrows(PluginDataBusyException::class.java) { data.close() }
                } finally {
                    pendingImport.cancel()
                    pendingImport.join()
                }
                val pendingExport = async { exports.exportResource(library, record.ref) }
                try {
                    withTimeout(10_000) { exportEntered.await() }
                    assertThrows(PluginDataBusyException::class.java) { data.close() }
                } finally {
                    pendingExport.cancel()
                    pendingExport.join()
                }
                assertTrue(library.read(type, record.ref, record.ref.revision) is ResourceReadResult.Value)
                data.close()
                val lateImport = runCatching {
                    imports.import(PluginDataImportRequest("diagnose.pending", null), "late.bin", "application/octet-stream")
                }.exceptionOrNull()
                val lateExport = runCatching { exports.exportResource(library, record.ref) }.exceptionOrNull()
                val lateArtifactExport = runCatching {
                    exports.exportArtifact(org.lsposed.lsprivilege.plugin.api.ArtifactRef("missing", "diagnose.pending", "0".repeat(64)))
                }.exceptionOrNull()
                assertTrue(lateImport is IllegalStateException)
                assertTrue(lateExport is IllegalStateException)
                assertTrue(lateArtifactExport is IllegalStateException)
                assertEquals(1, importCalls)
                assertEquals(1, exportCalls)
            }
        } finally {
            runtime?.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun resourceViewsShareRevisionsAndPreserveExactContractIdentity() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-resource-reopen-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val runtimes = mutableListOf<PluginRuntimeSet>()
        try {
            val manager = PluginManager(store, androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            val domain = "diagnose-resource-reopen"
            manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            fun open(): Pair<ResourceLibrary, ResourceType<Any>> {
                val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Resource CRUD must stay local") })
                    .prepareCaller(domain)
                runtimes += captured.runtime
                val operation = captured.create(captured.plan.caller.metadata.serviceType)
                @Suppress("UNCHECKED_CAST")
                val type = operation.javaClass.getMethod("planResourceType").invoke(operation) as ResourceType<Any>
                return (operation.javaClass.getMethod("resourceLibrary").invoke(operation) as ResourceLibrary) to type
            }
            fun value(type: ResourceType<Any>, name: String): Any = requireNotNull(type.codec).decode(
                """{"schemaRevision":1,"displayName":"$name","checkIds":["app-uid"],"notes":""}""".encodeToByteArray())
            fun name(value: Any) = value.javaClass.getMethod("getDisplayName").invoke(value) as String
            val (first, firstType) = open()
            val original = (first.create(firstType, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(value(firstType, "first")))
                as ResourceMutationResult.Committed).record
            val resourceRoot = store.resolve("plugin-resources")
                .resolve(installation.featureId.groupId).resolve(installation.featureId.artifactId)
            val database = DataDatabaseHandle.acquire(resourceRoot.resolve("catalog/resources.db"))
            val objects = try { HostObjectStore(resourceRoot.resolve("object-store"), database) } finally { database.release() }
            val inFlight = objects.ingest("diagnose-in-flight", "in-flight".byteInputStream(), 1024)
            val (second, secondType) = try {
                open().also {
                    objects.open(inFlight.ref).use { input ->
                        assertArrayEquals("in-flight".encodeToByteArray(), input.readBytes())
                    }
                }
            } finally { inFlight.close() }
            val another = (second.create(secondType, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(value(secondType, "another")))
                as ResourceMutationResult.Committed).record
            val expectedIds = setOf(original.ref.id, another.ref.id)
            listOf(first to firstType, second to secondType).forEach { (library, type) ->
                assertTrue(library.query(type).map { it.ref.id }.containsAll(expectedIds))
            }
            val updated = (first.update(firstType, ResourceUpdateRequest(original.ref, original.ref.revision,
                value(firstType, "updated"))) as ResourceMutationResult.Committed).record
            assertEquals(2L, updated.ref.revision)
            assertTrue(first.update(firstType, ResourceUpdateRequest(updated.ref, 3, value(firstType, "lost")))
                is ResourceMutationResult.Conflict)
            val (reopened, reopenedType) = open()
            assertEquals("first", name((reopened.read(reopenedType, original.ref, original.ref.revision) as ResourceReadResult.Value).value))
            assertEquals("updated", name((reopened.read(reopenedType, updated.ref, updated.ref.revision) as ResourceReadResult.Value).value))
            val alternate = ResourceContractId("${firstType.id}.legacy")
            val compatible = firstType.copy(acceptedContracts = firstType.acceptedContracts + alternate)
            val unsupported = ResourceContractId("diagnose.unsupported")
            val ignored = value(firstType, "must-not-publish")
            val codec = requireNotNull(firstType.codec)
            val invocations = codec.javaClass.getMethod("getCodecInvocations").invoke(codec) as java.util.concurrent.atomic.AtomicInteger
            val beforeCalls = invocations.get()
            val beforeRecords = first.query(compatible)
            assertEquals(ResourceMutationResult.UnsupportedContract(unsupported),
                first.create(compatible, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(ignored, contract = unsupported)))
            assertEquals(beforeCalls, invocations.get())
            assertEquals(beforeRecords, first.query(compatible))
            val legacy = (first.create(compatible, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(
                value(firstType, "legacy"), contract = alternate)) as ResourceMutationResult.Committed).record
            assertEquals(alternate, legacy.ref.contract)
            assertTrue(first.freeze(legacy.ref).bytes.decodeToString().startsWith("legacy:"))
            assertEquals("legacy", name((reopened.read(compatible, legacy.ref, legacy.ref.revision) as ResourceReadResult.Value).value))
            val forged = updated.ref.copy(contract = alternate)
            assertTrue(first.read(compatible, forged, forged.revision) is ResourceReadResult.Missing)
            assertTrue(first.update(compatible, ResourceUpdateRequest(forged, forged.revision, value(firstType, "forged")))
                is ResourceMutationResult.Missing)
            assertTrue(first.copyAndUpdate(compatible, forged, value(firstType, "forged-copy")) is ResourceMutationResult.Missing)
            assertTrue(first.delete(forged, forged.revision) is ResourceDeleteResult.Missing)
            assertTrue(runCatching { first.freeze(forged) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals("updated", name((first.read(firstType, updated.ref, updated.ref.revision) as ResourceReadResult.Value).value))
            val copied = (second.copyAndUpdate(secondType, updated.ref, value(secondType, "copy"))
                as ResourceMutationResult.Committed).record
            assertTrue(copied.ref.id != updated.ref.id)
            assertEquals(org.lsposed.lsprivilege.plugin.api.ResourceOrigin.Derived(updated.ref, null), copied.origin)
            val frozen = (first as HostResourceExportSnapshots).freezeForExport(original.ref, "original.json")
            try {
                assertEquals(ResourceDeleteResult.Deleted, second.delete(updated.ref, updated.ref.revision))
                assertTrue(first.read(firstType, original.ref, original.ref.revision) is ResourceReadResult.Missing)
                assertTrue(first.read(firstType, updated.ref, updated.ref.revision) is ResourceReadResult.Missing)
                frozen.payload.open().use { reader ->
                    frozen.close()
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(1024)
                    while (true) {
                        val count = reader.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    assertEquals("first", name(requireNotNull(firstType.codec).decode(output.toByteArray())))
                }
                assertEquals("copy", name((reopened.read(reopenedType, copied.ref, copied.ref.revision) as ResourceReadResult.Value).value))
                val ids = reopened.query(reopenedType).map { it.ref.id }.toSet()
                assertTrue(original.ref.id !in ids)
                assertTrue(ids.containsAll(setOf(another.ref.id, copied.ref.id)))
            } finally { frozen.close() }
        } finally {
            runtimes.asReversed().forEach { runCatching(it::close) }
            root.deleteRecursively()
        }
    }


    @Test
    fun providerDomainsRestoreExactInstallationsAndNeverFallback() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-provider-domains-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store, androidPluginHostCompatibility())
        val noContainer = PluginRunLauncher { error("Provider preparation must not launch a Container") }
        fun identity(distribution: InstalledPluginDistribution) =
            InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
        fun publication(distribution: InstalledPluginDistribution, point: String): StandardPublicationRef {
            val (bundle, declaration) = distribution.declarationCatalog.single().bundles.flatMap { bundle ->
                (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
            }.single { (_, declaration) -> declaration.kind == "contribution" && declaration.contract?.id == point }
            return StandardPublicationRef(identity(distribution), standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
        }
        fun selected(session: Any) = session.javaClass.getDeclaredField("selected").apply { isAccessible = true }.get(session)
        fun count(runtime: PluginRuntimeSet, route: StandardProviderRoutes, name: String): Int {
            val counters = runtime.modules.loader(route.metadata.location)
                .loadClass("org.lsposed.lsprivilege.firstparty.diagnose.planprovider.DefaultDiagnosePlanProvider")
                .getDeclaredField("${name}ByInstallation").apply { isAccessible = true }.get(null) as Map<*, *>
            val installation = route.publication.installation
            val key = "${installation.featureId}@${installation.archiveSha256}"
            return (counters[key] as? java.util.concurrent.atomic.AtomicInteger)?.get() ?: 0
        }
        try {
            val distributions = listOf("diagnose-1.0.0", "diagnose-plan-provider-1.0.0", "diagnose-plan-provider-2.0.0").map { name ->
                val archive = root.resolve("$name.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/$name-android.zip"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                    PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            val visible = distributions.map(::identity).toSet()
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            val attack = publication(distributions.first(), "lsprivilege.attack")
            val providers = distributions.drop(1).map { publication(it, "diagnose.planProviders") }
            val domains = providers.mapIndexed { index, provider ->
                val domain = "diagnose-provider-domain-$index"
                manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, visible, attack,
                    selections = listOf(StandardCallerSelection(attack, "extension-point", "diagnose.planProviders", provider))), 0)
                domain
            }
            repeat(2) {
                domains.zip(providers).forEach { (domain, expectedProvider) ->
                    val reopened = PluginManager(store, androidPluginHostCompatibility())
                    val stored = (reopened.standardDomain(domain) as StandardDomainDiagnostic.Valid).stored
                    assertEquals(expectedProvider, stored.record.selections.single().implementation)
                    val captured = AndroidPluginHostBootstrap(context, noContainer).prepareCaller(domain)
                    captured.runtime.use { runtime ->
                        val route = captured.plan.providers.single { it.publication == expectedProvider }
                        assertEquals(0, count(runtime, route, "constructionCount"))
                        runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver)).use { data ->
                            runtime.openAttackHost(data, runtime.runCoordinator(data, root.toPath().resolve("runs"), noContainer),
                                domain, ExecutionDomain.APP_UID).use { host ->
                                host.open(captured.plan.caller.exactReference).use { handle ->
                                    handle.prepareProvider("diagnose.planProviders")
                                    assertEquals(1, count(runtime, route, "constructionCount"))
                                    assertEquals(1, count(runtime, route, "prepareCount"))
                                    val unselected = captured.plan.providers.single {
                                        it.publication in providers && it.publication != expectedProvider
                                    }
                                    assertEquals(0, count(runtime, unselected, "constructionCount"))
                                    assertEquals(0, count(runtime, unselected, "prepareCount"))
                                    val ref = selected(handle.session) as ResourceRef<*>
                                    val definition = runtime.contribution(route.exactReference, org.lsposed.lsprivilege.plugin.api.ProviderDefinition::class.java)
                                    @Suppress("UNCHECKED_CAST")
                                    val type = definition.resourceType as ResourceType<Any>
                                    runtime.contextForAttack(captured.plan.caller.exactReference).use { callerContext ->
                                        val record = callerContext.resourceLibrary.query(type).single { it.ref == ref }
                                        assertEquals(org.lsposed.lsprivilege.plugin.api.ResourceOrigin.Provider(route.exactReference), record.origin)
                                        val read = callerContext.resourceLibrary.read(type, record.ref, record.ref.revision) as ResourceReadResult.Value
                                        val name = read.value.javaClass.getMethod("getDisplayName").invoke(read.value) as String
                                        assertTrue(name.startsWith("Default checks [${expectedProvider.installation.featureId.version}] "))
                                    }
                                }
                            }
                        }
                    }
                    assertEquals(stored.revision, (reopened.standardDomain(domain) as StandardDomainDiagnostic.Valid).stored.revision)
                }
            }
            manager.requestFeatureUninstall(identity(distributions[1]))
            val captured = AndroidPluginHostBootstrap(context, noContainer).prepareCaller(domains.first())
            captured.runtime.use { runtime ->
                val remaining = captured.plan.providers.single { it.publication == providers.last() }
                runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver)).use { data ->
                    runtime.openAttackHost(data, runtime.runCoordinator(data, root.toPath().resolve("runs"), noContainer),
                        domains.first(), ExecutionDomain.APP_UID).use { host ->
                        host.open(captured.plan.caller.exactReference).use { handle ->
                            val error = runCatching { handle.prepareProvider("diagnose.planProviders") }.exceptionOrNull()
                            assertTrue(error?.message.orEmpty().contains("SelectedPublicationUnavailable"))
                            assertEquals(null, selected(handle.session))
                            assertEquals(0, count(runtime, remaining, "constructionCount"))
                            assertEquals(0, count(runtime, remaining, "prepareCount"))
                        }
                    }
                }
            }
            val unchanged = (manager.standardDomain(domains.first()) as StandardDomainDiagnostic.Valid).stored
            assertEquals(1L, unchanged.revision)
            assertEquals(providers.first(), unchanged.record.selections.single().implementation)
            assertEquals(visible, unchanged.record.visibleFeatures)
        } finally { root.deleteRecursively() }
    }


    @Test
    fun attackDiscoveryPreservesExplicitDomainSelection() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-discovery-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir(): File = root.resolve("code-cache").apply { mkdirs() }
        }
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
        val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Discovery must not launch a Container") })
        val domain = "default-app-uid"
        val visible = linkedSetOf<InstalledFeatureIdentity>()
        var revision = manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, visible), 0).revision
        try {
            val unavailable = bootstrap.openPreparedHost() as PluginHostBootstrapState.Unavailable
            assertTrue(unavailable.reason.startsWith("CALLER_NOT_SELECTED:"))
            assertEquals(revision, (manager.standardDomain(domain) as StandardDomainDiagnostic.Valid).stored.revision)
            listOf("1.0.0", "2.0.0").forEachIndexed { index, version ->
                val archive = root.resolve("diagnose-$version.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-$version-android.zip"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                    PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
                val identity = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
                visible += identity
                manager.setFeatureGloballyEnabled(identity, true)
                val bundle = distribution.declarationCatalog.single().bundles.single()
                val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                    .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
                val caller = StandardPublicationRef(identity, standardId(bundle.bundleId), bundle.bundle.sha256,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
                revision = manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, visible, caller), revision).revision
                val opened = bootstrap.openPreparedHost() as PluginHostBootstrapState.NoAttackSelected
                opened.runtime.use { host ->
                    val entries = host.attacks.entries()
                    assertEquals(index + 1, entries.size)
                    assertEquals(entries.size, entries.map { it.exactRef }.distinct().size)
                    assertEquals(null, host.activation)
                    entries.forEach { entry ->
                        val activation = host.attacks.defaultActivationRecord(entry.exactRef, domain, ExecutionDomain.APP_UID)
                        assertEquals(entry.exactRef, activation.attack)
                    }
                    val stored = (manager.standardDomain(domain) as StandardDomainDiagnostic.Valid).stored
                    assertEquals(revision, stored.revision)
                    assertEquals(caller, stored.record.caller)
                    assertEquals(visible, stored.record.visibleFeatures)
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    private class CancellingDocumentIo(private val delegate: AndroidPluginDocumentIo) : PluginDataIo by delegate {
        var cancelNextImport = false
        var cancelNextExport = false
        var importReads = 0
        var importClosed = false
        var exportWrites = 0
        var exportFinished = false
        var exportClosed = false

        override suspend fun openImport(request: PluginDataImportRequest): ArtifactReader? {
            val source = delegate.openImport(request) ?: return null
            if (!cancelNextImport) return source
            cancelNextImport = false
            val job = requireNotNull(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job])
            return object : ArtifactReader by source {
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                    val count = source.read(buffer, offset, length)
                    importReads++
                    job.cancel()
                    return count
                }
                override fun close() { source.close(); importClosed = true }
            }
        }

        override suspend fun openExport(request: PluginDataExportRequest): PluginDataExportTarget? {
            val target = delegate.openExport(request) ?: return null
            if (!cancelNextExport) return target
            cancelNextExport = false
            val job = requireNotNull(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job])
            return PluginDataExportTarget(target.destinationFact,
                object : org.lsposed.lsprivilege.plugin.api.ArtifactWriter by target.writer {
                    override fun write(buffer: ByteArray, offset: Int, length: Int) {
                        target.writer.write(buffer, offset, length)
                        exportWrites++
                        job.cancel()
                    }
                    override fun finish(): Long { exportFinished = true; return target.writer.finish() }
                    override fun close() { target.writer.close(); exportClosed = true }
                })
        }
    }

    data class PlanHeading(val displayName: String)
    private class ReleasedCaller(
        val product: java.util.concurrent.atomic.AtomicReference<Any?>,
        val loader: java.lang.ref.WeakReference<ClassLoader>,
        val collected: java.lang.ref.ReferenceQueue<ClassLoader>,
        val directory: File,
    )

    @Test
    fun ordinaryCallerKeepsMaterialUntilItsReferencesAreReleased() = runBlocking {
        assertCallerReclaimed(useResource = false)
    }

    @Test
    fun resourceCallerReleasesPrivateGenericTypesAndMaterial() = runBlocking {
        assertCallerReclaimed(useResource = true)
    }

    @Test
    fun ordinaryCodecBindingsFilterBeforeConstructionAndStayFrozen() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-codecs-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
        val runtimes = mutableListOf<PluginRuntimeSet>()
        try {
            fun install(name: String): InstalledPluginDistribution {
                val archive = root.resolve("$name.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/$name-1.0.0-android.zip"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                return manager.installDistribution(PathPluginArchiveSource(archive.toPath(), PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            val main = install("diagnose")
            val withUnknown = install("diagnose-plan-provider")
            fun identity(distribution: InstalledPluginDistribution) = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            fun publication(distribution: InstalledPluginDistribution, id: String): StandardPublicationRef {
                val (bundle, declaration) = distribution.declarationCatalog.single().bundles.flatMap { bundle ->
                    (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
                }.single { (_, declaration) -> declaration.id == id && declaration.publication != null }
                return StandardPublicationRef(identity(distribution), standardId(bundle.bundleId), bundle.bundle.sha256,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            }
            fun record(distribution: InstalledPluginDistribution, domain: String, selected: String?): StandardDomainRecord {
                val caller = publication(distribution, "diagnose.codecBinding")
                return StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(identity(distribution)), caller,
                    selections = selected?.let { listOf(StandardCallerSelection(caller, "extension-point", "diagnose.boundCodec",
                        publication(distribution, it))) }.orEmpty())
            }
            listOf(main, withUnknown).forEach { manager.setFeatureGloballyEnabled(identity(it), true) }
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Codec binding must not start a Container") })
            fun open(domain: String): Any {
                val captured = bootstrap.prepareCaller(domain)
                runtimes += captured.runtime
                return captured.create(captured.plan.caller.metadata.serviceType)
            }
            fun capture(distribution: InstalledPluginDistribution, domain: String, selected: String? = null): Any {
                manager.putStandardDomain(record(distribution, domain, selected), 0)
                return open(domain)
            }
            fun counts(operation: Any) = operation.javaClass.getMethod("counts").invoke(operation)
            suspend fun roundTrip(operation: Any, contract: String): String = suspendCoroutineUninterceptedOrReturn { continuation ->
                try {
                    operation.javaClass.getMethod("roundTrip", String::class.java, Continuation::class.java)
                        .invoke(operation, contract, continuation)
                } catch (error: InvocationTargetException) { throw error.targetException }
            }
            suspend fun fails(operation: Any, contract: String, code: String) {
                val failure = runCatching { roundTrip(operation, contract) }.exceptionOrNull()
                assertTrue("Expected $code, got $failure", failure != null && generateSequence(failure) { it.cause }
                    .any { it.message.orEmpty().contains(code) })
            }
            val unselected = capture(main, "codec-unselected")
            assertEquals(listOf(0, 0, 0, 0, 0), counts(unselected))
            fails(unselected, "diagnose.bound.shared", "AmbiguousExtensionSelection")
            assertEquals(listOf(0, 0, 0, 0, 0), counts(unselected))
            assertEquals("primary", roundTrip(unselected, "diagnose.bound.unique"))
            assertEquals(listOf(2, 0, 0, 1, 1), counts(unselected))

            val unsupported = capture(main, "codec-unsupported", "diagnose.codec.alternative")
            fails(unsupported, "diagnose.bound.unique", "UnsupportedResourceContract")
            assertEquals(listOf(0, 0, 0, 0, 0), counts(unsupported))
            val broken = capture(main, "codec-broken", "diagnose.codec.broken")
            fails(broken, "diagnose.bound.broken", "ResourceCodecSupportMismatch")
            assertEquals(listOf(0, 0, 1, 0, 0), counts(broken))

            val unknown = capture(withUnknown, "codec-unknown")
            fails(unknown, "diagnose.bound.unique", "ResourceCodecMetadataUnavailable")
            assertEquals(listOf(0, 0, 0, 0, 0), counts(unknown))
            val selected = capture(withUnknown, "codec-frozen", "diagnose.codec.alternative")
            assertEquals("alternative", roundTrip(selected, "diagnose.bound.shared"))
            val before = (manager.standardDomain("codec-frozen") as StandardDomainDiagnostic.Valid).stored
            manager.putStandardDomain(record(withUnknown, "codec-frozen", "diagnose.codec.primary"), before.revision)
            assertEquals("primary", roundTrip(open("codec-frozen"), "diagnose.bound.shared"))
            manager.setFeatureGloballyEnabled(identity(withUnknown), false)
            runtimes.forEach(PluginRuntimeSet::close)
            assertEquals("alternative", roundTrip(selected, "diagnose.bound.shared"))
        } finally {
            runtimes.asReversed().forEach { runCatching(it::close) }
            root.deleteRecursively()
        }
    }

    @Test
    fun resourceImportUsesSelectedConverterWithoutCallerFacts() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-converter-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        var runtime: PluginRuntimeSet? = null
        var data: PluginDataRuntime? = null
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val installed = manager.installDistribution(PathPluginArchiveSource(archive.toPath(), PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val identity = InstalledFeatureIdentity(installed.archiveSha256, installed.features.single().id)
            val bundle = installed.declarationCatalog.single().bundles.single()
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations.single { it.id == "diagnose.version" }
            val caller = StandardPublicationRef(identity, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(identity, true)
            manager.putStandardDomain(StandardDomainRecord("converter-import", ExecutionDomain.APP_UID, setOf(identity), caller), 0)
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Import must not start a Container") })
            val captured = bootstrap.prepareCaller("converter-import")
            runtime = captured.runtime
            val operation = captured.create(captured.plan.caller.metadata.serviceType)
            val view = PackageView(runtime, operation)
            val library = view.library()
            val legacy = ResourceContractId("org.lsposed.lsprivilege.firstparty.diagnose.plan.legacy")
            val type = view.type().let { it.copy(acceptedContracts = it.acceptedContracts + legacy) }
            val originalRecord = library.query(type).single()
            val raw = library.freeze(originalRecord.ref).bytes
            val converter = captured.plan.providers.single { it.exactReference.extensionPointId == "diagnose.planConverter" }.exactReference
            val io = AndroidPluginDocumentIo(context.contentResolver)
            val imports = captured.runtime.openDataRuntime(io).also { data = it }
            val mismatch = imports.importResource(PluginDataImportRequest(type.id, null,
                type.defaultContract, type.defaultContract, converter), library, type, "plan.json", "application/json")
            assertEquals("RESOURCE_CONVERTER_CONTRACT_MISMATCH", (mismatch as PlatformResourceImportResult.Failed).code)
            assertEquals(null, io.requests.request.value)
            assertEquals(listOf(originalRecord), library.query(type))
            val wrongKind = captured.plan.providers.single { it.publication.declarationId.endsWith("DiagnosePlanCodec") }.exactReference
            val unavailable = imports.importResource(PluginDataImportRequest(type.id, null, legacy,
                type.defaultContract, wrongKind), library, type, "plan.json", "application/json")
            assertEquals("RESOURCE_CONVERTER_NOT_ADMITTED", (unavailable as PlatformResourceImportResult.Failed).code)
            assertEquals(null, io.requests.request.value)

            val bytes = "legacy:".encodeToByteArray() + raw
            AndroidContentUriPluginArchiveSourceDeviceTestProvider.publish(bytes)
            val pending = async {
                imports.importResource(PluginDataImportRequest(type.id, null, legacy, type.defaultContract, converter),
                    library, type, "plan.json", "application/json")
            }
            val request = withTimeout(10_000) { io.requests.request.filterNotNull().first() }
            val testContext = InstrumentationRegistry.getInstrumentation().context
            io.requests.complete(request.id, "content://${testContext.packageName}.plugin-archive-test/report")
            val result = (pending.await() as PlatformResourceImportResult.Completed<Any>).mutation
            val committed = (result as ResourceMutationResult.Committed).record
            assertEquals(type.defaultContract, committed.ref.contract)
            val read = library.read(type, committed.ref, committed.ref.revision)
            assertTrue(read.toString(), read is ResourceReadResult.Value)
            val snapshot = (library as HostResourceExportSnapshots).freezeForExport(committed.ref, "original.json", ResourceExportView.ORIGINAL_SOURCE)
            try {
                val reader = snapshot.payload.open()
                val output = java.io.ByteArrayOutputStream()
                reader.use { val buffer = ByteArray(4096); while (true) { val count = it.read(buffer, 0, buffer.size); if (count < 0) break; output.write(buffer, 0, count) } }
                assertArrayEquals(bytes, output.toByteArray())
            } finally { snapshot.close() }
        } finally {
            data?.close()
            runtime?.close()
            root.deleteRecursively()
        }
    }

    private class PackageView(var runtime: PluginRuntimeSet?, var operation: Any?) {
        fun library() = operation!!.javaClass.getMethod("packagedResourceLibrary").invoke(operation) as ResourceLibrary
        @Suppress("UNCHECKED_CAST")
        fun type() = operation!!.javaClass.getMethod("packagedResourceType").invoke(operation) as ResourceType<Any>
        fun allowDecode(allowed: Boolean) { operation!!.javaClass.getMethod("packageDecodingAllowed", Boolean::class.javaPrimitiveType).invoke(operation, allowed) }
        fun decodeCalls() = operation!!.javaClass.getMethod("packageDecodeCalls").invoke(operation) as Int
        fun release() { runtime?.close(); runtime = null; operation = null }
    }

    @Test
    fun packagedResourcesKeepExactViewsAndRestoreFilesWithoutDecoding() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-package-resource-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store, androidPluginHostCompatibility())
        val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("No Container expected") })
        val views = mutableListOf<PackageView>()
        try {
            val installed = listOf("1.0.0", "2.0.0").map { version ->
                val archive = root.resolve("diagnose-$version.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-$version-android.zip"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                manager.installDistribution(PathPluginArchiveSource(archive.toPath(), PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            val identities = installed.map { InstalledFeatureIdentity(it.archiveSha256, it.features.single().id) }
            val domains = mutableSetOf<String>()
            fun capture(index: Int): PackageView {
                val distribution = installed[index]
                val identity = identities[index]
                val bundle = distribution.declarationCatalog.single().bundles.single()
                val declaration = (bundle.state as DeclarationCatalogState.Available).declarations.single { it.id == "diagnose.version" }
                val entry = StandardPublicationRef(identity, standardId(bundle.bundleId), bundle.bundle.sha256,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
                manager.setFeatureGloballyEnabled(identity, true)
                val domain = "diagnose-package-$index"
                if (domains.add(domain)) {
                    manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(identity), entry), 0)
                }
                val captured = bootstrap.prepareCaller(domain)
                return PackageView(captured.runtime, captured.create(captured.plan.caller.metadata.serviceType)).also(views::add)
            }
            val first = capture(0)
            val second = capture(1)
            first.allowDecode(false)
            assertThrows(InvocationTargetException::class.java) { first.library() }
            val rejectedDatabase = root.walkTopDown().single { it.isFile && it.name == "resources.db" }
            val rejectedHandle = DataDatabaseHandle.acquire(rejectedDatabase.toPath())
            try {
                assertTrue(rejectedHandle.database.withWriteTransaction { rejectedHandle.database.resources().visibleRevisions().isEmpty() })
            } finally { rejectedHandle.release() }
            first.allowDecode(true)
            manager.requestFeatureUninstall(identities[0])
            assertTrue(installed[0].directory.toFile().deleteRecursively())
            first.runtime!!.close()

            suspend fun inspect(view: PackageView, expected: String, automatic: Boolean = true): ResourceRef<Any> {
                val library = view.library()
                val record = library.query(view.type()).single { it.origin is org.lsposed.lsprivilege.plugin.api.ResourceOrigin.Package }
                assertEquals(expected, (library.read<PlanHeading>(record.ref) as ResourceReadResult.Value).value.displayName)
                val ambiguous = library.read<PlanHeading>(key = record.ref.id)
                assertTrue(ambiguous is ResourceReadResult.Ambiguous)
                if (automatic) assertEquals(expected, (library.read<PlanHeading>() as ResourceReadResult.Value).value.displayName)
                assertEquals(ResourceDeleteResult.ReadOnly(record.ref.id), library.delete(record.ref, record.ref.revision))
                return record.ref
            }
            val firstRef = inspect(first, "package-one")
            val secondRef = inspect(second, "package-two")
            assertTrue(firstRef != secondRef)
            assertTrue(second.library().read<PlanHeading>(firstRef) is ResourceReadResult.Missing)
            assertTrue(first.library().read<PlanHeading>(secondRef) is ResourceReadResult.Missing)
            suspend fun copyFirst(): ResourceRef<Any> {
                val library = first.library()
                val type = first.type()
                val original = library.freeze(firstRef).bytes
                val value = (library.read(type, firstRef, firstRef.revision) as ResourceReadResult.Value).value
                val snapshot = (library.snapshot<PlanHeading>(firstRef) as ResourceReadResult.Value).value
                val copy = library.copyAndUpdate(type, firstRef, value) as ResourceMutationResult.Committed
                assertEquals("package-one", snapshot.read().displayName)
                assertArrayEquals(original, library.freeze(firstRef).bytes)
                return copy.record.ref
            }
            val copied = copyFirst()
            assertEquals("package-one", (second.library().read<PlanHeading>(copied) as ResourceReadResult.Value).value.displayName)
            val migration = bootstrap.migrateResources(identities[1], "diagnose.package-copy")
            assertEquals(PluginMigrationTerminalStatus.COMMITTED, migration.status)
            assertEquals("package-one", (first.library().read<PlanHeading>(firstRef) as ResourceReadResult.Value).value.displayName)
            assertEquals("package-two", (second.library().read<PlanHeading>(secondRef) as ResourceReadResult.Value).value.displayName)
            val database = root.walkTopDown().single { it.isFile && it.name == "resources.db" }
            suspend fun objectPath(ref: ResourceRef<*>): File {
                val handle = DataDatabaseHandle.acquire(database.toPath())
                try {
                    val key = handle.database.withWriteTransaction {
                        requireNotNull(handle.database.resources().exactRecord(ref.id, ref.revision, ref.typeId)).objectKey
                    }
                    return database.parentFile.parentFile.resolve("object-store/objects/$key.object")
                } finally { handle.release() }
            }
            val reclaimedFile = objectPath(secondRef)
            assertTrue(reclaimedFile.isFile)
            assertEquals(1, second.decodeCalls())
            second.release()
            withTimeout(15_000) {
                while (reclaimedFile.exists()) { System.gc(); kotlinx.coroutines.delay(50) }
            }
            val restored = capture(1)
            restored.allowDecode(false)
            val restoredRef = inspect(restored, "package-two", automatic = false)
            assertEquals(secondRef, restoredRef)
            assertEquals(0, restored.decodeCalls())
            assertTrue(objectPath(restoredRef).isFile)
            assertTrue(objectPath(restoredRef) != reclaimedFile)
            assertEquals("package-one", (first.library().read<PlanHeading>(firstRef) as ResourceReadResult.Value).value.displayName)
        } finally {
            views.forEach(PackageView::release)
            root.deleteRecursively()
        }
    }

    @Test
    fun packagedArtifactSurvivesWithdrawalAndSnapshotClose() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-package-artifact-").toFile()
        try {
            val captured = prepareReleasedCaller(application, root, openData = true)
            val product = requireNotNull(captured.product.get())
            val snapshot = kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
                product.javaClass.getMethod("packagedArtifactSnapshot", Continuation::class.java)
                    .invoke(product, continuation)
            } as org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot
            captured.product.set(null)
            snapshot.use {
                snapshot.source.open().use { reader ->
                    snapshot.close()
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(4096)
                    while (true) {
                        val count = reader.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    assertEquals(snapshot.size, output.size().toLong())
                    assertEquals(snapshot.ref.digest, dataSha256(output.toByteArray()))
                    assertEquals("diagnose-context-services", output.toString("UTF-8").trim())
                }
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun cancelledArtifactImportStopsWithoutPublishing() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-import-cancel-").toFile()
        try {
            val captured = prepareReleasedCaller(application, root, openData = true)
            val product = requireNotNull(captured.product.get())
            val result = kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
                product.javaClass.getMethod("cancelledArtifactImport", Continuation::class.java)
                    .invoke(product, continuation)
            }
            assertEquals(true, result)
        } finally {
            root.deleteRecursively()
        }
    }

    private suspend fun assertCallerReclaimed(useResource: Boolean) {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-reclamation-").toFile()
        try {
            val captured = prepareReleasedCaller(application, root)
            repeat(3) { System.gc(); kotlinx.coroutines.delay(20) }
            assertTrue(captured.directory.isDirectory)
            assertEquals(null, captured.collected.poll())
            assertTrue(readRetainedIdentity(captured).contains("diagnose"))
            if (useResource) assertEquals(listOf("1.0.0"), readRetainedResource(captured))
            captured.product.set(null)
            withTimeout(15_000) {
                while (captured.collected.poll() == null) {
                    System.gc()
                    kotlinx.coroutines.delay(50)
                }
            }
            withTimeout(10_000) {
                while (captured.directory.exists()) kotlinx.coroutines.delay(20)
            }
            java.lang.ref.Reference.reachabilityFence(captured.loader)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun readRetainedResource(captured: ReleasedCaller): Any? = runBlocking {
        // This separate synchronous frame releases reflection/coroutine locals before the GC observation.
        val product = requireNotNull(captured.product.get())
        suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
            product.javaClass.getMethod("privateResourceValues", Continuation::class.java).invoke(product, continuation)
        }
    }

    private fun readRetainedIdentity(captured: ReleasedCaller): String {
        val product = requireNotNull(captured.product.get())
        return product.javaClass.getMethod("identity").invoke(product) as String
    }

    private fun prepareReleasedCaller(application: Context, root: File, openData: Boolean = false): ReleasedCaller {
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir(): File = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store, androidPluginHostCompatibility())
        val archive = root.resolve("diagnose.zip")
        requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
            .use { input -> archive.outputStream().use(input::copyTo) }
        val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
            PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
        val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
        val bundle = distribution.declarationCatalog.single().bundles.single()
        val declaration = (bundle.state as DeclarationCatalogState.Available).declarations.single {
            it.kind == "operation" && it.id == "diagnose.version"
        }
        val entry = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
            declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
        manager.setFeatureGloballyEnabled(installation, true)
        manager.putStandardDomain(StandardDomainRecord("diagnose-reclamation", ExecutionDomain.APP_UID,
            setOf(installation), entry), 0)
        val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("No Container expected") })
        val captured = bootstrap.prepareCaller("diagnose-reclamation", PluginRuntimeEnvironment(
            locale = kotlinx.coroutines.flow.MutableStateFlow("en"),
            loggerProvider = { org.apache.logging.log4j.LogManager.getLogger(it) },
            contextRoot = store.resolve("plugin-context"),
            preferencesStoreFactory = ::androidPluginPreferencesStore,
        ))
        if (openData) captured.runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver))
        val product = captured.create(captured.plan.caller.metadata.serviceType)
        val directory = requireNotNull(store.resolve("prepared").toFile().listFiles()).single()
        val queue = java.lang.ref.ReferenceQueue<ClassLoader>()
        val reference = java.lang.ref.WeakReference(requireNotNull(product.javaClass.classLoader), queue)
        manager.requestFeatureUninstall(installation)
        captured.runtime.close()
        return ReleasedCaller(java.util.concurrent.atomic.AtomicReference(product), reference, queue, directory)
    }

    @Test
    fun killedMigrationProcessRecoversThroughOriginalHost() = runBlocking {
        assertKilledMigrationRecovery(committedStorage = false)
        assertKilledMigrationRecovery(committedStorage = true)
    }

    @Test
    fun killedStorageOutputRecoversWithoutSelectedPlugin() = runBlocking {
        assertKilledMigrationRecovery(committedStorage = false, unpublishedStorage = true)
    }

    @Test
    fun killedPreparedStorageOutputsRecoverBeforeAuthorityCommit() = runBlocking {
        assertKilledMigrationRecovery(committedStorage = false, unpublishedStorage = true, preparedStorage = true)
    }

    @Test
    fun killedFrozenStorageInputsRecoverBeforeFirstLedger() = runBlocking {
        assertKilledMigrationRecovery(committedStorage = false, unpublishedStorage = true, beforeLedger = true)
    }

    private suspend fun assertKilledMigrationRecovery(
        committedStorage: Boolean, unpublishedStorage: Boolean = false, preparedStorage: Boolean = false,
        beforeLedger: Boolean = false,
    ) {
        check(!committedStorage || !unpublishedStorage)
        check(!preparedStorage || unpublishedStorage)
        check(!beforeLedger || (unpublishedStorage && !preparedStorage))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val application = instrumentation.targetContext
        val testContext = instrumentation.context
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-process-").toFile()
        val intent = android.content.Intent(testContext, DiagnoseMigrationProcessService::class.java)
            .putExtra("root", root.absolutePath)
            .putExtra("committedStorage", committedStorage)
            .putExtra("unpublishedStorage", unpublishedStorage)
            .putExtra("preparedStorage", preparedStorage)
            .putExtra("beforeLedger", beforeLedger)
        val connected = kotlinx.coroutines.CompletableDeferred<android.os.IBinder>()
        val died = kotlinx.coroutines.CompletableDeferred<Unit>()
        val connection = object : android.content.ServiceConnection {
            override fun onServiceConnected(name: android.content.ComponentName, binder: android.os.IBinder) {
                connected.complete(binder)
            }
            override fun onServiceDisconnected(name: android.content.ComponentName) = Unit
        }
        var bound = false
        var serviceStarted = false
        var childPid: Int? = null
        var endpoint: android.os.IBinder? = null
        try {
            requireNotNull(javaClass.classLoader!!.getResourceAsStream(
                if (committedStorage || unpublishedStorage) "diagnose-distributions/diagnose-1.0.0-android.zip"
                else "diagnose-distributions/diagnose-plan-provider-1.0.0-android.zip",
            )).use { input -> root.resolve("diagnose.zip").outputStream().use(input::copyTo) }
            testContext.startService(intent)
            serviceStarted = true
            // Bind without AUTO_CREATE so unbinding before death cannot restart the migration.
            bound = testContext.bindService(intent, connection, 0)
            check(bound)
            val binder = withTimeout(10_000) { connected.await() }
            endpoint = binder
            val request = android.os.Parcel.obtain()
            val reply = android.os.Parcel.obtain()
            try {
                check(binder.transact(android.os.IBinder.FIRST_CALL_TRANSACTION, request, reply, 0))
                val pid = reply.readInt()
                val uid = reply.readInt()
                check(pid > 0 && pid != android.os.Process.myPid())
                check(uid == android.os.Process.myUid())
                childPid = pid
            } finally {
                request.recycle()
                reply.recycle()
            }
            binder.linkToDeath({ died.complete(Unit) }, 0)
            val readyFile = root.resolve("process-ready.json")
            val ready = withTimeout(30_000) {
                while (!readyFile.exists()) {
                    check(!root.resolve("process-error").exists()) { root.resolve("process-error").readText() }
                    kotlinx.coroutines.delay(20)
                }
                org.json.JSONObject(readyFile.readText())
            }
            if (!committedStorage && !unpublishedStorage) withTimeout(10_000) {
                while (root.walkTopDown().none { it.isFile && it.name == "migration-gate" }) {
                    check(!root.resolve("process-error").exists()) { root.resolve("process-error").readText() }
                    kotlinx.coroutines.delay(20)
                }
            }
            val ledgers = root.resolve("no-backup/plugin-runtime/plugin-state/plugin-migrations")
            if (beforeLedger) {
                root.resolve("freeze-release").writeText("continue")
                // Wait for actual input capture, so initial recovery has already released Manager.
                // A second real Storage file keeps freeze busy while the controller acquires its lock.
                withTimeout(10_000) {
                    while (root.walkTopDown().none { it.isFile && it.extension == "object" }) {
                        check(!root.resolve("process-error").exists()) { root.resolve("process-error").readText() }
                        kotlinx.coroutines.delay(1)
                    }
                }
                java.nio.channels.FileChannel.open(
                    root.resolve("no-backup/plugin-runtime/plugin-store.lock").toPath(),
                    java.nio.file.StandardOpenOption.WRITE,
                ).use { channel -> channel.lock().use {
                    val database = withTimeout(10_000) {
                        var frozen: File? = null
                        while (frozen == null) {
                            check(!root.resolve("process-error").exists()) { root.resolve("process-error").readText() }
                            val candidate = root.walkTopDown().singleOrNull {
                                it.isFile && it.name == "content.db" && it.parentFile?.name == "migration-objects"
                            }
                            if (candidate != null && candidate.parentFile.resolve("objects").listFiles()?.isNotEmpty() == true) {
                                val complete = BundledSQLiteDriver().open(candidate.absolutePath).use { db ->
                                    db.prepare("PRAGMA busy_timeout = 1000").use { it.step() }
                                    db.prepare("SELECT `key`, length FROM resource_objects WHERE owner = 'storage-migration-inputs' AND length >= 0").use { query ->
                                        var marker = false
                                        var large = false
                                        while (query.step()) {
                                            val file = candidate.parentFile.resolve("objects/${query.getText(0)}.object")
                                            if (query.getLong(1) == 32L * 1024 * 1024) large = file.length() == query.getLong(1)
                                            else marker = file.readText() == "before process death"
                                        }
                                        marker && large
                                    }
                                }
                                if (complete) frozen = candidate
                            }
                            if (frozen == null) kotlinx.coroutines.delay(20)
                        }
                        frozen
                    }
                    assertTrue(ledgers.walkTopDown().none { it.isFile && it.extension == "json" })
                    assertTrue(root.walkTopDown().none { it.isFile && it.name == "storage-migration-gate" })
                    ready.put("database", database.absolutePath)
                    testContext.unbindService(connection)
                    bound = false
                    android.os.Process.killProcess(requireNotNull(childPid))
                    withTimeout(10_000) { died.await() }
                } }
            }
            val pending = if (committedStorage || beforeLedger) null else ledgers.walkTopDown().filter { it.isFile }.single {
                it.extension == "json" && org.json.JSONObject(it.readText()).getString("state") ==
                    if (preparedStorage) "PREPARED" else "PREPARING"
            }
            if (!beforeLedger) {
                testContext.unbindService(connection)
                bound = false
                android.os.Process.killProcess(requireNotNull(childPid))
                withTimeout(10_000) { died.await() }
            }

            if (!committedStorage && !unpublishedStorage) {
                val resourceDatabase = root.walkTopDown().single { it.isFile && it.name == "resources.db" }
                BundledSQLiteDriver().open(resourceDatabase.absolutePath).use { database ->
                    database.prepare("DROP TABLE artifacts").use { it.step() }
                    database.prepare("DROP TABLE content_owners").use { it.step() }
                    database.prepare("PRAGMA user_version = 3").use { it.step() }
                }
            }
            // This version-3 schema fixture retains the real Resource rows and files from the dead process.
            // Only now open this store in the controlling process: recovery must use persisted facts.
            val context = object : ContextWrapper(application) {
                override fun getNoBackupFilesDir() = root.resolve("no-backup")
                override fun getCodeCacheDir() = root.resolve("code-cache")
            }
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("No Container expected") })
            if (unpublishedStorage) {
                val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
                val installation = InstalledFeatureIdentity(ready.getString("archive"), standardId(ready.getString("feature")))
                manager.setFeatureGloballyEnabled(installation, false)
                val database = File(ready.getString("database"))
                if (!beforeLedger) assertTrue(database.parentFile.resolve("objects/${ready.getString("completedOutput")}.object").isFile)
                if (!preparedStorage && !beforeLedger) assertTrue(database.parentFile.resolve("staging").listFiles()?.isNotEmpty() == true)
                val failure = runCatching { bootstrap.prepareCaller("diagnose-process-recovery-absent") }.exceptionOrNull()
                assertTrue(failure.toString(), failure is StandardPreparationException)
                assertEquals(StandardPreparationFailureCode.DOMAIN_MISSING, (failure as StandardPreparationException).code)
                if (beforeLedger) {
                    assertTrue(ledgers.walkTopDown().none { it.isFile && it.extension == "json" })
                    assertTrue(root.walkTopDown().none { it.isFile && it.name == "storage-migration-gate" })
                } else {
                    val terminal = org.json.JSONObject(requireNotNull(pending).readText())
                    assertEquals("FAILED", terminal.getString("state"))
                    assertEquals("MIGRATION_PROCESS_DIED", terminal.getString("failureCode"))
                    assertEquals(0, terminal.getJSONArray("cleanupFailures").length())
                }
                assertEquals(ready.getString("authorityBytes"), File(ready.getString("authority")).readText())
                assertTrue(database.parentFile.resolve("objects").listFiles()?.isEmpty() == true)
                assertTrue(database.parentFile.resolve("staging").listFiles()?.isEmpty() == true)
                BundledSQLiteDriver().open(database.absolutePath).use { db ->
                    db.prepare("SELECT COUNT(*) FROM resource_objects").use { query ->
                        check(query.step()); assertEquals(0L, query.getLong(0))
                    }
                }
                manager.setFeatureGloballyEnabled(installation, true)
            }
            val recovered = bootstrap.prepareCaller("diagnose-process-recovery")
            try {
                if (committedStorage || unpublishedStorage) {
                    val route = recovered.plan.providers.single { it.publication.declarationId == "diagnose.version" }
                    val operation = recovered.runtime.create(route.publication, route.metadata.serviceType)
                    val marker = suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
                        operation.javaClass.getMethod("domainStorage", Continuation::class.java).invoke(operation, continuation)
                    }
                    assertEquals(if (unpublishedStorage) "before process death" else "migrated:before process death", marker)
                    if (unpublishedStorage) return
                    val databaseFile = File(ready.getString("database"))
                    val keys = ready.getJSONArray("objects")
                    BundledSQLiteDriver().open(databaseFile.absolutePath).use { connection ->
                        for (index in 0 until keys.length()) {
                            val key = keys.getString(index)
                            assertTrue(databaseFile.parentFile.resolve("objects/$key.object").isFile)
                            connection.prepare("SELECT state FROM resource_objects WHERE `key` = ?").use { query ->
                                query.bindText(1, key)
                                assertTrue(query.step())
                                assertEquals("READY", query.getText(0))
                            }
                        }
                    }
                } else {
                    val terminal = org.json.JSONObject(requireNotNull(pending).readText())
                    assertEquals("FAILED", terminal.getString("state"))
                    assertEquals("MIGRATION_PROCESS_DIED", terminal.getString("failureCode"))
                    recovered.runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver))
                    val type = recovered.plan.caller.metadata.serviceType
                    val operation = recovered.create(type)
                    val library = type.getMethod("resourceLibrary").invoke(operation) as ResourceLibrary
                    val ref = ResourceRef<Any>(ready.getString("id"), ready.getLong("revision"),
                        ready.getString("type"), ResourceContractId(ready.getString("contract")))
                    val heading = library.read<PlanHeading>(ref) as ResourceReadResult.Value
                    assertEquals("before process death", heading.value.displayName)
                }
            } finally {
                recovered.runtime.close()
            }
        } finally {
            if (bound) testContext.unbindService(connection)
            if (endpoint?.isBinderAlive == true && childPid != null) {
                android.os.Process.killProcess(childPid)
                withTimeout(10_000) { died.await() }
            }
            testContext.stopService(intent)
            // Preserve diagnostics if startup failed before the child could be identified and reaped.
            if (!serviceStarted || died.isCompleted) root.deleteRecursively()
        }
    }

    @Test
    fun closingAttackCancelsRealProviderAndNextHandleReusesItsOwnInstance() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-provider-close-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose-provider.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream(
                "diagnose-distributions/diagnose-plan-provider-1.0.0-android.zip",
            )).use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val (bundle, declaration) = distribution.declarationCatalog.single().bundles.flatMap { bundle ->
                (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
            }.single { (_, declaration) -> declaration.kind == "operation" && declaration.id == "diagnose.run.v1" }
            val entry = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            manager.putStandardDomain(StandardDomainRecord("diagnose-provider-close", ExecutionDomain.APP_UID,
                setOf(installation), entry), 0)
            val noContainer = PluginRunLauncher { error("Provider preparation must not launch a Container") }
            val captured = AndroidPluginHostBootstrap(context, noContainer).prepareCaller("diagnose-provider-close")
            captured.runtime.use { runtime ->
                val route = captured.plan.providers.single { it.metadata.extensionPointId == "diagnose.planProviders" }
                val providerClass = runtime.modules.loader(route.metadata.location).loadClass(
                    "org.lsposed.lsprivilege.firstparty.diagnose.planprovider.DefaultDiagnosePlanProvider")
                fun field(name: String): Any = providerClass.getDeclaredField(name).apply { isAccessible = true }.get(null)!!
                fun count(name: String) = (field(name) as java.util.concurrent.atomic.AtomicInteger).get()
                fun selected(session: Any): Any? = session.javaClass.getDeclaredField("selected")
                    .apply { isAccessible = true }.get(session)
                val paused = field("pausePreparation") as java.util.concurrent.atomic.AtomicBoolean
                val entered = field("preparationEntered") as java.util.concurrent.CountDownLatch
                val cancelled = field("preparationCancelled") as java.util.concurrent.CountDownLatch
                runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver)).use { data ->
                    val coordinator = runtime.runCoordinator(data, root.toPath().resolve("runs"), noContainer)
                    runtime.openAttackHost(data, coordinator, "diagnose-provider-close", ExecutionDomain.APP_UID).use { host ->
                        val attack = host.entries().single().exactRef
                        val handle = host.open(attack)
                        assertEquals(0, count("constructionCount"))
                        paused.set(true)
                        val preparing = async(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { handle.prepareProvider("diagnose.planProviders") }
                        }
                        try {
                            assertTrue("Provider must enter suspended preparation", entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                            val closing = async(kotlinx.coroutines.Dispatchers.IO) { handle.close() }
                            withTimeout(5_000) { closing.await() }
                            assertTrue(preparing.await().exceptionOrNull() is kotlinx.coroutines.CancellationException)
                            assertEquals(0L, cancelled.count)
                            assertEquals(null, selected(handle.session))
                            assertEquals(1, count("constructionCount"))
                            assertEquals(1, count("closeCount"))
                            val afterClose = runCatching { handle.prepareProvider("diagnose.planProviders") }
                            assertTrue(afterClose.exceptionOrNull() is IllegalStateException)
                            assertEquals(1, count("prepareCount"))
                        } finally {
                            preparing.cancel()
                            paused.set(false)
                            handle.close()
                        }
                        host.open(attack).use { next ->
                            assertEquals(1, count("constructionCount"))
                            val first = async { next.prepareProvider("diagnose.planProviders") }
                            val second = async { next.prepareProvider("diagnose.planProviders") }
                            first.await(); second.await()
                            assertEquals(2, count("constructionCount"))
                            assertEquals(3, count("prepareCount"))
                            assertEquals(1, count("closeCount"))
                            assertTrue(selected(next.session) is ResourceRef<*>)
                            assertEquals(null, selected(handle.session))
                        }
                        assertEquals(2, count("closeCount"))
                    }
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test
    fun closingAttackWaitsForRealProviderEncodingAndPreventsLateCallback() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-provider-close-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose-provider.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream(
                "diagnose-distributions/diagnose-plan-provider-1.0.0-android.zip",
            )).use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val (bundle, declaration) = distribution.declarationCatalog.single().bundles.flatMap { bundle ->
                (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
            }.single { (_, declaration) -> declaration.kind == "operation" && declaration.id == "diagnose.run.v1" }
            val entry = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            manager.putStandardDomain(StandardDomainRecord("diagnose-provider-close", ExecutionDomain.APP_UID,
                setOf(installation), entry), 0)
            val noContainer = PluginRunLauncher { error("Provider preparation must not launch a Container") }
            val captured = AndroidPluginHostBootstrap(context, noContainer).prepareCaller("diagnose-provider-close")
            captured.runtime.use { runtime ->
                val route = captured.plan.providers.single { it.metadata.extensionPointId == "diagnose.planProviders" }
                val definition = runtime.contribution(route.exactReference, org.lsposed.lsprivilege.plugin.api.ProviderDefinition::class.java)
                val codec = requireNotNull(definition.resourceType.codec)
                fun field(name: String): Any = codec.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(null)!!
                val pause = field("pauseNextEncoding") as java.util.concurrent.atomic.AtomicBoolean
                val entered = field("encodingEntered") as java.util.concurrent.CountDownLatch
                val release = field("releaseEncoding") as java.util.concurrent.CountDownLatch
                runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver)).use { data ->
                    val coordinator = runtime.runCoordinator(data, root.toPath().resolve("runs"), noContainer)
                    runtime.openAttackHost(data, coordinator, "diagnose-provider-close", ExecutionDomain.APP_UID).use { host ->
                        val handle = host.open(host.entries().single().exactRef)
                        pause.set(true)
                        val preparing = async(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { handle.prepareProvider("diagnose.planProviders") }
                        }
                        var closing: kotlinx.coroutines.Deferred<Unit>? = null
                        try {
                            assertTrue("Host must reach the real resource codec", entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                            val closedField = handle.javaClass.getDeclaredField("closed").apply { isAccessible = true }
                            val lock = handle.javaClass.getDeclaredField("lifecycleLock").apply { isAccessible = true }
                                .get(handle) as java.util.concurrent.locks.ReentrantLock
                            val closeTask = async(kotlinx.coroutines.Dispatchers.IO) { handle.close() }
                            closing = closeTask
                            withTimeout(5_000) {
                                while (true) {
                                    lock.lock()
                                    val closed = try { closedField.getBoolean(handle) } finally { lock.unlock() }
                                    if (closed) break
                                    kotlinx.coroutines.yield()
                                }
                            }
                            val prematureClose = kotlinx.coroutines.withTimeoutOrNull(250) {
                                closeTask.await()
                                true
                            }
                            assertEquals("close must remain pending while the codec is blocked", null, prematureClose)
                            release.countDown()
                            val preparation = withTimeout(5_000) { preparing.await() }
                            withTimeout(5_000) { closeTask.await() }
                            assertTrue(preparation.exceptionOrNull() is kotlinx.coroutines.CancellationException)
                            val selected = handle.session.javaClass.getDeclaredField("selected").apply { isAccessible = true }
                            assertEquals(null, selected.get(handle.session))
                            host.open(host.entries().single().exactRef).use { next ->
                                next.prepareProvider("diagnose.planProviders")
                                assertTrue(selected.get(next.session) is ResourceRef<*>)
                                assertEquals(null, selected.get(handle.session))
                            }
                        } finally {
                            release.countDown()
                            pause.set(false)
                            preparing.cancel()
                            closing?.await()
                            handle.close()
                        }
                    }
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test
    fun attackAndProviderOpenKeepOriginalFailuresAndAllowRetry() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-provider-close-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose-provider.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream(
                "diagnose-distributions/diagnose-plan-provider-1.0.0-android.zip",
            )).use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val (bundle, declaration) = distribution.declarationCatalog.single().bundles.flatMap { bundle ->
                (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
            }.single { (_, declaration) -> declaration.kind == "operation" && declaration.id == "diagnose.run.v1" }
            val entry = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            manager.putStandardDomain(StandardDomainRecord("diagnose-provider-close", ExecutionDomain.APP_UID,
                setOf(installation), entry), 0)
            val noContainer = PluginRunLauncher { error("Provider preparation must not launch a Container") }
            val captured = AndroidPluginHostBootstrap(context, noContainer).prepareCaller("diagnose-provider-close")
            captured.runtime.use { runtime ->
                fun arm(definition: Any, failure: RuntimeException) {
                    @Suppress("UNCHECKED_CAST")
                    val pending = definition.javaClass.getDeclaredField("nextOpenFailure").apply { isAccessible = true }
                        .get(null) as java.util.concurrent.atomic.AtomicReference<RuntimeException>
                    pending.set(failure)
                }
                val attackRoute = captured.plan.providers.single { it.metadata.extensionPointId == "lsprivilege.attack" }
                val attackDefinition = runtime.contribution(attackRoute.exactReference,
                    org.lsposed.lsprivilege.plugin.api.AttackDefinition::class.java)
                val providerRoute = captured.plan.providers.single { it.metadata.extensionPointId == "diagnose.planProviders" }
                val providerDefinition = runtime.contribution(providerRoute.exactReference,
                    org.lsposed.lsprivilege.plugin.api.ProviderDefinition::class.java)
                runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver)).use { data ->
                    val coordinator = runtime.runCoordinator(data, root.toPath().resolve("runs"), noContainer)
                    runtime.openAttackHost(data, coordinator, "diagnose-provider-close", ExecutionDomain.APP_UID).use { host ->
                        val attack = host.entries().single().exactRef
                        val attackFailure = IllegalStateException("Diagnose intentional Attack open failure")
                        arm(attackDefinition, attackFailure)
                        assertSame(attackFailure, runCatching { host.open(attack) }.exceptionOrNull())
                        host.open(attack).use { handle ->
                            val selected = handle.session.javaClass.getDeclaredField("selected").apply { isAccessible = true }
                            val providerFailure = IllegalArgumentException("Diagnose intentional Provider open failure")
                            arm(providerDefinition, providerFailure)
                            val failure = runCatching { handle.prepareProvider("diagnose.planProviders") }.exceptionOrNull()
                            assertSame(providerFailure, failure)
                            assertEquals(null, selected.get(handle.session))
                            handle.prepareProvider("diagnose.planProviders")
                            assertTrue(selected.get(handle.session) is ResourceRef<*>)
                            assertEquals(null, handle.infrastructureFailure)
                        }
                    }
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test
    fun independentContributionsAggregateThroughOrdinaryOperation() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-contributions-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir(): File = root.resolve("code-cache").apply { mkdirs() }
        }
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"), androidPluginHostCompatibility())
            val archive = root.resolve("diagnose-provider.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream(
                "diagnose-distributions/diagnose-plan-provider-1.0.0-android.zip",
            )).use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val feature = distribution.features.single()
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, feature.id)
            val declarations = distribution.declarationCatalog.single().bundles
            val (bundle, declaration) = declarations.flatMap { bundle ->
                (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
            }.single { (_, declaration) -> declaration.kind == "operation" && declaration.id == "diagnose.run.v1" }
            val entry = StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            manager.setFeatureGloballyEnabled(installation, true)
            manager.putStandardDomain(StandardDomainRecord("diagnose-contributions", ExecutionDomain.APP_UID,
                setOf(installation), entry), 0)
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Ordinary checks must not start a Container") })
            val captured = bootstrap.prepareCaller("diagnose-contributions")
            val type = captured.plan.caller.metadata.serviceType
            val operation = captured.create(type)
            assertEquals(listOf(true, true, true), type.getMethod("optionalBindings").invoke(operation))
            val optionalTypeFailure = type.getMethod("optionalTypeFailure", Class::class.java)
            assertTrue(optionalTypeFailure.invoke(operation, String::class.java).toString().contains("ClassSpaceMismatch"))
            val separateCapture = bootstrap.prepareCaller("diagnose-contributions")
            separateCapture.runtime.use { separateRuntime ->
                val missingName = "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseMissingOperation"
                val foreignContract = separateRuntime.modules.loader(separateCapture.plan.caller.metadata.location).loadClass(missingName)
                val ownContract = captured.runtime.modules.loader(captured.plan.caller.metadata.location).loadClass(missingName)
                assertNotSame(ownContract, foreignContract)
                assertTrue(optionalTypeFailure.invoke(operation, foreignContract).toString().contains("ClassSpaceMismatch"))
            }
            val documentIo = AndroidPluginDocumentIo(context.contentResolver)
            val cancellableIo = CancellingDocumentIo(documentIo)
            val legacy = context.noBackupFilesDir.toPath()
                .resolve("plugin-runtime/plugin-data/catalog/commits/diagnose-old-format.json")
            Files.createDirectories(legacy.parent)
            val legacyBytes = "diagnose legacy format must remain untouched".encodeToByteArray()
            Files.write(legacy, legacyBytes)
            val legacyFailure = assertThrows(IllegalArgumentException::class.java) {
                captured.runtime.openDataRuntime(cancellableIo)
            }
            assertTrue(legacyFailure.message.orEmpty().contains("legacy data"))
            assertArrayEquals(legacyBytes, Files.readAllBytes(legacy))
            val quarantine = context.noBackupFilesDir.toPath()
                .resolve("plugin-runtime/plugin-data/quarantine/diagnose-old-format.json")
            Files.createDirectories(quarantine.parent)
            Files.move(legacy, quarantine)
            val quarantineFailure = assertThrows(IllegalArgumentException::class.java) {
                captured.runtime.openDataRuntime(cancellableIo)
            }
            assertTrue(quarantineFailure.message.orEmpty().contains("legacy data"))
            assertArrayEquals(legacyBytes, Files.readAllBytes(quarantine))
            Files.delete(quarantine) // This test owns the fixture; production never removes old-format data.
            val oldContent = context.noBackupFilesDir.toPath()
                .resolve("plugin-runtime/plugin-data/object-store/objects/${java.util.UUID.randomUUID()}.object")
            Files.createDirectories(oldContent.parent)
            Files.write(oldContent, legacyBytes)
            val contentFailure = assertThrows(IllegalArgumentException::class.java) {
                captured.runtime.openDataRuntime(cancellableIo)
            }
            assertTrue(contentFailure.message.orEmpty().contains("legacy content"))
            assertArrayEquals(legacyBytes, Files.readAllBytes(oldContent))
            Files.delete(oldContent)
            val data = captured.runtime.openDataRuntime(cancellableIo)
            val coordinator = captured.runtime.runCoordinator(data, root.toPath().resolve("runs"),
                PluginRunLauncher { error("Provider preparation must not start a Container") })
            captured.runtime.openAttackHost(data, coordinator, "diagnose-contributions", ExecutionDomain.APP_UID).use { attacks ->
                attacks.open(attacks.entries().single().exactRef).use { handle ->
                    handle.prepareProvider("diagnose.planProviders")
                    val document = suspendCoroutineUninterceptedOrReturn<Any> { continuation ->
                        try {
                            handle.session.javaClass.getMethod("refreshPlan", Continuation::class.java)
                                .invoke(handle.session, continuation)
                        } catch (failure: InvocationTargetException) {
                            throw failure.targetException
                        }
                    }
                    val name = document.javaClass.getMethod("getDisplayName").invoke(document).toString()
                    assertTrue("The session must read the independently published plan", name.startsWith("Default checks "))
                    assertEquals(listOf("app-uid", "runtime"), document.javaClass.getMethod("getCheckIds").invoke(document))
                }
            }
            val report = "Independent Provider and two contributions are available".encodeToByteArray()
            val artifact = data.artifacts.ingest("diagnose.report", "Diagnose report", "text/plain", object : ReadablePayload {
                override fun open(): ArtifactReader = object : ArtifactReader {
                    private val input = report.inputStream()
                    override val size: Long = report.size.toLong()
                    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = input.read(buffer, offset, length)
                    override fun close() = input.close()
                }
            }) as ArtifactIngestResult.Committed
            val exporter = captured.plan.providers.single { it.exactReference.extensionPointId == "lsprivilege.exporter" }.exactReference
            @Suppress("UNCHECKED_CAST")
            val resourceType = type.getMethod("planResourceType").invoke(operation) as ResourceType<Any>
            val library = type.getMethod("resourceLibrary").invoke(operation) as ResourceLibrary
            val providerRecord = library.query(resourceType).single()
            val typed = suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
                try { type.getMethod("prepareResourceReads", ResourceRef::class.java, Continuation::class.java)
                    .invoke(operation, providerRecord.ref, continuation) }
                catch (failure: InvocationTargetException) { throw failure.targetException }
            } as List<*>
            assertTrue(typed.first().toString().startsWith("Default checks "))
            assertEquals("original private heading", typed.last())
            val codec = requireNotNull(resourceType.codec)
            val canonical = library.freeze(providerRecord.ref).bytes
            val sourceContract = ResourceContractId("${resourceType.id}.legacy")
            val converter = captured.plan.providers.single {
                it.exactReference.extensionPointId == "diagnose.planConverter"
            }.exactReference
            val testContext = InstrumentationRegistry.getInstrumentation().context
            val uri = "content://${testContext.packageName}.plugin-archive-test/report"
            suspend fun import(bytes: ByteArray, legacy: Boolean): ResourceMutationResult<Any> {
                AndroidContentUriPluginArchiveSourceDeviceTestProvider.publish(bytes)
                val pending = async {
                    data.importResource(
                        PluginDataImportRequest(resourceType.id, null,
                            if (legacy) sourceContract else resourceType.defaultContract,
                            resourceType.defaultContract, if (legacy) converter else null),
                        library, resourceType, "plan.json", "application/json",
                    )
                }
                val request = withTimeout(10_000) { documentIo.requests.request.filterNotNull().first() }
                assertEquals(AndroidPluginDocumentMode.OPEN, request.mode)
                documentIo.requests.complete(request.id, uri)
                return (pending.await() as PlatformResourceImportResult.Completed<Any>).mutation
            }
            suspend fun export(ref: ResourceRef<*>, expected: ByteArray, view: ResourceExportView? = null) {
                AndroidContentUriPluginArchiveSourceDeviceTestProvider.prepareWrite()
                val pending = async {
                    if (view == null) data.exports.exportResource(library, ref, exporter, "plan.json")
                    else data.exports.exportResource(library, ref, exporter, "plan.json", view)
                }
                val request = withTimeout(10_000) { documentIo.requests.request.filterNotNull().first() }
                documentIo.requests.complete(request.id, uri)
                val fact = pending.await()
                assertEquals(fact.toString(), ExportStatus.COMPLETED, fact.status)
                assertArrayEquals("Diagnose report\n".encodeToByteArray() + expected,
                    AndroidContentUriPluginArchiveSourceDeviceTestProvider.awaitWrite())
            }
            val unavailable = data.exports.exportResource(library, providerRecord.ref, view = ResourceExportView.ORIGINAL_SOURCE)
            assertEquals(ExportStatus.FAILED, unavailable.status)
            val beforeCancelledImport = library.query(resourceType)
            cancellableIo.cancelNextImport = true
            AndroidContentUriPluginArchiveSourceDeviceTestProvider.publish(canonical)
            kotlinx.coroutines.supervisorScope {
                val cancelledImport = async {
                    data.importResource(PluginDataImportRequest(resourceType.id, null,
                        resourceType.defaultContract, resourceType.defaultContract),
                        library, resourceType, "cancelled.json", "application/json")
                }
                val request = withTimeout(10_000) { documentIo.requests.request.filterNotNull().first() }
                documentIo.requests.complete(request.id, uri)
                assertTrue(runCatching { cancelledImport.await() }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            }
            assertEquals(1, cancellableIo.importReads)
            assertTrue(cancellableIo.importClosed)
            assertEquals(beforeCancelledImport, library.query(resourceType))
            val directBytes = " \n${canonical.decodeToString()}\n".encodeToByteArray()
            val direct = import(directBytes, false) as ResourceMutationResult.Committed<Any>
            export(direct.record.ref, directBytes)
            export(direct.record.ref, directBytes, ResourceExportView.ORIGINAL_SOURCE)
            cancellableIo.cancelNextExport = true
            AndroidContentUriPluginArchiveSourceDeviceTestProvider.prepareWrite()
            kotlinx.coroutines.supervisorScope {
                val cancelledExport = async { data.exports.exportResource(library, direct.record.ref) }
                val request = withTimeout(10_000) { documentIo.requests.request.filterNotNull().first() }
                documentIo.requests.complete(request.id, uri)
                assertTrue(runCatching { cancelledExport.await() }.exceptionOrNull() is kotlinx.coroutines.CancellationException)
            }
            assertEquals(1, cancellableIo.exportWrites)
            assertTrue(cancellableIo.exportClosed)
            assertEquals(false, cancellableIo.exportFinished)
            assertArrayEquals(directBytes, AndroidContentUriPluginArchiveSourceDeviceTestProvider.awaitWrite())
            assertArrayEquals(directBytes, library.freeze(direct.record.ref).bytes)
            val originalBytes = "legacy: \n${canonical.decodeToString()}\n".encodeToByteArray()
            val converted = import(originalBytes, true) as ResourceMutationResult.Committed<Any>
            export(converted.record.ref, canonical)
            export(converted.record.ref, originalBytes, ResourceExportView.ORIGINAL_SOURCE)
            val count = library.query(resourceType).size
            assertTrue(import("invalid legacy plan".encodeToByteArray(), true) is ResourceMutationResult.DecodeFailed)
            assertEquals(count, library.query(resourceType).size)
            val editedBytes = canonical.decodeToString().replace("\"notes\":\"\"", "\"notes\":\"edited\"").encodeToByteArray()
            val copy = library.copyAndUpdate(resourceType, converted.record.ref, codec.decode(editedBytes), null)
                as ResourceMutationResult.Committed<Any>
            val updatedBytes = editedBytes.decodeToString().replace("\"edited\"", "\"updated\"").encodeToByteArray()
            val updated = library.update(resourceType, ResourceUpdateRequest(copy.record.ref, copy.record.ref.revision,
                codec.decode(updatedBytes))) as ResourceMutationResult.Committed<Any>
            assertEquals(ResourceDeleteResult.Deleted, library.delete(converted.record.ref, converted.record.ref.revision))
            export(updated.record.ref, updatedBytes)
            export(updated.record.ref, originalBytes, ResourceExportView.ORIGINAL_SOURCE)
            val frozen = (library as HostResourceExportSnapshots).freezeForExport(updated.record.ref, "original.json",
                ResourceExportView.ORIGINAL_SOURCE)
            assertEquals(sourceContract, frozen.contract)
            assertEquals(ResourceExportView.ORIGINAL_SOURCE, frozen.view)
            assertEquals(originalBytes.size.toLong(), frozen.length)
            assertEquals(ResourceDeleteResult.Deleted, library.delete(updated.record.ref, updated.record.ref.revision))
            bootstrap.prepareCaller("diagnose-contributions").runtime.close()
            frozen.use { snapshot ->
                snapshot.payload.open().use { input ->
                    snapshot.close()
                    val actual = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(1024)
                    while (true) {
                        val countRead = input.read(buffer, 0, buffer.size)
                        if (countRead < 0) break
                        actual.write(buffer, 0, countRead)
                    }
                    assertArrayEquals(originalBytes, actual.toByteArray())
                }
            }
            AndroidContentUriPluginArchiveSourceDeviceTestProvider.prepareWrite()
            val export = async { data.exports.exportArtifact(artifact.ref, exporter, "diagnose.txt") }
            val request = withTimeout(10_000) { documentIo.requests.request.filterNotNull().first() }
            assertEquals(AndroidPluginDocumentMode.CREATE, request.mode)
            assertEquals("diagnose.txt", request.suggestedName)
            documentIo.requests.complete(request.id, "content://${testContext.packageName}.plugin-archive-test/report")
            val fact = export.await()
            assertEquals(fact.toString(), ExportStatus.COMPLETED, fact.status)
            assertEquals(exporter, fact.exporterIdentity)
            val expectedExport = "Diagnose report\n".encodeToByteArray() + report
            assertEquals(expectedExport.size.toLong(), fact.bytesWritten)
            assertArrayEquals(expectedExport, AndroidContentUriPluginArchiveSourceDeviceTestProvider.awaitWrite())
            val oldHeading = (library.snapshot<PlanHeading>(direct.record.ref) as ResourceReadResult.Value).value
            val migration = bootstrap.migrateResources(installation, "diagnose.plan-to-legacy")
            assertEquals(migration.toString(), PluginMigrationTerminalStatus.COMMITTED, migration.status)
            val migratedRef = direct.record.ref.copy(revision = direct.record.ref.revision + 1, contract = sourceContract)
            val heading = library.read<PlanHeading>(migratedRef) as ResourceReadResult.Value
            assertEquals(oldHeading.read(), heading.value)
            export(migratedRef, "legacy:".encodeToByteArray() + directBytes)
            assertEquals(PluginMigrationTerminalStatus.ALREADY_COMMITTED,
                bootstrap.migrateResources(installation, "diagnose.plan-to-legacy").status)
            assertEquals(PluginMigrationTerminalStatus.FAILED,
                bootstrap.migrateResources(installation, "diagnose.plan-rejected").status)
            assertEquals(heading.value, (library.read<PlanHeading>(migratedRef) as ResourceReadResult.Value).value)
            assertEquals(heading.value, oldHeading.read())
            val racing = async(kotlinx.coroutines.Dispatchers.Default) { bootstrap.migrateResources(installation, "diagnose.plan-stale") }
            val gate = withTimeout(10_000) {
                var actual: File? = null
                while (actual == null) {
                    actual = root.walkTopDown().singleOrNull { it.isFile && it.name == "migration-gate" }
                    if (actual == null) kotlinx.coroutines.delay(10)
                }
                actual.toPath()
            }
            manager.setFeatureGloballyEnabled(installation, false)
            Files.write(gate.resolveSibling("migration-release"), byteArrayOf(1))
            assertEquals(PluginMigrationTerminalStatus.STALE, racing.await().status)
            assertEquals(heading.value, (library.read<PlanHeading>(migratedRef) as ResourceReadResult.Value).value)
            assertEquals(heading.value, oldHeading.read())

            manager.requestFeatureUninstall(installation)
            Files.delete(distribution.directory.resolve("archive.zip"))
            captured.runtime.close()
            val frozenHeading = suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
                try { type.getMethod("frozenResourceReads", Continuation::class.java).invoke(operation, continuation) }
                catch (failure: InvocationTargetException) { throw failure.targetException }
            }
            assertEquals("original private heading", frozenHeading)
            val result = suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
                try {
                    type.getMethod("checks", Continuation::class.java).invoke(operation, continuation)
                } catch (failure: InvocationTargetException) {
                    throw failure.targetException
                }
            } as List<*>
            val checks = result.map { requireNotNull(it) }
            assertEquals(setOf("app-uid", "runtime"), checks.map { it.javaClass.getMethod("getId").invoke(it) }.toSet())
            assertEquals(2, checks.size)
            val nativeCheck = checks.single { it.javaClass.getMethod("getId").invoke(it) == "runtime" }
            val nativeDetail = nativeCheck.javaClass.getMethod("getDetail").invoke(nativeCheck).toString()
            assertTrue(nativeDetail.contains("native=1; private-jna="))
            assertTrue(nativeDetail.substringAfter("private-jna=").toInt() > 0)
            checks.forEach { check ->
                assertEquals(check.javaClass.getMethod("getDetail").invoke(check).toString(), true,
                    check.javaClass.getMethod("getPassed").invoke(check))
            }
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun settingsAndStorageMigrationsKeepDomainAndCapturedGenerations() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-domain-generations-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir(): File = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store, androidPluginHostCompatibility())
        val retainedRuntimes = mutableListOf<PluginRuntimeSet>()
        try {
            val archive = root.resolve("diagnose-1.0.0.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            val migrationArchive = root.resolve("diagnose-2.0.0.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-2.0.0-android.zip"))
                .use { input -> migrationArchive.outputStream().use(input::copyTo) }
            val migrationDistribution = manager.installDistribution(PathPluginArchiveSource(migrationArchive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val migrationInstallation = InstalledFeatureIdentity(migrationDistribution.archiveSha256,
                migrationDistribution.features.single().id)
            manager.setFeatureGloballyEnabled(migrationInstallation, false)
            val bundle = distribution.declarationCatalog.single().bundles.single()
            val declarations = (bundle.state as DeclarationCatalogState.Available).declarations
            fun publication(id: String): StandardPublicationRef {
                val declaration = declarations.single { it.kind == "operation" && it.id == id }
                return StandardPublicationRef(installation, standardId(bundle.bundleId), bundle.bundle.sha256,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            }
            val caller = publication("diagnose.run.v1")
            manager.setFeatureGloballyEnabled(installation, true)
            val domainA = "diagnose-domain-a"
            val domainB = "diagnose-domain-b"
            manager.putStandardDomain(StandardDomainRecord(domainA, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            manager.putStandardDomain(StandardDomainRecord(domainB, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            assertTrue((manager.standardDomain(domainA) as StandardDomainDiagnostic.Valid).stored.record.visibleFeatures
                .none { it == migrationInstallation })
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Context migration must not start a Container") })

            fun versionOperation(domain: String): Pair<PluginRuntimeSet, Any> {
                val prepared = bootstrap.prepareCaller(domain)
                retainedRuntimes += prepared.runtime
                val route = prepared.plan.providers.single { it.publication.declarationId == "diagnose.version" }
                return prepared.runtime to prepared.runtime.create(route.publication, route.metadata.serviceType)
            }
            fun storagePath(operation: Any, relative: String): java.nio.file.Path = java.nio.file.Paths.get(
                operation.javaClass.getMethod("storagePath", String::class.java).invoke(operation, relative) as String,
            )
            suspend fun invoke(instance: Any, method: String, vararg arguments: Any?): Any? =
                suspendCoroutineUninterceptedOrReturn { continuation ->
                    try {
                        val target = instance.javaClass.methods.single { it.name == method && it.parameterCount == arguments.size + 1 }
                        target.invoke(instance, *(arguments.toList() + continuation).toTypedArray())
                    } catch (failure: InvocationTargetException) {
                        throw failure.targetException
                    }
                }

            val (_, operationA) = versionOperation(domainA)
            val (_, operationB) = versionOperation(domainB)
            invoke(operationA, "setDomainMarker", "domain-a")
            invoke(operationB, "setDomainMarker", "domain-b")
            assertEquals("domain-a", invoke(operationA, "domainSettings"))
            assertEquals("domain-b", invoke(operationB, "domainSettings"))
            assertEquals("domain-a", invoke(operationA, "domainStorage"))
            assertEquals("domain-b", invoke(operationB, "domainStorage"))

            val settingsGate = storagePath(operationA, "settings-migration-gate")
            val settingsMigration = async(kotlinx.coroutines.Dispatchers.Default) {
                bootstrap.migrateSettings(migrationInstallation, domainA, "diagnose.settings-v0-v1")
            }
            withTimeout(10_000) {
                while (!Files.exists(settingsGate)) {
                    check(!settingsMigration.isCompleted) { "Settings migration ended before its gate: ${settingsMigration.await()}" }
                    kotlinx.coroutines.delay(10)
                }
            }
            invoke(operationA, "setDomainSettings", "written-after-capture")
            Files.write(settingsGate.resolveSibling("settings-migration-release"), byteArrayOf(1))
            assertEquals(PluginMigrationTerminalStatus.COMMITTED, settingsMigration.await().status)
            Files.deleteIfExists(settingsGate)
            Files.deleteIfExists(settingsGate.resolveSibling("settings-migration-release"))
            assertEquals(PluginMigrationTerminalStatus.ALREADY_COMMITTED,
                bootstrap.migrateSettings(migrationInstallation, domainA, "diagnose.settings-v0-v1").status)
            assertEquals("written-after-capture", invoke(operationA, "domainSettings"))
            assertEquals("domain-b", invoke(operationB, "domainSettings"))

            val oldStorageRoot = operationA.javaClass.getMethod("storageRoot").invoke(operationA) as String
            val gate = storagePath(operationA, "storage-migration-gate")
            val migration = async(kotlinx.coroutines.Dispatchers.Default) {
                bootstrap.migrateStorage(migrationInstallation, domainA, "diagnose.storage-v0-v1")
            }
            withTimeout(10_000) {
                while (!Files.exists(gate)) {
                    check(!migration.isCompleted) { "Storage migration ended before its gate: ${migration.await()}" }
                    kotlinx.coroutines.delay(10)
                }
            }
            val lateWrite = storagePath(operationA, "late-write.txt")
            Files.write(lateWrite, "written-after-capture".encodeToByteArray())
            Files.write(gate.resolveSibling("storage-migration-release"), byteArrayOf(1))
            val storageMigration = migration.await()
            assertEquals(storageMigration.toString(), PluginMigrationTerminalStatus.COMMITTED, storageMigration.status)
            val selectedBundle = migrationDistribution.declarationCatalog.single().bundles.single()
            val selectedIdentity = listOf(migrationInstallation.featureId.toString(), migrationInstallation.archiveSha256,
                standardId(selectedBundle.bundleId).toString(), selectedBundle.bundle.sha256).joinToString("|")
            fun storedMigrationIdentity(): String = root.walkTopDown()
                .filter { it.isFile && it.name == "storage-authority.json" }
                .map { org.json.JSONObject(it.readText()) }
                .single { it.optString("lastMigrationKey") == storageMigration.idempotencyKey }
                .getString("packageIdentity")
            assertEquals(selectedIdentity, storedMigrationIdentity())
            assertEquals(PluginMigrationTerminalStatus.ALREADY_COMMITTED,
                bootstrap.migrateStorage(migrationInstallation, domainA, "diagnose.storage-v0-v1").status)
            assertEquals(PluginMigrationTerminalStatus.FAILED,
                bootstrap.migrateStorage(migrationInstallation, domainA, "diagnose.storage-rejected").status)
            val managementAfter = (manager.managementSnapshot().standardFeatureManagement as FeatureManagementDiagnostic.Valid).state
            assertTrue(installation in managementAfter.enabled)
            assertTrue(migrationInstallation !in managementAfter.enabled)
            assertTrue((manager.standardDomain(domainA) as StandardDomainDiagnostic.Valid).stored.record.visibleFeatures
                .none { it == migrationInstallation })

            val reopened = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Reopened context must not start a Container") })
            val (reopenedRuntimeA, reopenedOperationA) = versionOperationWithBootstrap(reopened, domainA)
            val (reopenedRuntimeB, reopenedOperationB) = versionOperationWithBootstrap(reopened, domainB)
            retainedRuntimes += reopenedRuntimeA
            retainedRuntimes += reopenedRuntimeB
            assertEquals(selectedIdentity, storedMigrationIdentity())
            assertEquals("migrated:domain-a", invoke(reopenedOperationA, "domainSettings"))
            assertEquals("migrated:domain-a", invoke(reopenedOperationA, "domainStorage"))
            assertEquals("domain-b", invoke(reopenedOperationB, "domainSettings"))
            assertEquals("domain-b", invoke(reopenedOperationB, "domainStorage"))
            assertEquals("domain-a", invoke(operationA, "domainStorage"))
            assertTrue(Files.exists(lateWrite))
            assertTrue(oldStorageRoot != reopenedOperationA.javaClass.getMethod("storageRoot").invoke(reopenedOperationA))
            assertTrue(Files.notExists(storagePath(reopenedOperationA, "late-write.txt")))
            assertEquals("migrated:domain-a", invoke(reopenedOperationA, "domainStorage"))
        } finally {
            retainedRuntimes.asReversed().forEach { runCatching(it::close) }
            root.deleteRecursively()
        }
    }

    private fun versionOperationWithBootstrap(bootstrap: AndroidPluginHostBootstrap, domain: String): Pair<PluginRuntimeSet, Any> {
        val prepared = bootstrap.prepareCaller(domain)
        val route = prepared.plan.providers.single { it.publication.declarationId == "diagnose.version" }
        return prepared.runtime to prepared.runtime.create(route.publication, route.metadata.serviceType)
    }

    @Test
    fun oneCallerBundleUsesBothConcreteVersionsAfterDisableAndWithdrawal() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-callers-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = root.resolve("no-backup").apply { mkdirs() }
            override fun getCodeCacheDir(): File = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store, androidPluginHostCompatibility())
        try {
            fun install(version: String): InstalledPluginDistribution {
                val archive = root.resolve("diagnose-$version.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-$version-android.zip"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                return manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                    PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            val first = install("1.0.0")
            val second = install("2.0.0")
            fun identity(distribution: InstalledPluginDistribution) = InstalledFeatureIdentity(distribution.archiveSha256, distribution.features.single().id)
            fun publication(distribution: InstalledPluginDistribution, id: String): StandardPublicationRef {
                val catalog = distribution.declarationCatalog.single()
                val bundle = catalog.bundles.single()
                val declaration = (bundle.state as DeclarationCatalogState.Available).declarations.single { it.kind == "operation" && it.id == id }
                return StandardPublicationRef(identity(distribution), standardId(bundle.bundleId), bundle.bundle.sha256,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            }
            val entry = publication(first, "diagnose.compareVersions")
            val callerA = publication(first, "diagnose.caller.a")
            val callerB = publication(first, "diagnose.caller.b")
            val versionOne = publication(first, "diagnose.version")
            val versionTwo = publication(second, "diagnose.version")
            val visible = setOf(identity(first), identity(second))
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            manager.putStandardDomain(StandardDomainRecord("diagnose-versions", ExecutionDomain.APP_UID, visible, entry,
                configurations = mapOf(versionOne to JsonObject(mapOf("version" to JsonPrimitive("one"))),
                    versionTwo to JsonObject(mapOf("version" to JsonPrimitive("two")))),
                selections = listOf(
                    StandardCallerSelection(entry, "operation", "diagnose.caller.a", callerA),
                    StandardCallerSelection(entry, "operation", "diagnose.caller.b", callerB),
                    StandardCallerSelection(callerA, "operation", "diagnose.version", versionOne),
                    StandardCallerSelection(callerB, "operation", "diagnose.version", versionTwo),
                    StandardCallerSelection(callerA, "operation", "diagnose.version.singleton", publication(first, "diagnose.version.singleton")),
                    StandardCallerSelection(callerB, "operation", "diagnose.version.singleton", publication(second, "diagnose.version.singleton")),
                    StandardCallerSelection(callerA, "operation", "diagnose.bound.functions", publication(first, "diagnose.bound.functions")),
                    StandardCallerSelection(callerB, "operation", "diagnose.bound.functions", publication(second, "diagnose.bound.functions")),
                )), 0)
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Ordinary Operations must not start a Container") })
            val frozen = bootstrap.prepareCaller("diagnose-versions", PluginRuntimeEnvironment(
                locale = kotlinx.coroutines.flow.MutableStateFlow("en"),
                loggerProvider = { org.apache.logging.log4j.LogManager.getLogger(it) },
                contextRoot = store.resolve("plugin-context"),
                preferencesStoreFactory = ::androidPluginPreferencesStore,
            ))
            frozen.runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver))
            // Inject disagreement into copied real captured declarations; reuse the original fixed Class sources.
            val input = frozen.runtime.input
            val conflictingFeatures = input.features.map { feature ->
                StandardPreparationFeature(feature.installation, feature.archiveLength, feature.archive, feature.featureJson,
                    feature.bundles.map { bundle ->
                        val catalog = bundle.declarationState as DeclarationCatalogState.Available
                        val declarations = catalog.declarations.map { declaration ->
                            if (feature.installation == identity(second) && declaration.id == "diagnose.bound.functions") {
                                assertTrue(declaration.shape.defaultArguments.isNotEmpty())
                                val changed = declaration.shape.defaultArguments.map { signature ->
                                    if (signature.startsWith("genericDefault|")) {
                                        assertTrue(signature.contains("|suspend:false|return:`T`|"))
                                        signature.replace("|suspend:false|return:`T`|", "|suspend:true|return:kotlin.String|")
                                    } else signature
                                }
                                assertTrue(declaration.shape.defaultArguments != changed)
                                declaration.copy(shape = declaration.shape.copy(defaultArguments = changed))
                            } else declaration
                        }
                        StandardPreparationBundle(bundle.id, bundle.sha256, bundle.size, bundle.relativePath, bundle.source,
                            catalog.copy(declarations = declarations))
                    }, feature.origin)
            }
            val conflict = StandardBindingPlan.create(StandardPreparationInput(input.domain, input.management,
                conflictingFeatures, input.eligibleFeatures, input.excluded, input.callerDeclaration),
                frozen.plan.providers.map { it.metadata }) { location, name ->
                frozen.runtime.modules.loader(location).loadClass(name)
            }
            val conflictA = conflict.providers.single { it.publication == callerA }
            assertTrue(conflictA.operationDiagnostics.values.any { it.code == "ContractDefaultConflict" })
            assertTrue(conflictA.operations.containsKey(frozen.plan.providers.single { it.publication == versionOne }.metadata.serviceType))
            assertEquals(JsonObject(emptyMap()), frozen.plan.caller.configuration)
            assertEquals(JsonPrimitive("one"), frozen.plan.providers.single { it.publication == versionOne }.configuration["version"])
            assertEquals(JsonPrimitive("two"), frozen.plan.providers.single { it.publication == versionTwo }.configuration["version"])
            val type = frozen.plan.caller.metadata.serviceType
            val caller = frozen.create(type)
            assertTrue(type.getMethod("optionalAmbiguity").invoke(caller).toString().contains("AmbiguousOperation"))
            val another = frozen.create(type)
            assertNotSame(caller, another)
            val singletons = type.getMethod("singletons").invoke(caller) as List<*>
            val otherSingletons = type.getMethod("singletons").invoke(another) as List<*>
            assertNotSame(singletons[0], singletons[1])
            assertSame(singletons[0], otherSingletons[0])
            assertSame(singletons[1], otherSingletons[1])
            val expectedIdentities = listOf(versionOne, versionTwo).map {
                listOf(it.installation.featureId.toString(), it.installation.archiveSha256,
                    it.bundleId.toString(), it.bundleSha256).joinToString("|")
            }
            assertEquals(expectedIdentities, type.getMethod("identities").invoke(caller))
            assertEquals(true, type.getMethod("sameContract").invoke(caller))
            assertEquals(true, type.getMethod("separateImplementations").invoke(caller))

            // No version helper or resource has been accessed yet. Management now removes both live choices.
            manager.requestFeatureUninstall(identity(first))
            manager.setFeatureGloballyEnabled(identity(second), false)
            assertThrows(StandardPreparationException::class.java) {
                bootstrap.prepareCaller("diagnose-versions")
            }
            listOf(first, second).forEach { distribution ->
                Files.delete(distribution.directory.resolve("archive.zip"))
                distribution.bundles.forEach { Files.delete(distribution.bundleFile(it)) }
            }
            frozen.runtime.close()
            val firstLoader = requireNotNull(singletons[0]).javaClass.classLoader
            val secondLoader = requireNotNull(singletons[1]).javaClass.classLoader
            val jnaName = "com.sun.jna.NativeLibrary"
            assertSame(com.sun.jna.NativeLibrary::class.java, firstLoader.loadClass(jnaName))
            val privateJna = secondLoader.loadClass(jnaName)
            assertNotSame(com.sun.jna.NativeLibrary::class.java, privateJna)
            assertSame(secondLoader, privateJna.classLoader)
            PluginContextScope().use { scope ->
                fun read(source: org.lsposed.lsprivilege.plugin.api.PluginReadableSource): String = source.use {
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(1024)
                    while (true) {
                        val count = it.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        output.write(buffer, 0, count)
                    }
                    output.toString("UTF-8").trim()
                }
                val files = frozen.files(entry, androidPluginHostCompatibility(), scope)
                val file = files.open("diagnose.fixture", null) as org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult.Found
                assertEquals("diagnose-context-services", read(file.source))
                val localization = frozen.localization(entry, kotlinx.coroutines.flow.MutableStateFlow("fr"), androidPluginHostCompatibility(), scope)
                val bundle = localization.openBundle("diagnose", "fr") as org.lsposed.lsprivilege.plugin.api.PluginBundleOpenResult.Found
                assertEquals("en", bundle.actualLocale)
                assertEquals(org.lsposed.lsprivilege.plugin.api.PluginLocaleFallback.DEFAULT, bundle.fallback)
                assertEquals("{\"contextServices\":\"ready\"}", read(bundle.source))
            }
            suspend fun invoke(instance: Any, method: String): Any? = suspendCoroutineUninterceptedOrReturn { continuation ->
                try {
                    type.getMethod(method, Continuation::class.java).invoke(instance, continuation)
                } catch (failure: InvocationTargetException) {
                    throw failure.targetException
                }
            }
            assertEquals(JsonPrimitive("one"), frozen.plan.providers.single { it.publication == versionOne }.configuration["version"])
            assertEquals(JsonPrimitive("two"), frozen.plan.providers.single { it.publication == versionTwo }.configuration["version"])
            assertEquals(listOf("1.0.0", "2.0.0"), invoke(caller, "resourceVersions"))
            assertEquals(listOf("one:1", "two:1"), invoke(caller, "singletonSnapshots"))
            assertEquals(listOf("one:2", "two:2"), invoke(another, "singletonSnapshots"))
            assertEquals(0, invoke(caller, "resourceCount"))
            val catalog = store.resolve("plugin-resources")
                .resolve(versionOne.installation.featureId.groupId)
                .resolve(versionOne.installation.featureId.artifactId)
                .resolve("catalog/resources.db")
            val database = DataDatabase.open(catalog)
            try {
                database.useWriterConnection { connection ->
                    connection.usePrepared("PRAGMA synchronous") { statement ->
                        assertTrue(statement.step())
                        assertEquals("Deletion state must be durable before file removal", 2L, statement.getLong(0))
                    }
                }
            } finally {
                database.close()
            }
            // Abort the actual publication transaction after content preparation.
            BundledSQLiteDriver().open(catalog.toString()).use { connection ->
                connection.prepare("CREATE TRIGGER diagnose_fail_publish BEFORE INSERT ON resource_revisions BEGIN SELECT RAISE(ABORT, 'diagnose publication failure'); END").use { it.step() }
                try {
                    val failure = runCatching { invoke(caller, "compare") }.exceptionOrNull()
                    assertTrue("Resource publication must report its database failure: $failure",
                        failure is androidx.sqlite.SQLiteException)
                    assertEquals(0, invoke(caller, "resourceCount"))
                } finally {
                    connection.prepare("DROP TRIGGER diagnose_fail_publish").use { it.step() }
                }
            }
            assertTrue("The old JSON index must not be written", Files.notExists(catalog.resolveSibling("resources.json")))
            val orphanKeys = BundledSQLiteDriver().open(catalog.toString()).use { connection ->
                connection.prepare("SELECT `key` FROM resource_objects WHERE state = 'PREPARING'").use { statement ->
                    buildList { while (statement.step()) add(statement.getText(0)) }
                }
            }
            assertTrue("The failed real publication must leave content for recovery", orphanKeys.isNotEmpty())
            val objects = requireNotNull(catalog.parent.parent).resolve("object-store/objects")
            orphanKeys.forEach { key -> assertTrue(Files.isRegularFile(objects.resolve("$key.object"))) }
            // Recovery precedes caller admission; no installed archive or valid domain is required for data cleanup.
            val missingDomain = assertThrows(StandardPreparationException::class.java) {
                bootstrap.prepareCaller("diagnose-recovery-domain-absent")
            }
            assertEquals(StandardPreparationFailureCode.DOMAIN_MISSING, missingDomain.code)
            BundledSQLiteDriver().open(catalog.toString()).use { connection ->
                connection.prepare("SELECT COUNT(*) FROM resource_objects WHERE state IN ('PREPARING', 'DELETING')").use { statement ->
                    assertTrue(statement.step())
                    assertEquals("Room recovery must remove orphan state", 0L, statement.getLong(0))
                }
            }
            orphanKeys.forEach { key -> assertTrue("Orphan content must be physically reclaimed", Files.notExists(objects.resolve("$key.object"))) }
            assertEquals(listOf("one:1", "two:1"), type.getMethod("nativeSnapshots").invoke(caller))
            assertEquals(listOf("one:2", "two:2"), type.getMethod("nativeSnapshots").invoke(another))
            val firstJna = (type.getMethod("jnaSnapshots").invoke(caller) as List<*>).map { it.toString() }
            val secondJna = (type.getMethod("jnaSnapshots").invoke(another) as List<*>).map { it.toString() }
            assertEquals(listOf("one", "two"), firstJna.map { it.substringBefore(':') })
            assertEquals(listOf("one", "two"), secondJna.map { it.substringBefore(':') })
            val firstCounts = firstJna.map { it.substringAfter(':').toInt() }
            val secondCounts = secondJna.map { it.substringAfter(':').toInt() }
            assertTrue(firstCounts.all { it > 0 })
            assertEquals(firstCounts.map { it + 1 }, secondCounts)
            assertEquals(listOf("diagnose.document.v7", "diagnose.document.v7"), type.getMethod("resourceContracts").invoke(caller))
            assertEquals(expectedIdentities, type.getMethod("selfReturns").invoke(caller))
            assertEquals(expectedIdentities.reversed(), type.getMethod("peerIdentities").invoke(caller))
            assertEquals(expectedIdentities.reversed(), type.getMethod("nestedValues").invoke(caller))
            assertEquals(listOf("one:field", "two:field"), type.getMethod("fieldValues").invoke(caller))
            fun boundResults(count: Int) = listOf("one", "two").map { version ->
                listOf("$version:$count", "other:$version:$count", "$version:$count", "42", "generic", "null",
                    "int:7", "string:overload", "context:value", "ints:3", "strings:a,b", "${count * 2 - 1}:$version:${count * 2 - 1}", "${count * 2}:null", "7:$version:7", "generic-default", "$version:3", "context-default", "extension-default", "$version:5", "9:2.5", "mask:0:310:32", "mask:7:31:320", version, version, "continuation-default", "$version:input:callback")
            }
            assertEquals(boundResults(1), invoke(caller, "boundFunctions"))
            assertEquals(boundResults(2), invoke(caller, "boundFunctions"))
            assertEquals(boundResults(1), invoke(another, "boundFunctions"))
            fun classDefaultResults(count: Int) = listOf("one", "two").map { version ->
                listOf("${count * 2 - 1}:$version:${count * 2 - 1}", "${count * 2}:null", "7:$version:7", "8:explicit",
                    "class-generic", "$version:9:2.5")
            }
            assertEquals(classDefaultResults(1), invoke(caller, "classDefaults"))
            assertEquals(classDefaultResults(2), invoke(caller, "classDefaults"))
            assertEquals(classDefaultResults(1), invoke(another, "classDefaults"))
            assertEquals(listOf("one:1", "two:1"), invoke(caller, "compare"))
            assertEquals(listOf("one:1", "two:1"), invoke(another, "compare"))
            assertEquals(listOf("one:2", "two:2"), invoke(caller, "compare"))
            assertTrue(Files.list(store.resolve("prepared")).use { it.findAny().isPresent })
        } finally {
            root.deleteRecursively()
        }
    }
}
