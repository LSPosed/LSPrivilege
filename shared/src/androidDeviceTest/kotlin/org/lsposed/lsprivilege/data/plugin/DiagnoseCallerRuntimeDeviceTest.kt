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
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.ResourceExportView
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
    fun savedPluginChoicesIgnoreMissingCallerAndKeepDirectExtensionEditable() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-saved-environment-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            fun install(name: String): InstalledPluginDistribution {
                val archive = root.resolve(name)
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/$name"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                return manager.installDistribution(PathPluginArchiveSource(archive.toPath(), PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            val providerDistribution = install("diagnose-plan-provider-1.0.0-android.zip")
            val secondDistribution = install("diagnose-2.0.0-android.zip")
            fun identity(distribution: InstalledPluginDistribution, artifact: String) = InstalledFeatureIdentity(
                distribution.releases.single { it.identity.id == artifact }.identity)
            val requester = identity(providerDistribution, "diagnose")
            val provider = identity(providerDistribution, "diagnose-plan-provider")
            val second = identity(secondDistribution, "diagnose")
            fun publication(owner: InstalledFeatureIdentity, matches: (StaticPluginDeclaration) -> Boolean): StandardPublicationRef {
                val distribution = if (owner != second) providerDistribution else secondDistribution
                val (module, declaration) = distribution.declarationCatalog.single { it.release == owner.release }.modules.flatMap { module ->
                    (module.state as DeclarationCatalogState.Available).declarations.map { module to it }
                }.single { (_, declaration) -> declaration.publication != null && matches(declaration) }
                return StandardPublicationRef(owner, module.moduleId, declaration.kind, declaration.id,
                    requireNotNull(declaration.publication).publicationId)
            }
            val versionTwo = publication(second) { it.kind == "operation" && it.id == "diagnose.version" }
            val providerEntry = publication(provider) { it.kind == "contribution" && it.contract?.id == "diagnose.planProviders" }
            val visible = setOf(requester, provider, second)
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            val selections = listOf(StandardCallerSelection(requester, "operation", "diagnose.version", versionTwo),
                StandardCallerSelection(requester, "extension-point", "diagnose.planProviders", providerEntry))
            manager.putStandardDomain(StandardDomainRecord("saved", ExecutionDomain.APP_UID, visible, selections = selections), 0)
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Selection inspection must not execute Container") })
            fun target(kind: String, id: String) = org.lsposed.lsprivilege.PluginEntrySelectionTarget(
                org.lsposed.lsprivilege.PluginEntrySelectionTargetKind.SAVED_SELECTION, "saved", requester.release.authorPackage, requester.release.groupPackage,
                requester.release.id, requester.release.versionCode, requester.release.contractHash,
                contractKind = kind, contractId = id)
            fun stored() = (manager.standardDomain("saved") as StandardDomainDiagnostic.Valid).stored
            val operationTarget = target("operation", "diagnose.version")
            assertTrue(requireNotNull(bootstrap.preparePluginEntrySelection(operationTarget).request).choices.single().candidates.size == 2)
            val extensionTarget = target("extension-point", "diagnose.planProviders")
            assertEquals(1, requireNotNull(bootstrap.preparePluginEntrySelection(extensionTarget).request).choices.single().candidates.size)
            assertEquals(null, stored().record.caller)
            val before = stored()
            manager.putStandardDomain(StandardDomainRecord("saved", ExecutionDomain.APP_UID, visible, versionTwo, selections), before.revision)
            manager.setFeatureGloballyEnabled(second, false)
            val staleCaller = bootstrap.preparePluginEntrySelection(operationTarget)
            val request = requireNotNull(staleCaller.request)
            val choice = request.choices.single()
            assertEquals(requester, choice.candidates.single().publication.installation)
            bootstrap.selectEntryImplementations(request, listOf(org.lsposed.lsprivilege.PluginEntrySelection(choice, choice.candidates.single())))
            assertEquals(versionTwo, stored().record.caller)
            assertTrue(bootstrap.preparePluginEntrySelection(extensionTarget).request != null)
            assertEquals(providerEntry, stored().record.selections.single { it.contractId == "diagnose.planProviders" }.implementation)
        } finally { root.deleteRecursively() }
    }

    private suspend fun createPlan(definition: Any): Unit = suspendCoroutineUninterceptedOrReturn { continuation ->
        try { definition.javaClass.getMethod("createPlan", Continuation::class.java).invoke(definition, continuation) }
        catch (failure: InvocationTargetException) { throw failure.targetException }
    }
    @Test
    fun platformPayloadAdmissionUsesRealDiagnoseDistribution() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-platform-").toFile()
        fun unpack(bytes: ByteArray): LinkedHashMap<String, ByteArray> = linkedMapOf<String, ByteArray>().also { files ->
            java.util.zip.ZipInputStream(bytes.inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    if (!entry.isDirectory) files[entry.name] = zip.readBytes()
                }
            }
        }
        fun pack(files: Map<String, ByteArray>): ByteArray = java.io.ByteArrayOutputStream().also { bytes ->
            java.util.zip.ZipOutputStream(bytes).use { zip ->
                files.forEach { (name, content) ->
                    zip.putNextEntry(java.util.zip.ZipEntry(name)); zip.write(content); zip.closeEntry()
                }
            }
        }.toByteArray()
        val original = requireNotNull(javaClass.classLoader!!.getResourceAsStream(
            "diagnose-distributions/diagnose-1.0.0-android.zip")).use { it.readBytes() }
        try {
            for (variant in listOf("foreign-platform", "future-api", "wrong-native", "valid")) {
                val folder = root.resolve(variant).apply { mkdirs() }
                val context = object : ContextWrapper(application) {
                    override fun getNoBackupFilesDir() = folder.resolve("no-backup").apply { mkdirs() }
                    override fun getExternalFilesDir(type: String?) = folder.resolve("external").apply { mkdirs() }
                    override fun getCodeCacheDir() = folder.resolve("code-cache").apply { mkdirs() }
                }
                val distribution = unpack(original)
                val bundlePath = distribution.keys.single { it.endsWith("-android.jar") }
                val old = distribution.getValue(bundlePath)
                val bundle = unpack(old)
                val mapper = com.fasterxml.jackson.databind.ObjectMapper()
                val pluginConf = mapper.readTree(bundle.getValue("META-INF/lsprivilege/plugin.conf")) as
                    com.fasterxml.jackson.databind.node.ObjectNode
                if (variant == "foreign-platform" || variant == "future-api") {
                    val target = pluginConf.get("target") as com.fasterxml.jackson.databind.node.ObjectNode
                    if (variant == "foreign-platform") target.put("platform", "jvm")
                    else target.put("minimumApi", android.os.Build.VERSION.SDK_INT + 1)
                    bundle["META-INF/lsprivilege/plugin.conf"] = mapper.writeValueAsBytes(pluginConf)
                } else if (variant == "wrong-native") {
                    val path = "jni/${androidPluginHostAbi()}/libdiagnose_counter.so"
                    val bytes = bundle.getValue(path).copyOf()
                    bytes[18] = 0; bytes[19] = 0
                    bundle[path] = bytes
                    val fact = pluginConf.get("nativeLibraries").single { it.get("path").asText() == path }
                    (fact as com.fasterxml.jackson.databind.node.ObjectNode).put("sha256", dataSha256(bytes))
                    bundle["META-INF/lsprivilege/plugin.conf"] = mapper.writeValueAsBytes(pluginConf)
                }
                val changed = pack(bundle)
                distribution[bundlePath] = changed
                val archive = folder.resolve("diagnose.zip").apply { writeBytes(pack(distribution)) }
                val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
                val installation = runCatching { manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                    PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED))) }
                if (variant == "foreign-platform") {
                    val failure = requireNotNull(installation.exceptionOrNull()) { "Foreign platform was installed" }
                    assertTrue(failure.toString(), failure.message.orEmpty().contains("Unsupported plugin platform"))
                    continue
                }
                val installed = installation.getOrThrow()
                val identity = InstalledFeatureIdentity( installed.releases.single().identity)
                val catalog = installed.declarationCatalog.single().modules.single { it.moduleId == "main" }
                val declaration = (catalog.state as DeclarationCatalogState.Available).declarations.single {
                    it.kind == "operation" && it.id == "diagnose.version"
                }
                val caller = StandardPublicationRef(identity, catalog.moduleId,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
                manager.setFeatureGloballyEnabled(identity, true)
                manager.putStandardDomain(StandardDomainRecord("platform", ExecutionDomain.APP_UID, setOf(identity), caller), 0)
                val result = runCatching { AndroidPluginHostBootstrap(context,
                    PluginRunLauncher { error("Platform admission must not start Container") }).prepareCaller("platform") }
                if (variant == "valid") {
                    val prepared = result.getOrThrow()
                    prepared.runtime.use {
                        val operation = prepared.create(prepared.plan.caller.metadata.serviceType)
                        assertEquals("one:1", operation.javaClass.getMethod("nativeSnapshot").invoke(operation))
                    }
                } else {
                    val failure = requireNotNull(result.exceptionOrNull()) { "$variant reached a caller" }
                    val messages = generateSequence(failure) { it.cause }.joinToString { it.message.orEmpty() }
                    val expected = if (variant == "wrong-native") "IncompatibleNativePayload" else "IncompatiblePlatformPayload"
                    assertTrue("$variant failed at the wrong boundary: $messages", messages.contains(expected))
                }
            }
        } finally { root.deleteRecursively() }
    }


    @Test
    fun dataImportAndExporterFailuresPreserveSourcesAndReportExactFacts() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-data-failures-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        var runtime: PluginRuntimeSet? = null
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity( distribution.releases.single().identity)
            val bundle = distribution.declarationCatalog.single().modules.single { it.moduleId == "main" }
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, bundle.moduleId,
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
                val exporterClass = captured.runtime.contribution(exporter, org.lsposed.lsprivilege.plugin.api.host.extensionpoint.exporter.Exporter::class.java).javaClass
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
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val runtimes = mutableListOf<PluginRuntimeSet>()
        val dataViews = mutableListOf<PluginDataRuntime>()
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity( distribution.releases.single().identity)
            val bundle = distribution.declarationCatalog.single().modules.single { it.moduleId == "main" }
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, bundle.moduleId,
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
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        var runtime: PluginRuntimeSet? = null
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity( distribution.releases.single().identity)
            val bundle = distribution.declarationCatalog.single().modules.single { it.moduleId == "main" }
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, bundle.moduleId,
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
            val value = requireNotNull(ResourceDataMapping().construct(
                """{"schemaRevision":1,"displayName":"pending export","checkIds":["app-uid"],"notes":""}""", type.dataType))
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
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val runtimes = mutableListOf<PluginRuntimeSet>()
        try {
            val manager = PluginManager(store)
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity( distribution.releases.single().identity)
            val bundle = distribution.declarationCatalog.single().modules.single { it.moduleId == "main" }
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(installation, bundle.moduleId,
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
            fun value(type: ResourceType<Any>, name: String): Any = requireNotNull(ResourceDataMapping().construct(
                """{"schemaRevision":1,"displayName":"$name","checkIds":["app-uid"],"notes":""}""",
                type.dataType,
            ))
            fun frozenValue(type: ResourceType<Any>, bytes: ByteArray): Any =
                requireNotNull(ResourceDataMapping().construct(bytes.decodeToString(), type.dataType))
            fun name(value: Any) = value.javaClass.getMethod("getDisplayName").invoke(value) as String
            val resourceRoot = store.resolve("plugin-resources")
                .resolve(installation.featureId.groupPackage).resolve(installation.featureId.id)
            val databasePath = resourceRoot.resolve("catalog/resources.db")
            Files.createDirectories(databasePath.parent)
            DataDatabase.open(databasePath).let { db ->
                try { db.resources().objects() } finally { db.close() }
            }
            val orphanKey = java.util.UUID.randomUUID().toString()
            val orphanBytes = "old migration output".encodeToByteArray()
            val orphanDigest = java.security.MessageDigest.getInstance("SHA-256").digest(orphanBytes)
                .joinToString("") { "%02x".format(it.toInt() and 255) }
            val orphan = resourceRoot.resolve("object-store/objects/$orphanKey.object")
            Files.createDirectories(orphan.parent)
            Files.write(orphan, orphanBytes)
            BundledSQLiteDriver().open(databasePath.toString()).use { db ->
                listOf(
                    "ALTER TABLE resource_objects ADD COLUMN schemaJson TEXT",
                    "ALTER TABLE resource_objects ADD COLUMN bodyJson TEXT",
                    "CREATE TABLE resource_schemas (scopeId TEXT NOT NULL PRIMARY KEY, version INTEGER NOT NULL)",
                    "CREATE TABLE resource_migration_commits (`key` TEXT NOT NULL PRIMARY KEY, selectionIdentity TEXT NOT NULL, generation INTEGER NOT NULL)",
                    "CREATE TABLE resource_migration_outputs (commitKey TEXT NOT NULL, id TEXT NOT NULL, mediaType TEXT NOT NULL, objectKey TEXT NOT NULL, length INTEGER NOT NULL, digest TEXT NOT NULL, contractId TEXT, PRIMARY KEY(commitKey,id))",
                    "PRAGMA user_version = 4",
                ).forEach { sql -> db.prepare(sql).use { it.step() } }
                db.prepare("INSERT INTO resource_objects (`key`,length,digest,owner,state) VALUES (?,?,?,'resource-migration-outputs','READY')").use {
                    it.bindText(1, orphanKey); it.bindLong(2, orphanBytes.size.toLong()); it.bindText(3, orphanDigest); it.step()
                }
                db.prepare("INSERT INTO content_owners (owner,objectKey) VALUES ('resource-migration-outputs',?)").use {
                    it.bindText(1, orphanKey); it.step()
                }
            }
            val (first, firstType) = open()
            val original = (first.create(firstType, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(value(firstType, "first")))
                as ResourceMutationResult.Committed).record
            assertTrue(Files.notExists(orphan))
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
            val beforeRecords = first.query(compatible)
            assertEquals(ResourceMutationResult.UnsupportedContract(unsupported),
                first.create(compatible, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(ignored, contract = unsupported)))
            assertEquals(beforeRecords, first.query(compatible))
            val legacy = (first.create(compatible, org.lsposed.lsprivilege.plugin.api.ResourceCreateRequest(
                value(firstType, "legacy"), contract = alternate)) as ResourceMutationResult.Committed).record
            assertEquals(alternate, legacy.ref.contract)
            assertEquals("legacy", name(frozenValue(firstType, first.freeze(legacy.ref).bytes)))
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
                    assertEquals("first", name(frozenValue(firstType, output.toByteArray())))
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
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-provider-domains-").toRealPath().toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store)
        val noContainer = PluginRunLauncher { error("Provider preparation must not launch a Container") }
        fun identity(distribution: InstalledPluginDistribution, artifactId: String) =
            InstalledFeatureIdentity( distribution.releases.single {
                it.identity.id == artifactId
            }.identity)
        fun publication(distribution: InstalledPluginDistribution, installation: InstalledFeatureIdentity,
            point: String, contributionId: String? = null): StandardPublicationRef {
            val (bundle, declaration) = distribution.declarationCatalog.single { it.release == installation.featureId }
                .modules.flatMap { bundle ->
                    (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
                }.single { (_, declaration) -> declaration.kind == "contribution" && declaration.contract?.id == point &&
                    (contributionId == null || declaration.id == contributionId) }
            return StandardPublicationRef(installation, bundle.moduleId,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
        }
        fun selected(session: Any) = session.javaClass.getDeclaredField("selected").apply { isAccessible = true }.get(session)
        fun count(runtime: PluginRuntimeSet, route: StandardProviderRoutes, name: String): Int {
            val loader = runtime.modules.loader(route.metadata.location)
            val type = loader
                .loadClass("org.lsposed.lsprivilege.firstparty.diagnose.planprovider.DefaultDiagnosePlanProvider")
            assertSame("Provider counters must come from the selected exact module", loader, type.classLoader)
            val counters = type.getDeclaredField("${name}ByInstallation").apply { isAccessible = true }.get(null) as Map<*, *>
            val installation = route.publication.installation
            val release = installation.featureId
            val key = "${release.authorPackage}:${release.groupPackage}:${release.id}:${release.versionCode}:${release.contractHash}"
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
            val caller = identity(distributions.first(), "diagnose")
            val providerInstallations = distributions.drop(1).zip(listOf("1.0.0", "2.0.0")).map { (distribution, version) ->
                identity(distribution, "diagnose-plan-provider")
            }
            val visible = (listOf(caller) + providerInstallations).toSet()
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            val attack = publication(distributions.first(), caller, "lsprivilege.attack",
                "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition")
            val providers = distributions.drop(1).zip(providerInstallations).map { (distribution, installation) ->
                publication(distribution, installation, "diagnose.planProviders")
            }
            val domains = providers.mapIndexed { index, provider ->
                val domain = "diagnose-provider-domain-$index"
                manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, visible, attack,
                    selections = listOf(StandardCallerSelection(attack.installation, "extension-point", "diagnose.planProviders", provider))), 0)
                domain
            }
            repeat(2) {
                domains.zip(providers).forEach { (domain, expectedProvider) ->
                    val reopened = PluginManager(store)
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
                                    createPlan(handle.definition)
                                    assertEquals(1, count(runtime, route, "constructionCount"))
                                    assertEquals(1, count(runtime, route, "prepareCount"))
                                    val unselected = captured.plan.providers.single {
                                        it.publication in providers && it.publication != expectedProvider
                                    }
                                    assertEquals(0, count(runtime, unselected, "constructionCount"))
                                    assertEquals(0, count(runtime, unselected, "prepareCount"))
                                    val ref = selected(handle.definition) as ResourceRef<*>
                                    val definition = runtime.contribution(route.exactReference, org.lsposed.lsprivilege.plugin.api.host.extensionpoint.ProviderDefinition::class.java)
                                    @Suppress("UNCHECKED_CAST")
                                    val type = definition.resourceType as ResourceType<Any>
                                    runtime.contextForAttack(captured.plan.caller.exactReference).use { callerContext ->
                                        val record = callerContext.resourceLibrary.query(type).single { it.ref == ref }
                                        assertEquals(org.lsposed.lsprivilege.plugin.api.ResourceOrigin.Provider(route.exactReference), record.origin)
                                        val read = callerContext.resourceLibrary.read(type, record.ref, record.ref.revision) as ResourceReadResult.Value
                                        val name = read.value.javaClass.getMethod("getDisplayName").invoke(read.value) as String
                                        assertTrue(name.startsWith("Default checks [${expectedProvider.installation.featureId.versionCode}] "))
                                    }
                                }
                            }
                        }
                    }
                    assertEquals(stored.revision, (reopened.standardDomain(domain) as StandardDomainDiagnostic.Valid).stored.revision)
                }
            }
            manager.requestFeatureUninstall(providerInstallations.first())
            val captured = AndroidPluginHostBootstrap(context, noContainer).prepareCaller(domains.first())
            captured.runtime.use { runtime ->
                val remaining = captured.plan.providers.single { it.publication == providers.last() }
                runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver)).use { data ->
                    runtime.openAttackHost(data, runtime.runCoordinator(data, root.toPath().resolve("runs"), noContainer),
                        domains.first(), ExecutionDomain.APP_UID).use { host ->
                        host.open(captured.plan.caller.exactReference).use { handle ->
                            val error = runCatching { createPlan(handle.definition) }.exceptionOrNull()
                            assertTrue(error?.message.orEmpty().contains("SelectedPublicationUnavailable"))
                            assertEquals(null, selected(handle.definition))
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
            override fun getExternalFilesDir(type: String?): File = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir(): File = root.resolve("code-cache").apply { mkdirs() }
        }
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
        val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Discovery must not launch a Container") })
        val domain = "default-app-uid"
        val visible = linkedSetOf<InstalledFeatureIdentity>()
        var revision = manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, visible), 0).revision
        try {
            assertEquals(PluginHostBootstrapState.NoCallerSelected, bootstrap.openPreparedHost())
            assertTrue(bootstrap.attackEntries().isEmpty())
            assertEquals(revision, (manager.standardDomain(domain) as StandardDomainDiagnostic.Valid).stored.revision)
            listOf("1.0.0", "2.0.0").forEachIndexed { index, version ->
                val archive = root.resolve("diagnose-$version.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-$version-android.zip"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                    PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
                val identity = InstalledFeatureIdentity( distribution.releases.single().identity)
                visible += identity
                manager.setFeatureGloballyEnabled(identity, true)
                // Global enablement alone must not offer a caller outside this Host domain.
                assertTrue(bootstrap.attackEntries().none { it.exactRef.module.plugin.release == identity.release })
                revision = manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, visible), revision).revision
                assertEquals(PluginHostBootstrapState.NoCallerSelected, bootstrap.openPreparedHost())
                assertTrue(bootstrap.attackEntries().any { it.exactRef.module.plugin.release == identity.release })
                val bundle = distribution.declarationCatalog.single().modules.single { it.moduleId == "main" }
                val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                    .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
                val caller = StandardPublicationRef(identity, bundle.moduleId,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
                revision = manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, visible, caller), revision).revision
                val opened = bootstrap.openPreparedHost() as PluginHostBootstrapState.NoAttackSelected
                opened.runtime.use { host ->
                    val entries = host.attacks.entries()
                    assertEquals(2 * (index + 1), entries.size)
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

    @Test
    fun javaCppVersionsRemainIndependentAfterWithdrawal() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-javacpp-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?): File = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir(): File = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store)
        val runtimes = mutableListOf<PluginRuntimeSet>()
        val operations = mutableListOf<Any>()
        fun call(operation: Any, name: String, value: Int? = null): Any? =
            if (value == null) operation.javaClass.getMethod(name).invoke(operation)
            else operation.javaClass.getMethod(name, Int::class.javaPrimitiveType).invoke(operation, value)
        try {
            val distributions = listOf("1.0.0", "2.0.0").map { version ->
                val archive = root.resolve("diagnose-$version.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-$version-android.zip"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                    PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("JavaCPP must use the ordinary plugin runtime") })
            distributions.forEachIndexed { index, distribution ->
                val identity = InstalledFeatureIdentity( distribution.releases.single().identity)
                val bundle = distribution.declarationCatalog.single().modules.single { it.moduleId == "main" }
                val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                    .single { it.kind == "operation" && it.id == "diagnose.javacpp" }
                val publication = StandardPublicationRef(identity, bundle.moduleId,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
                manager.setFeatureGloballyEnabled(identity, true)
                val domain = "diagnose-javacpp-$index"
                manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, setOf(identity), publication), 0)
                val prepared = bootstrap.prepareCaller(domain)
                runtimes += prepared.runtime
                operations += prepared.create(prepared.plan.caller.metadata.serviceType)
                manager.requestFeatureUninstall(identity)
                Files.delete(distribution.directory.resolve("archive.zip"))
                distribution.bundles.map(distribution::bundleFile).distinct().forEach(Files::delete)
                prepared.runtime.close()
            }
            val (one, two) = operations
            assertNotSame(one.javaClass.classLoader, two.javaClass.classLoader)
            assertEquals("1.5.13", call(one, "allocate", 13))
            assertEquals("1.5.14", call(two, "allocate", 14))
            assertEquals(13, call(one, "read"))
            assertEquals(14, call(two, "read"))
            call(one, "write", 31)
            assertEquals(31, call(one, "read"))
            assertEquals(14, call(two, "read"))
            call(two, "write", 41)
            assertEquals(31, call(one, "read"))
            assertEquals(41, call(two, "read"))
            val paths = operations.map { call(it, "nativePath") as String }
            assertTrue(paths[0] != paths[1])
            val maps = File("/proc/self/maps").readText()
            paths.forEach { assertTrue("Native library is not mapped: $it", maps.contains(it)) }
            android.util.Log.i("DiagnoseJavaCpp", "JavaCPP 1.5.13 + 1.5.14, native allocation and independent writes passed; paths=$paths")
        } finally {
            operations.asReversed().forEach { runCatching { call(it, "close") } }
            runtimes.asReversed().forEach { runCatching(it::close) }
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
    fun nativeCallerReleasesMaterialAfterJniAndJnaCalls() = runBlocking {
        assertCallerReclaimed(useResource = false, useNative = true)
    }

    @Test
    fun repeatedCallerReleaseRecordsResourceTrend() = runBlocking {
        repeat(3) { round ->
            assertCallerReclaimed(useResource = false, measurePrepare = true)
            val descriptors = File("/proc/self/fd").listFiles().orEmpty().mapNotNull { file ->
                runCatching { Files.readSymbolicLink(file.toPath()).toString() }.getOrNull()
            }.sorted()
            val threads = File("/proc/self/task").listFiles().orEmpty().mapNotNull { directory ->
                runCatching { directory.resolve("comm").readText().trim() }.getOrNull()
            }.sorted()
            val rss = File("/proc/self/status").readLines().single { it.startsWith("VmRSS:") }.trim()
            android.util.Log.i("DiagnoseReclamation", "round=$round $rss fd=${descriptors.size} threads=${threads.size}")
            android.util.Log.i("DiagnoseReclamation", "round=$round descriptors=$descriptors")
            android.util.Log.i("DiagnoseReclamation", "round=$round threads=$threads")
            assertTrue("Retired caller files must not remain open", descriptors.none { "diagnose-reclamation-" in it })
        }
    }

    @Test
    fun resourceImportUsesSelectedConverterWithoutCallerFacts() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-converter-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        var runtime: PluginRuntimeSet? = null
        var data: PluginDataRuntime? = null
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            val archive = root.resolve("diagnose.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val installed = manager.installDistribution(PathPluginArchiveSource(archive.toPath(), PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val identity = InstalledFeatureIdentity( installed.releases.single().identity)
            val bundle = installed.declarationCatalog.single().modules.single { it.moduleId == "main" }
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations.single { it.id == "diagnose.version" }
            val caller = StandardPublicationRef(identity, bundle.moduleId,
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
            val wrongKind = captured.plan.providers.single { it.exactReference.extensionPointId == "lsprivilege.exporter" }.exactReference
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
        fun release() { runtime?.close(); runtime = null; operation = null }
    }

    @Test
    fun packagedResourcesKeepExactViewsAndRestoreFilesWithoutDecoding() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-package-resource-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store)
        val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("No Container expected") })
        val views = mutableListOf<PackageView>()
        try {
            val installed = listOf("1.0.0", "2.0.0").map { version ->
                val archive = root.resolve("diagnose-$version.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-$version-android.zip"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                manager.installDistribution(PathPluginArchiveSource(archive.toPath(), PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            val identities = installed.map { InstalledFeatureIdentity( it.releases.single().identity) }
            val domains = mutableSetOf<String>()
            fun capture(index: Int): PackageView {
                val distribution = installed[index]
                val identity = identities[index]
                val bundle = distribution.declarationCatalog.single().modules.single { it.moduleId == "main" }
                val declaration = (bundle.state as DeclarationCatalogState.Available).declarations.single { it.id == "diagnose.version" }
                val entry = StandardPublicationRef(identity, bundle.moduleId,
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
            second.release()
            withTimeout(15_000) {
                while (reclaimedFile.exists()) { System.gc(); kotlinx.coroutines.delay(50) }
            }
            val restored = capture(1)
            val restoredRef = inspect(restored, "package-two", automatic = false)
            assertEquals(secondRef, restoredRef)
            assertTrue(objectPath(restoredRef).isFile)
            assertTrue(objectPath(restoredRef) != reclaimedFile)
            assertEquals("package-one", (first.library().read<PlanHeading>(firstRef) as ResourceReadResult.Value).value.displayName)
        } finally {
            views.forEach(PackageView::release)
            root.deleteRecursively()
        }
    }

    @Test
    fun hostPreparesOnlyRequestedOperationEntryBeforeEffects() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.canonicalFile.toPath(), "diagnose-entry-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
        val effects = "lsprivilege.diagnose.entry.effects"
        val previous = System.getProperty(effects)
        val runtimes = mutableListOf<PluginRuntimeSet>()
        try {
            System.setProperty(effects, "0")
            val distributions = listOf("1.0.0", "2.0.0").map { version ->
                val archive = root.resolve("$version.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-$version-android.zip"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                manager.installDistribution(PathPluginArchiveSource(archive.toPath(), PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            fun identity(index: Int) = distributions[index].let { InstalledFeatureIdentity( it.releases.single().identity) }
            fun publication(index: Int, id: String): StandardPublicationRef {
                val (module, declaration) = distributions[index].declarationCatalog.single().modules.flatMap { module ->
                    (module.state as DeclarationCatalogState.Available).declarations.map { module to it }
                }.single { it.second.kind == "operation" && it.second.id == id }
                return StandardPublicationRef(identity(index), module.moduleId, declaration.kind,
                    declaration.id, requireNotNull(declaration.publication).publicationId)
            }
            val visible = setOf(identity(0), identity(1))
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            manager.putStandardDomain(StandardDomainRecord("entry", ExecutionDomain.APP_UID, visible, publication(0, "diagnose.entry")), 0)
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Entry preparation does not execute a Container") })
            val caller = bootstrap.prepareCaller("entry").also { runtimes += it.runtime }
            val ready = org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.Ready
            assertEquals(ready, caller.prepareEntry("independent", "()Ljava/lang/String;"))
            assertEquals(ready, caller.prepareEntry("typeOnly", "()Ljava/lang/String;"))
            assertEquals(ready, caller.prepareEntry("optionalMissing", "()Z"))
            val missing = caller.prepareEntry("requiredMissing", "()Lorg/lsposed/lsprivilege/firstparty/diagnose/DiagnoseMissingOperation;") as
                org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.Unavailable
            assertTrue(missing.diagnostics.any { it.code == "MissingOperation" })
            val need = caller.prepareEntry("selectedVersion", "()Ljava/lang/String;") as
                org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.NeedsSelection
            assertEquals(listOf("diagnose.version"), need.choices.map { it.contractId })
            assertEquals(2, need.choices.single().candidates.size)
            val optional = caller.prepareEntry("optionalVersion", "()Ljava/lang/String;") as
                org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.NeedsSelection
            assertEquals(need.choices, optional.choices)
            assertThrows(org.lsposed.lsprivilege.plugin.host.StandardEntryPreparationException::class.java) {
                caller.create(caller.plan.caller.metadata.serviceType, "selectedVersion", "()Ljava/lang/String;")
            }
            assertEquals("0", System.getProperty(effects))
            val bound = caller.prepareEntry("boundFunction", "()Ljava/lang/String;") as
                org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.NeedsSelection
            assertEquals(listOf("diagnose.bound.functions"), bound.choices.map { it.contractId })
            val dynamic = caller.prepareEntry("conditional", "(Z)Ljava/lang/String;") as
                org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.Unavailable
            assertTrue(dynamic.diagnostics.any { it.code == "UnknownOperationRequirement" })
            // Cancelling preparation leaves the domain untouched and executes no factory.
            caller.runtime.close()
            assertEquals(need.revision, (manager.standardDomain("entry") as StandardDomainDiagnostic.Valid).stored.revision)
            assertEquals("0", System.getProperty(effects))
            manager.setFeatureGloballyEnabled(identity(1), false)
            val choice = StandardCallerSelection(need.choices.single().caller.installation, "operation", "diagnose.version", publication(1, "diagnose.version"))
            assertThrows(IllegalArgumentException::class.java) { manager.selectEntryImplementations(need, listOf(choice)) }
            manager.setFeatureGloballyEnabled(identity(1), true)
            manager.selectEntryImplementations(need, listOf(choice))
            val selected = bootstrap.prepareCaller("entry").also { runtimes += it.runtime }
            assertEquals(ready, selected.prepareEntry("selectedVersion", "()Ljava/lang/String;"))
            assertEquals(ready, selected.prepareEntry("optionalVersion", "()Ljava/lang/String;"))
            val instance = selected.create(selected.plan.caller.metadata.serviceType, "selectedVersion", "()Ljava/lang/String;")
            assertEquals(identity(1).release.toString(),
                (instance.javaClass.getMethod("selectedVersion").invoke(instance) as String).substringBefore("|"))
            assertEquals("2", System.getProperty(effects))
            assertEquals("independent", instance.javaClass.getMethod("independent").invoke(instance))
            assertEquals(true, instance.javaClass.getMethod("optionalMissing").invoke(instance))
            manager.putStandardDomain(StandardDomainRecord("entry-constructor", ExecutionDomain.APP_UID, visible,
                publication(0, "diagnose.entry.constructor")), 0)
            val constructed = bootstrap.prepareCaller("entry-constructor").also { runtimes += it.runtime }
            val dependency = constructed.prepareEntry("selectedVersion", "()Ljava/lang/String;")
            assertTrue(dependency.toString(), dependency is org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.NeedsSelection)
            manager.putStandardDomain(StandardDomainRecord("entry-dynamic", ExecutionDomain.APP_UID, visible,
                publication(0, "diagnose.entry.dynamic")), 0)
            val dynamicConstructor = bootstrap.prepareCaller("entry-dynamic").also { runtimes += it.runtime }
            val failure = assertThrows(org.lsposed.lsprivilege.plugin.host.StandardEntryPreparationException::class.java) {
                dynamicConstructor.create(dynamicConstructor.plan.caller.metadata.serviceType)
            }
            val unavailable = failure.preparation as org.lsposed.lsprivilege.plugin.host.StandardEntryPreparation.Unavailable
            assertTrue(unavailable.diagnostics.any { it.code == "UnknownOperationRequirement" })
            assertEquals("2", System.getProperty(effects))
        } finally {
            runtimes.asReversed().forEach(PluginRuntimeSet::close)
            if (previous == null) System.clearProperty(effects) else System.setProperty(effects, previous)
            root.deleteRecursively()
        }
    }

    @Test
    fun customCallerUsesExactLocalExtractorWithoutStartingContainer() {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.canonicalFile.toPath(), "diagnose-custom-local-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
        val runtimes = mutableListOf<PluginRuntimeSet>()
        try {
            val providerArchive = if (InstrumentationRegistry.getArguments().getString("diagnoseExternalProvider") == "true")
                "diagnose-plan-provider-external-1.0.0" else "diagnose-plan-provider-1.0.0"
            val distributions = listOf("diagnose-1.0.0", "diagnose-2.0.0", providerArchive).map { name ->
                val archive = root.resolve("$name.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/$name-android.zip"))
                    .use { input -> archive.outputStream().use(input::copyTo) }
                manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                    PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            fun identity(distribution: InstalledPluginDistribution): InstalledFeatureIdentity {
                val artifact = if (distribution === distributions.last()) "diagnose-plan-provider" else "diagnose"
                return InstalledFeatureIdentity(
                    distribution.releases.single { it.identity.id == artifact }.identity)
            }
            fun publication(distribution: InstalledPluginDistribution, id: String): StandardPublicationRef {
                val (bundle, declaration) = distribution.declarationCatalog.single { it.release == identity(distribution).release }.modules.flatMap { bundle ->
                    (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
                }.single { (_, declaration) -> declaration.kind == "operation" && declaration.id == id }
                return StandardPublicationRef(identity(distribution), bundle.moduleId,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            }
            val visible = distributions.map(::identity).toSet()
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            val caller = publication(distributions.last(), "diagnose.custom-local")
            val calls = distributions.take(2).mapIndexed { index, distribution ->
                val domain = "custom-local-$index"
                manager.putStandardDomain(StandardDomainRecord(domain, ExecutionDomain.APP_UID, visible, caller,
                    selections = listOf(StandardCallerSelection(caller.installation, "operation", "diagnose.extractor",
                        publication(distribution, "diagnose.extractor")))), 0)
                val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Local Operation started a Container") })
                    .prepareCaller(domain)
                runtimes += captured.runtime
                captured.create(captured.plan.caller.metadata.serviceType)
            }
            visible.forEach { manager.requestFeatureUninstall(it) }
            runtimes.forEach(PluginRuntimeSet::close)
            val pid = android.os.Process.myPid()
            calls.forEachIndexed { index, call ->
                val method = call.javaClass.getMethod("run", String::class.java)
                assertEquals("$pid|${index + 1}.0.0|$pid|probe", method.invoke(call, "  probe  "))
                assertEquals("PROBE", call.javaClass.getMethod("contractRoundTrip", String::class.java).invoke(call, "  probe  "))
                val failure = assertThrows(InvocationTargetException::class.java) { method.invoke(call, " ") }
                assertTrue(failure.cause is IllegalArgumentException)
                assertEquals("empty extraction input", failure.cause!!.message)
            }
        } finally {
            runtimes.forEach(PluginRuntimeSet::close)
            root.deleteRecursively()
        }
    }

    @Test
    fun dataOnlyFeaturePublishesArtifactsWithoutCreatingClassLoader() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-data-only-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        try {
            val manager = PluginManager(store)
            fun install(name: String): InstalledPluginDistribution {
                val archive = root.resolve(name)
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/$name")).use { input ->
                    archive.outputStream().use(input::copyTo)
                }
                return manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                    PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            val code = install("diagnose-1.0.0-android.zip")
            val data = install("diagnose-data-1.0.0-android.zip")
            fun identity(distribution: InstalledPluginDistribution) =
                InstalledFeatureIdentity( distribution.releases.single().identity)
            val codeIdentity = identity(code)
            val dataIdentity = identity(data)
            val bundle = code.declarationCatalog.single().modules.single { it.moduleId == "main" }
            val declaration = (bundle.state as DeclarationCatalogState.Available).declarations
                .single { it.kind == "operation" && it.id == "diagnose.run.v1" }
            val caller = StandardPublicationRef(codeIdentity, bundle.moduleId,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            val dataBundle = data.declarationCatalog.single().modules.single { it.moduleId == "main" }
            val dataState = dataBundle.state as DeclarationCatalogState.Available
            assertTrue(dataState.declarations.isEmpty())
            assertEquals("diagnose.data-only", dataState.data.artifacts.single().id)
            listOf(codeIdentity, dataIdentity).forEach { manager.setFeatureGloballyEnabled(it, true) }
            manager.putStandardDomain(StandardDomainRecord("data-only", ExecutionDomain.APP_UID,
                setOf(codeIdentity, dataIdentity), caller), 0)
            val captured = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Data-only access stays local") })
                .prepareCaller("data-only")
            captured.runtime.use { runtime ->
                val dataLocation = "bundle:${dataBundle.moduleId}:${dataBundle.bundle.sha256}"
                assertTrue(runCatching { runtime.modules.loader(dataLocation) }.exceptionOrNull() is NoSuchElementException)
                runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver)).use {
                    val operation = captured.create(captured.plan.caller.metadata.serviceType)
                    val snapshot = kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
                        operation.javaClass.getMethod("dataOnlyArtifact", Continuation::class.java).invoke(operation, continuation)
                    } as org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot
                    val structured = kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Any?> { continuation ->
                        operation.javaClass.getMethod("dataOnlyResource", Continuation::class.java).invoke(operation, continuation)
                    } as org.lsposed.lsprivilege.plugin.api.ResourceSnapshot<*>
                    manager.requestFeatureUninstall(dataIdentity)
                    runtime.close()
                    run {
                        val heading = structured.read()!!
                        assertEquals("framework-json", heading.javaClass.getMethod("getDataOnlyName").invoke(heading))
                        assertEquals(7, heading.javaClass.getMethod("getCount").invoke(heading))
                        assertEquals(1.25f, heading.javaClass.getMethod("getRatio").invoke(heading))
                        assertEquals("0.12345678901234567890123456789", heading.javaClass.getMethod("getExactNumber").invoke(heading).toString())
                        val detail = heading.javaClass.getMethod("getDetail").invoke(heading)
                        assertEquals("kept", detail.javaClass.getMethod("getLabel").invoke(detail))
                    }
                    snapshot.use {
                        snapshot.source.open().use { reader ->
                            snapshot.close()
                            val bytes = java.io.ByteArrayOutputStream()
                            val buffer = ByteArray(256)
                            while (true) {
                                val count = reader.read(buffer, 0, buffer.size)
                                if (count < 0) break
                                bytes.write(buffer, 0, count)
                            }
                            assertEquals("diagnose-context-services", bytes.toString("UTF-8").trim())
                            assertEquals(snapshot.ref.digest, dataSha256(bytes.toByteArray()))
                        }
                    }
                }
            }
        } finally { root.deleteRecursively() }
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

    private suspend fun assertCallerReclaimed(useResource: Boolean, useNative: Boolean = false, measurePrepare: Boolean = false) {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-reclamation-").toFile()
        try {
            val started = System.nanoTime()
            val captured = prepareReleasedCaller(application, root)
            if (measurePrepare) android.util.Log.i("DiagnoseReclamation", "captureNanos=${System.nanoTime() - started}")
            repeat(3) { System.gc(); kotlinx.coroutines.delay(20) }
            assertTrue(captured.directory.isDirectory)
            assertEquals(null, captured.collected.poll())
            assertTrue(readRetainedIdentity(captured).contains("diagnose"))
            if (useResource) assertEquals(listOf("1.0.0"), readRetainedResource(captured))
            if (useNative) readRetainedNative(captured)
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

    private fun readRetainedNative(captured: ReleasedCaller) {
        // Keep reflection and native-call locals outside the frame observing collection.
        val product = requireNotNull(captured.product.get())
        val jni = product.javaClass.getMethod("nativeSnapshot")
        val jna = product.javaClass.getMethod("jnaSnapshot")
        assertEquals("one:1", jni.invoke(product))
        val first = (jna.invoke(product) as String).substringAfter(':').toInt()
        assertEquals(first + 1, (jna.invoke(product) as String).substringAfter(':').toInt())
        assertTrue(captured.directory.isDirectory)
    }

    private fun prepareReleasedCaller(
        application: Context,
        root: File,
        openData: Boolean = false,
        locale: kotlinx.coroutines.flow.StateFlow<String> = kotlinx.coroutines.flow.MutableStateFlow("en"),
    ): ReleasedCaller {
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?): File = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir(): File = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store)
        val archive = root.resolve("diagnose.zip")
        requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
            .use { input -> archive.outputStream().use(input::copyTo) }
        val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
            PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
        val installation = InstalledFeatureIdentity( distribution.releases.single().identity)
        val bundle = distribution.declarationCatalog.single().modules.single { it.moduleId == "main" }
        val declaration = (bundle.state as DeclarationCatalogState.Available).declarations.single {
            it.kind == "operation" && it.id == "diagnose.version"
        }
        val entry = StandardPublicationRef(installation, bundle.moduleId,
            declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
        manager.setFeatureGloballyEnabled(installation, true)
        manager.putStandardDomain(StandardDomainRecord("diagnose-reclamation", ExecutionDomain.APP_UID,
            setOf(installation), entry), 0)
        val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("No Container expected") })
        val captured = bootstrap.prepareCaller("diagnose-reclamation", PluginRuntimeEnvironment(
            locale = locale,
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
    fun pluginInfoUsesRealGeneratedFactoryAndCapturedLocalizationAfterWithdrawal() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-manifest-").toFile()
        val locale = kotlinx.coroutines.flow.MutableStateFlow("en")
        try {
            // This existing fixture withdraws the exact installation and closes the runtime before returning.
            val captured = prepareReleasedCaller(application, root, locale = locale)
            val operation = requireNotNull(captured.product.get())
            val getter = operation.javaClass.getMethod("manifestView")
            val view = getter.invoke(operation) as org.lsposed.lsprivilege.plugin.api.PluginManifestView
            assertSame(view, getter.invoke(operation))
            assertEquals(view.versionCode, view.plugin.release.versionCode)
            assertTrue(view.versionCode > 0L)
            assertTrue(view.author.isNotBlank())
            assertEquals("Diagnose", view.displayName)
            assertEquals("Checks the installed plugin Host and its available services.", view.description)
            val english = withTimeout(10_000) {
                view.presentation.first { it.description == "Diagnostics for plugin runtime and Context services." }
            }
            assertEquals("en", english.locale)
            assertTrue(english.description != "Checks the installed plugin Host and its available services.")
            locale.value = "zh-Hans"
            assertEquals("zh-Hans", view.presentation.value.locale)
            assertEquals("Diagnose", view.presentation.value.displayName)
            val chinese = withTimeout(10_000) { view.presentation.first { it.displayName == "诊断" } }
            assertEquals("检查插件运行时与 Context 服务。", chinese.description)
            assertEquals(view.versionCode, view.plugin.release.versionCode)
            locale.value = "en"
            val englishAgain = withTimeout(10_000) {
                view.presentation.first { it.description == english.description && it.locale == "en" }
            }
            assertEquals("Diagnose", englishAgain.displayName)
            captured.product.set(null)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun cancellingExplicitProviderActionPreservesSelectionAndNextDefinitionIsIndependent() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-provider-close-").toRealPath().toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            val archive = root.resolve("diagnose-provider.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream(
                "diagnose-distributions/diagnose-plan-provider-1.0.0-android.zip",
            )).use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            fun installation(artifactId: String) = InstalledFeatureIdentity(
                distribution.releases.single { it.identity.id == artifactId }.identity)
            val callerInstallation = installation("diagnose")
            val providerInstallation = installation("diagnose-plan-provider")
            fun publication(installation: InstalledFeatureIdentity, point: String, contributionId: String? = null): StandardPublicationRef {
                val (bundle, declaration) = distribution.declarationCatalog.single { it.release == installation.featureId }
                    .modules.flatMap { bundle ->
                        (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
                    }.single { (_, declaration) -> declaration.kind == "contribution" && declaration.contract?.id == point &&
                        (contributionId == null || declaration.id == contributionId) }
                return StandardPublicationRef(installation, bundle.moduleId,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            }
            val attackEntry = publication(callerInstallation, "lsprivilege.attack",
                "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition")
            val providerEntry = publication(providerInstallation, "diagnose.planProviders")
            val visible = setOf(callerInstallation, providerInstallation)
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            manager.putStandardDomain(StandardDomainRecord("diagnose-provider-close", ExecutionDomain.APP_UID,
                visible, attackEntry, selections = listOf(StandardCallerSelection(attackEntry.installation,
                    "extension-point", "diagnose.planProviders", providerEntry))), 0)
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
                        val attack = host.entries().single { it.id == "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition" }.exactRef
                        val handle = host.open(attack)
                        assertEquals(0, count("constructionCount"))
                        paused.set(true)
                        val preparing = async(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching { createPlan(handle.definition) }
                        }
                        try {
                            assertTrue("Provider must enter suspended preparation", entered.await(5, java.util.concurrent.TimeUnit.SECONDS))
                            preparing.cancel()
                            withTimeout(5_000) { preparing.join() }
                            assertTrue(preparing.isCancelled)
                            assertEquals(0L, cancelled.count)
                            assertEquals(null, selected(handle.definition))
                            assertEquals(1, count("constructionCount"))
                            assertEquals(1, count("closeCount"))
                            assertEquals(1, count("prepareCount"))
                        } finally {
                            preparing.cancel()
                            paused.set(false)
                            handle.close()
                        }
                        host.open(attack).use { next ->
                            assertEquals(1, count("constructionCount"))
                            val first = async { createPlan(next.definition) }
                            val second = async { createPlan(next.definition) }
                            first.await(); second.await()
                            assertEquals(3, count("constructionCount"))
                            assertEquals(3, count("prepareCount"))
                            assertEquals(3, count("closeCount"))
                            assertTrue(selected(next.definition) is ResourceRef<*>)
                            assertEquals(null, selected(handle.definition))
                        }
                        assertEquals(3, count("closeCount"))
                    }
                }
            }
        } finally { root.deleteRecursively() }
    }

    @Test
    fun explicitProviderOpenKeepsOriginalFailureAndAllowsRetry() = runBlocking<Unit> {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-provider-close-").toRealPath().toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir() = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?) = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir() = root.resolve("code-cache").apply { mkdirs() }
        }
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            val archive = root.resolve("diagnose-provider.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream(
                "diagnose-distributions/diagnose-plan-provider-1.0.0-android.zip",
            )).use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            fun installation(artifactId: String) = InstalledFeatureIdentity(
                distribution.releases.single { it.identity.id == artifactId }.identity)
            val callerInstallation = installation("diagnose")
            val providerInstallation = installation("diagnose-plan-provider")
            fun publication(installation: InstalledFeatureIdentity, point: String, contributionId: String? = null): StandardPublicationRef {
                val (bundle, declaration) = distribution.declarationCatalog.single { it.release == installation.featureId }
                    .modules.flatMap { bundle ->
                        (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
                    }.single { (_, declaration) -> declaration.kind == "contribution" && declaration.contract?.id == point &&
                        (contributionId == null || declaration.id == contributionId) }
                return StandardPublicationRef(installation, bundle.moduleId,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            }
            val attackEntry = publication(callerInstallation, "lsprivilege.attack",
                "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition")
            val providerEntry = publication(providerInstallation, "diagnose.planProviders")
            val visible = setOf(callerInstallation, providerInstallation)
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            manager.putStandardDomain(StandardDomainRecord("diagnose-provider-close", ExecutionDomain.APP_UID,
                visible, attackEntry, selections = listOf(StandardCallerSelection(attackEntry.installation,
                    "extension-point", "diagnose.planProviders", providerEntry))), 0)
            val noContainer = PluginRunLauncher { error("Provider preparation must not launch a Container") }
            val captured = AndroidPluginHostBootstrap(context, noContainer).prepareCaller("diagnose-provider-close")
            captured.runtime.use { runtime ->
                fun arm(definition: Any, failure: RuntimeException) {
                    @Suppress("UNCHECKED_CAST")
                    val pending = definition.javaClass.getDeclaredField("nextOpenFailure").apply { isAccessible = true }
                        .get(null) as java.util.concurrent.atomic.AtomicReference<RuntimeException>
                    pending.set(failure)
                }
                val providerRoute = captured.plan.providers.single { it.metadata.extensionPointId == "diagnose.planProviders" }
                val providerDefinition = runtime.contribution(providerRoute.exactReference,
                    org.lsposed.lsprivilege.plugin.api.host.extensionpoint.ProviderDefinition::class.java)
                runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver)).use { data ->
                    val coordinator = runtime.runCoordinator(data, root.toPath().resolve("runs"), noContainer)
                    runtime.openAttackHost(data, coordinator, "diagnose-provider-close", ExecutionDomain.APP_UID).use { host ->
                        val attack = host.entries().single { it.id == "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition" }.exactRef
                        host.open(attack).use { handle ->
                            val selected = handle.definition.javaClass.getDeclaredField("selected").apply { isAccessible = true }
                            val providerFailure = IllegalArgumentException("Diagnose intentional Provider open failure")
                            arm(providerDefinition, providerFailure)
                            val failure = runCatching { createPlan(handle.definition) }.exceptionOrNull()
                            assertSame(providerFailure, failure)
                            assertEquals(null, selected.get(handle.definition))
                            createPlan(handle.definition)
                            assertTrue(selected.get(handle.definition) is ResourceRef<*>)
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
            override fun getExternalFilesDir(type: String?): File = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir(): File = root.resolve("code-cache").apply { mkdirs() }
        }
        try {
            val manager = PluginManager(context.noBackupFilesDir.toPath().resolve("plugin-runtime"))
            val archive = root.resolve("diagnose-provider.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream(
                "diagnose-distributions/diagnose-plan-provider-1.0.0-android.zip",
            )).use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val feature = distribution.releases.single { it.identity.id == "diagnose" }
            val installation = InstalledFeatureIdentity( feature.identity)
            val declarations = distribution.declarationCatalog.single { it.release == feature.identity }.modules
            val (bundle, declaration) = declarations.flatMap { bundle ->
                (bundle.state as DeclarationCatalogState.Available).declarations.map { bundle to it }
            }.single { (_, declaration) -> declaration.kind == "operation" && declaration.id == "diagnose.run.v1" }
            val entry = StandardPublicationRef(installation, bundle.moduleId,
                declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            val visible = distribution.releases.map { InstalledFeatureIdentity( it.identity) }.toSet()
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            manager.putStandardDomain(StandardDomainRecord("diagnose-contributions", ExecutionDomain.APP_UID,
                visible, entry), 0)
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
                attacks.open(attacks.entries().single { it.id == "org.lsposed.lsprivilege.firstparty.diagnose.DiagnoseAttackDefinition" }.exactRef).use { handle ->
                    createPlan(handle.definition)
                    val document = suspendCoroutineUninterceptedOrReturn<Any> { continuation ->
                        try {
                            handle.definition.javaClass.getMethod("refreshPlan", Continuation::class.java)
                                .invoke(handle.definition, continuation)
                        } catch (failure: InvocationTargetException) {
                            throw failure.targetException
                        }
                    }
                    val name = document.javaClass.getMethod("getDisplayName").invoke(document).toString()
                    assertTrue("The definition must read the independently published plan", name.startsWith("Default checks "))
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
            val originalBytes = ("legacy: \n" + canonical.decodeToString() + "\n").encodeToByteArray()
            val converted = import(originalBytes, true) as ResourceMutationResult.Committed<Any>
            export(converted.record.ref, canonical)
            export(converted.record.ref, originalBytes, ResourceExportView.ORIGINAL_SOURCE)
            val count = library.query(resourceType).size
            assertTrue(import("invalid legacy plan".encodeToByteArray(), true) is ResourceMutationResult.DecodeFailed)
            assertEquals(count, library.query(resourceType).size)
            val editedBytes = canonical.decodeToString().replace("\"notes\":\"\"", "\"notes\":\"edited\"").encodeToByteArray()
            val copy = library.copyAndUpdate(resourceType, converted.record.ref, requireNotNull(ResourceDataMapping().construct(editedBytes.decodeToString(), resourceType.dataType)), null)
                as ResourceMutationResult.Committed<Any>
            val updatedBytes = editedBytes.decodeToString().replace("\"edited\"", "\"updated\"").encodeToByteArray()
            val updated = library.update(resourceType, ResourceUpdateRequest(copy.record.ref, copy.record.ref.revision,
                requireNotNull(ResourceDataMapping().construct(updatedBytes.decodeToString(), resourceType.dataType)))) as ResourceMutationResult.Committed<Any>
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
            manager.setFeatureGloballyEnabled(installation, false)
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
    fun settingsAndStorageShareVersionsWithinTheirDomain() = runBlocking {
        val application = InstrumentationRegistry.getInstrumentation().targetContext
        val root = Files.createTempDirectory(application.noBackupFilesDir.toPath(), "diagnose-domain-generations-").toFile()
        val context = object : ContextWrapper(application) {
            override fun getNoBackupFilesDir(): File = root.resolve("no-backup").apply { mkdirs() }
            override fun getExternalFilesDir(type: String?): File = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir(): File = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store)
        val retainedRuntimes = mutableListOf<PluginRuntimeSet>()
        try {
            val archive = root.resolve("diagnose-1.0.0.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-1.0.0-android.zip"))
                .use { input -> archive.outputStream().use(input::copyTo) }
            val distribution = manager.installDistribution(PathPluginArchiveSource(archive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val installation = InstalledFeatureIdentity( distribution.releases.single().identity)
            val versionTwoArchive = root.resolve("diagnose-2.0.0.zip")
            requireNotNull(javaClass.classLoader!!.getResourceAsStream("diagnose-distributions/diagnose-2.0.0-android.zip"))
                .use { input -> versionTwoArchive.outputStream().use(input::copyTo) }
            val versionTwoDistribution = manager.installDistribution(PathPluginArchiveSource(versionTwoArchive.toPath(),
                PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            val versionTwoInstallation = InstalledFeatureIdentity(
                versionTwoDistribution.releases.single().identity)
            manager.setFeatureGloballyEnabled(versionTwoInstallation, false)
            val bundle = distribution.declarationCatalog.single().modules.single { it.moduleId == "main" }
            val declarations = (bundle.state as DeclarationCatalogState.Available).declarations
            fun publication(id: String): StandardPublicationRef {
                val declaration = declarations.single { it.kind == "operation" && it.id == id }
                return StandardPublicationRef(installation, bundle.moduleId,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            }
            val caller = publication("diagnose.run.v1")
            manager.setFeatureGloballyEnabled(installation, true)
            val domainA = "diagnose-domain-a"
            val domainB = "diagnose-domain-b"
            manager.putStandardDomain(StandardDomainRecord(domainA, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            manager.putStandardDomain(StandardDomainRecord(domainB, ExecutionDomain.APP_UID, setOf(installation), caller), 0)
            assertTrue((manager.standardDomain(domainA) as StandardDomainDiagnostic.Valid).stored.record.visibleFeatures
                .none { it == versionTwoInstallation })
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("No Container expected") })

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

            manager.setFeatureGloballyEnabled(versionTwoInstallation, true)
            val newBundle = versionTwoDistribution.declarationCatalog.single().modules.single { it.moduleId == "main" }
            val newDeclaration = (newBundle.state as DeclarationCatalogState.Available).declarations.single {
                it.kind == "operation" && it.id == "diagnose.run.v1"
            }
            val newCaller = StandardPublicationRef(versionTwoInstallation, newBundle.moduleId,
                newDeclaration.kind, newDeclaration.id, requireNotNull(newDeclaration.publication).publicationId)
            val current = (manager.standardDomain(domainA) as StandardDomainDiagnostic.Valid).stored
            manager.putStandardDomain(StandardDomainRecord(domainA, ExecutionDomain.APP_UID, setOf(versionTwoInstallation), newCaller), current.revision)
            val (_, newOperationA) = versionOperation(domainA)
            assertEquals(storagePath(operationA, "domain-marker.txt"), storagePath(newOperationA, "domain-marker.txt"))
            assertEquals("domain-a", invoke(newOperationA, "domainSettings"))
            assertEquals("domain-a", invoke(newOperationA, "domainStorage"))
            invoke(newOperationA, "setDomainMarker", "written-by-v2")
            assertEquals("written-by-v2", invoke(operationA, "domainSettings"))
            assertEquals("written-by-v2", invoke(operationA, "domainStorage"))
            manager.setFeatureGloballyEnabled(installation, false)
            retainedRuntimes.forEach { it.close() }
            invoke(operationA, "setDomainMarker", "written-by-retained-v1")
            assertEquals("written-by-retained-v1", invoke(newOperationA, "domainSettings"))
            assertEquals("written-by-retained-v1", invoke(newOperationA, "domainStorage"))
            assertEquals("domain-b", invoke(operationB, "domainSettings"))
            assertEquals("domain-b", invoke(operationB, "domainStorage"))
            val reopened = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("No Container expected") })
            val (reopenedRuntime, reopenedOperation) = versionOperationWithBootstrap(reopened, domainA)
            retainedRuntimes += reopenedRuntime
            assertEquals("written-by-retained-v1", invoke(reopenedOperation, "domainSettings"))
            assertEquals("written-by-retained-v1", invoke(reopenedOperation, "domainStorage"))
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
            override fun getExternalFilesDir(type: String?): File = root.resolve("external").apply { mkdirs() }
            override fun getCodeCacheDir(): File = root.resolve("code-cache").apply { mkdirs() }
        }
        val store = context.noBackupFilesDir.toPath().resolve("plugin-runtime")
        val manager = PluginManager(store)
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
            fun identity(distribution: InstalledPluginDistribution) = InstalledFeatureIdentity( distribution.releases.single().identity)
            fun publication(distribution: InstalledPluginDistribution, id: String): StandardPublicationRef {
                val catalog = distribution.declarationCatalog.single()
                val bundle = catalog.modules.single { it.moduleId == "main" }
                val declaration = (bundle.state as DeclarationCatalogState.Available).declarations.single { it.kind == "operation" && it.id == id }
                return StandardPublicationRef(identity(distribution), bundle.moduleId,
                    declaration.kind, declaration.id, requireNotNull(declaration.publication).publicationId)
            }
            val entry = publication(first, "diagnose.compareVersions")
            val callerA = publication(first, "diagnose.caller.a")
            val callerB = publication(second, "diagnose.caller.b")
            val versionOne = publication(first, "diagnose.version")
            val versionTwo = publication(second, "diagnose.version")
            val visible = setOf(identity(first), identity(second))
            visible.forEach { manager.setFeatureGloballyEnabled(it, true) }
            manager.putStandardDomain(StandardDomainRecord("diagnose-versions", ExecutionDomain.APP_UID, visible, entry,
                selections = listOf(
                    StandardCallerSelection(entry.installation, "operation", "diagnose.caller.a", callerA),
                    StandardCallerSelection(entry.installation, "operation", "diagnose.caller.b", callerB),
                    StandardCallerSelection(callerA.installation, "operation", "diagnose.version", versionOne),
                    StandardCallerSelection(callerB.installation, "operation", "diagnose.version", versionTwo),
                    StandardCallerSelection(callerA.installation, "operation", "diagnose.version.singleton", publication(first, "diagnose.version.singleton")),
                    StandardCallerSelection(callerB.installation, "operation", "diagnose.version.singleton", publication(second, "diagnose.version.singleton")),
                    StandardCallerSelection(callerA.installation, "operation", "diagnose.bound.functions", publication(first, "diagnose.bound.functions")),
                    StandardCallerSelection(callerB.installation, "operation", "diagnose.bound.functions", publication(second, "diagnose.bound.functions")),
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
                            catalog.copy(declarations = declarations), bundle.description, bundle.module)
                    }, feature.origin, feature.archiveSha256)
            }
            val conflict = StandardBindingPlan.create(StandardPreparationInput(input.domain, input.management,
                conflictingFeatures, input.eligibleFeatures, input.excluded, input.callerDeclaration),
                frozen.plan.providers.map { it.metadata }) { location, name ->
                frozen.runtime.modules.loader(location).loadClass(name)
            }
            val conflictA = conflict.providers.single { it.publication == callerA }
            assertTrue(conflictA.operationDiagnostics.values.any { it.code == "ContractDefaultConflict" })
            assertTrue(conflictA.operations.containsKey(frozen.plan.providers.single { it.publication == versionOne }.metadata.serviceType))
            val type = frozen.plan.caller.metadata.serviceType
            val caller = frozen.create(type)
            val another = frozen.create(type)
            assertNotSame(caller, another)
            val singletons = type.getMethod("singletons").invoke(caller) as List<*>
            val otherSingletons = type.getMethod("singletons").invoke(another) as List<*>
            assertNotSame(singletons[0], singletons[1])
            assertSame(singletons[0], otherSingletons[0])
            assertSame(singletons[1], otherSingletons[1])
            val expectedIdentities = listOf(versionOne, versionTwo).map {
                listOf(it.installation.featureId.toString(), it.installation.featureId.toString(),
                    it.bundleId, it.installation.featureId.toString()).joinToString("|")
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
                distribution.bundles.map(distribution::bundleFile).distinct().forEach(Files::delete)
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
                val messages = kotlinx.serialization.json.Json.parseToJsonElement(read(bundle.source)) as JsonObject
                assertEquals(JsonPrimitive("ready"), messages["contextServices"])
            }
            suspend fun invoke(instance: Any, method: String): Any? = suspendCoroutineUninterceptedOrReturn { continuation ->
                try {
                    type.getMethod(method, Continuation::class.java).invoke(instance, continuation)
                } catch (failure: InvocationTargetException) {
                    throw failure.targetException
                }
            }
            assertEquals(listOf("1.0.0", "2.0.0"), invoke(caller, "resourceVersions"))
            assertEquals(listOf("one:1", "two:1"), invoke(caller, "singletonSnapshots"))
            assertEquals(listOf("one:2", "two:2"), invoke(another, "singletonSnapshots"))
            assertEquals(0, invoke(caller, "resourceCount"))
            val catalog = store.resolve("plugin-resources")
                .resolve(versionOne.installation.featureId.groupPackage)
                .resolve(versionOne.installation.featureId.id)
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
