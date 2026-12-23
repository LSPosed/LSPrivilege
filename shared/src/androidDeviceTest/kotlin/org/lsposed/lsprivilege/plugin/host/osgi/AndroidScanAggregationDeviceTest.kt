package org.lsposed.lsprivilege.plugin.host.osgi

import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.first
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.host.HostCompatibility
import org.lsposed.lsprivilege.plugin.host.PluginManager
import org.lsposed.lsprivilege.plugin.host.StandardDomainRecord
import org.lsposed.lsprivilege.plugin.host.StandardPublicationRef
import org.lsposed.lsprivilege.plugin.host.standardId
import org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity
import org.lsposed.lsprivilege.plugin.host.distribution.PathPluginArchiveSource
import org.lsposed.lsprivilege.plugin.host.distribution.DistributionReclamationStatus
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import java.io.File
import java.nio.file.Files

/** Manager installs normal distributions before Android bundles and caller-private Koin aggregate ordinary objects. */
@RunWith(AndroidJUnit4::class)
class AndroidScanAggregationDeviceTest {
    @Test fun productionHostDeliversCallerOwnedObjectWithRealContextAndRetainedResources() = runBlocking {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val root = Files.createTempDirectory(testContext.cacheDir.toPath(), "scan-ds-").toFile()
        var attemptOwner: AndroidStandardCallerPreparation? = null
        var preparation: AndroidProviderPreparation? = null
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var failure: Throwable? = null
        try {
            val manager = PluginManager(File(root, "store").toPath(), HostCompatibility(PlatformModel.ANDROID,
                ArchitectureModel.UNIVERSAL, android.os.Build.VERSION.SDK_INT, 1, 0))
            val installations = ArrayList<org.lsposed.lsprivilege.plugin.host.distribution.InstalledPluginDistribution>()
            for (name in listOf("scan-api", "scan-trailing", "scan-todo", "scan-owner", "scan-caller")) {
                val resource = "scan-distributions/$name-1.0.0-android.zip"
                val archive = File(root, "$name.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream(resource)) { "Missing built distribution $resource" }
                    .use { input -> archive.outputStream().use(input::copyTo) }
                val installed = manager.installDistribution(PathPluginArchiveSource(archive.toPath(), PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
                installations += installed
                assertEquals(name, installed.features.single().id.artifactId)
                val state = installed.declarationCatalog.single().bundles.single().state
                assertTrue("$name declaration state: $state", state is DeclarationCatalogState.Available)
                val declarations = (state as DeclarationCatalogState.Available).declarations
                when (name) {
                    "scan-api" -> assertTrue(declarations.any { it.kind == "extension-point" && it.id == "example.scan.checks" && it.publication == null })
                    "scan-owner" -> {
                        assertTrue(declarations.any { it.kind == "operation" && it.id == "example.scan.local" && it.publication?.sourceKind == "class" })
                        assertTrue(declarations.any { it.kind == "operation" && it.id == "example.scan.describe" && it.publication?.sourceKind == "function" })
                        assertFalse(declarations.any { it.kind == "extension-point" })
                    }
                    "scan-trailing", "scan-todo" -> assertTrue(declarations.any { it.kind == "contribution" && it.contract?.id == "example.scan.checks" })
                }
            }
            assertEquals(5, manager.distributionInventory().size)
            val identities = installations.map { InstalledFeatureIdentity(it.archiveSha256, it.features.single().id) }.toSet()
            identities.forEach { manager.setFeatureGloballyEnabled(it, true) }
            val callerInstallation = installations.single { it.features.single().id.artifactId == "scan-caller" }
            val callerCatalog = callerInstallation.declarationCatalog.single().bundles.single()
            val callerDeclaration = (callerCatalog.state as DeclarationCatalogState.Available).declarations.single { it.id == "example.scan.caller" }
            val callerPublication = StandardPublicationRef(InstalledFeatureIdentity(callerInstallation.archiveSha256, callerInstallation.features.single().id),
                standardId(callerCatalog.bundleId), callerCatalog.bundle.sha256, callerDeclaration.kind, callerDeclaration.id,
                requireNotNull(callerDeclaration.publication).componentName)
            val ownerInstallation = installations.single { it.features.single().id.artifactId == "scan-owner" }
            val ownerCatalog = ownerInstallation.declarationCatalog.single().bundles.single()
            val ownerDeclaration = (ownerCatalog.state as DeclarationCatalogState.Available).declarations.single { it.id == "example.scan.local" }
            val ownerPublication = StandardPublicationRef(InstalledFeatureIdentity(ownerInstallation.archiveSha256, ownerInstallation.features.single().id),
                standardId(ownerCatalog.bundleId), ownerCatalog.bundle.sha256, ownerDeclaration.kind, ownerDeclaration.id, ownerDeclaration.publication!!.componentName)
            fun configuration(value: String) = kotlinx.serialization.json.JsonObject(mapOf("owner" to kotlinx.serialization.json.JsonPrimitive(value)))
            val domain = StandardDomainRecord("scan-caller-qualification", ExecutionDomain.APP_UID, identities, callerPublication,
                mapOf(callerPublication to configuration("caller"), ownerPublication to configuration("owner")))
            manager.putStandardDomain(domain, 0)
            val host = AndroidStandardPluginHost(testContext, manager)
            val platform = requireNotNull(javaClass.classLoader!!.getResource("osgi-runtime/platform-runtime-android.zip"))
            val callerAttempt = host.prepareCaller("scan-caller-qualification", workRoot = root.toPath(),
                platform = PackagedAndroidPlatformRuntime(platform.toString(), platform.openStream().use { it.readBytes() }))
            attemptOwner = callerAttempt
            val attempt = callerAttempt.preparation
            preparation = attempt
            // The product entry performs acquisition, metadata, plan and transfer itself.
            val operation = callerAttempt.createCaller()
            callerAttempt.close() // The old metadata handle relinquishes its references, never the delivered materials.
            manager.setFeatureGloballyEnabled(ownerPublication.installation, false)
            manager.putStandardDomain(StandardDomainRecord(domain.hostDomainId, domain.executionDomain, identities, callerPublication,
                mapOf(ownerPublication to configuration("later"))), 1)
            identities.forEach { manager.requestFeatureUninstall(it) }
            assertTrue(installations.all { Files.isDirectory(it.directory) }) // Requests alone never delete.
            val domainPath = root.toPath().resolve("store/plugin-activations/standard/${domain.hostDomainId}.json")
            val statePath = root.toPath().resolve("store/selections/feature-state.json")
            val domainBytes = Files.readAllBytes(domainPath)
            val stateBytes = Files.readAllBytes(statePath)
            val reclaimed = manager.reclaimWithdrawnDistributions()
            assertEquals(5, reclaimed.size)
            assertTrue(reclaimed.all { it.status == DistributionReclamationStatus.RECLAIMED })
            assertTrue(installations.none { Files.exists(it.directory) })
            assertTrue(manager.distributionInventory().isEmpty())
            assertArrayEquals(domainBytes, Files.readAllBytes(domainPath))
            assertArrayEquals(stateBytes, Files.readAllBytes(statePath))
            fun field(receiver: Any, name: String): Any? = receiver.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(receiver)
            val callerContext = field(operation, "context") as PluginContext
            // Inspect existing authored fields, never reflectively dispatch a business method.
            val scanner = checkNotNull((field(operation, "scanner\$delegate") as Lazy<*>).value)
            val ownerContext = field(scanner, "context") as PluginContext
            assertEquals(ownerPublication.installation.featureId, ownerContext.plugin.feature)
            assertEquals(ownerPublication.bundleId, ownerContext.module.artifact)
            assertEquals(ownerPublication.bundleSha256, ownerContext.module.contentSha256)
            assertEquals(configuration("owner"), ownerContext.configuration)
            assertEquals(configuration("caller"), callerContext.configuration)
            val about = ownerContext.files.open("about") as PluginFileOpenResult.Found
            fun PluginReadableSource.text(): String = use {
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(128)
                while (true) { val count = read(buffer, 0, buffer.size); if (count < 0) break; output.write(buffer, 0, count) }
                output.toString("UTF-8")
            }
            assertEquals("Scan Owner: aggregates the selected TextCheck contributions.\n", about.source.text())
            val localized = ownerContext.localization.openBundle("example.scan.owner", "en") as PluginBundleOpenResult.Found
            assertEquals(PluginLocaleFallback.EXACT, localized.fallback)
            assertEquals("scan.title=Scan Owner\n", localized.source.text())
            assertTrue(ownerContext.files.open("not-declared") is PluginFileOpenResult.MissingResource)
            val preference = androidx.datastore.preferences.core.stringPreferencesKey("qualification")
            ownerContext.settings.edit { it[preference] = "mutable-setting" }
            assertEquals("mutable-setting", ownerContext.settings.data.first()[preference])
            assertEquals(configuration("owner"), ownerContext.configuration)
            assertTrue(Files.isDirectory(ownerContext.storage.dataRoot))
            ownerContext.logger("scan-qualification").info("Real standard Context services are available")
            val ownerLoader = operation.javaClass.classLoader!!.loadClass("example.scan.owner.ScanOperations").classLoader!!
            @Suppress("UNCHECKED_CAST")
            val invoke = operation as (suspend (String, Boolean) -> List<String>)
            // Creation retires normal metadata infrastructure; the frozen graph owns continued access.
            fun resource(path: String): String = requireNotNull(ownerLoader.getResourceAsStream(path)) {
                "Held owner loader could not open $path"
            }.bufferedReader().use { it.readText() }
            assertEquals("Scan Owner: aggregates the selected TextCheck contributions.\n", resource("example/scan/owner/about.txt"))
            val aboutUrl = checkNotNull(ownerLoader.getResource("example/scan/owner/about.txt"))
            val connection = aboutUrl.openConnection()
            connection.useCaches = false
            assertFalse(connection.useCaches)
            val platformConnection = connection.javaClass.getDeclaredField("delegate").apply { isAccessible = true }.get(connection) as java.net.URLConnection
            println("Material URL connection chain: ${connection.javaClass.name} -> ${platformConnection.javaClass.name}")
            // DexPathList embeds its own handler; recreating a URL from text would change that contract.
            assertEquals(platformConnection.contentLengthLong, connection.contentLengthLong)
            assertEquals(platformConnection.contentLength, connection.contentLength)
            assertEquals(platformConnection.headerFields, connection.headerFields)
            assertEquals(platformConnection.getHeaderField("content-length"), connection.getHeaderField("content-length"))
            assertEquals(about.metadata.size.toInt(), connection.contentLength)
            assertEquals("scan.title=Scan Owner\n", java.net.URL(aboutUrl, "i18n/en.properties").openStream().bufferedReader().use { it.readText() })
            val opened = aboutUrl.openStream()
            assertTrue(opened.read() >= 0)
            opened.close()
            opened.close() // Successful close is idempotent and relinquishes this stream's material share.

            assertEquals("Scan API: shared TextCheck contract and Finding values.\n", resource("example/scan/api/about.txt"))
            // Embedded code and AGP-merged Java resources survive original-source reclamation.
            assertEquals("finding=Finding(ruleId=%s, message=%s)\n", resource("example/scan/helper/format.properties"))
            val all = invoke("TODO ", true)
            assertEquals(2, all.size)
            assertTrue(all[0].contains("ruleId=todo"))
            assertTrue(all[1].contains("ruleId=trailing"))
            host.refreshManagement()
            assertTrue(host.management.value is StandardHostManagement.Available)
            assertEquals(configuration("owner"), ownerContext.configuration)
            val filtered = invoke("TODO ", false)
            assertEquals(1, filtered.size)
            assertTrue(filtered.single().contains("ruleId=trailing"))
            // Deterministic file-state qualification, not a claim that this callBy graph reached the queue.
            val cleanupRoot = Files.createTempDirectory(root.toPath(), "cleanup-mechanism-")
            val child = cleanupRoot.resolve("child")
            val blocked = Files.createDirectories(child.resolve("source/blocked"))
            Files.write(blocked.resolve("bytes"), byteArrayOf(1))
            val cleanup = AndroidMaterialCleanup(cleanupRoot, listOf(child))
            check(blocked.toFile().setReadable(false, false))
            check(blocked.toFile().setExecutable(false, false))
            try {
                assertThrows(Exception::class.java) { cleanup.reclaim() }
                assertTrue(Files.exists(cleanupRoot))
                assertEquals(child.resolve("source"), cleanup.pendingPaths().first())
            } finally {
                check(blocked.toFile().setReadable(true, true))
                check(blocked.toFile().setExecutable(true, true))
            }
            cleanup.reclaim()
            assertTrue(cleanup.pendingPaths().isEmpty())
            assertFalse(Files.exists(cleanupRoot))

        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            scope.cancel()
            try {
                attemptOwner?.close()
            } catch (cleanup: Throwable) {
                if (failure == null) throw cleanup else failure.addSuppressed(cleanup)
            }
            if (preparation == null || !Files.exists(preparation.directory)) root.deleteRecursively()
        }
    }
}
