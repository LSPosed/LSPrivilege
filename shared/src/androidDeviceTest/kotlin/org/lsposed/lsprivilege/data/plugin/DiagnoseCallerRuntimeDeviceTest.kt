package org.lsposed.lsprivilege.data.plugin

import android.content.Context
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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.host.distribution.*

@RunWith(AndroidJUnit4::class)
class DiagnoseCallerRuntimeDeviceTest {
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
                )), 0)
            val bootstrap = AndroidPluginHostBootstrap(context, PluginRunLauncher { error("Ordinary Operations must not start a Container") })
            val frozen = bootstrap.prepareCaller("diagnose-versions", PluginRuntimeEnvironment(
                locale = kotlinx.coroutines.flow.MutableStateFlow("en"),
                loggerProvider = { org.apache.logging.log4j.LogManager.getLogger(it) },
                contextRoot = store.resolve("plugin-context"),
                preferencesStoreFactory = ::androidPluginPreferencesStore,
            ))
            frozen.runtime.openDataRuntime(AndroidPluginDocumentIo(context.contentResolver))
            assertEquals(JsonObject(emptyMap()), frozen.plan.caller.configuration)
            assertEquals(JsonPrimitive("one"), frozen.plan.providers.single { it.publication == versionOne }.configuration["version"])
            assertEquals(JsonPrimitive("two"), frozen.plan.providers.single { it.publication == versionTwo }.configuration["version"])
            val type = frozen.plan.caller.metadata.serviceType
            val caller = frozen.create(type)
            val another = frozen.create(type)
            assertNotSame(caller, another)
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
            assertEquals(0, invoke(caller, "resourceCount"))
            val index = store.resolve("plugin-resources")
                .resolve(versionOne.installation.featureId.groupId)
                .resolve(versionOne.installation.featureId.artifactId)
                .resolve("catalog/resources.json")
            // A real filesystem publication failure must not become a successful in-memory commit.
            Files.createDirectory(index)
            try {
                val failure = runCatching { invoke(caller, "compare") }.exceptionOrNull()
                assertTrue("Resource publication must report its write failure", failure is java.io.IOException)
                assertEquals(0, invoke(caller, "resourceCount"))
            } finally {
                Files.delete(index)
            }
            assertEquals(listOf("one:1", "two:1"), invoke(caller, "compare"))
            assertEquals(listOf("one:1", "two:1"), invoke(another, "compare"))
            assertEquals(listOf("one:2", "two:2"), invoke(caller, "compare"))
            assertTrue(Files.list(store.resolve("prepared")).use { it.findAny().isPresent })
        } finally {
            root.deleteRecursively()
        }
    }
}
