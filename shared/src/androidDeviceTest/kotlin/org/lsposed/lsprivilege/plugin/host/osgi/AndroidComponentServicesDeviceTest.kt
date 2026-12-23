package org.lsposed.lsprivilege.plugin.host.osgi

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.nio.file.Files
import java.util.Hashtable
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.host.distribution.*

/** Actual platform/scan distribution inputs, provider metadata only, and real typed ConfigAdmin operations. */
@RunWith(AndroidJUnit4::class)
class AndroidComponentServicesDeviceTest {
    @Test fun startsStandardComponentServicesAndUpdatesReadsDeletesTypedConfiguration() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val root = Files.createTempDirectory(context.cacheDir.toPath(), "android-components-").toFile()
        var preparation: AndroidProviderPreparation? = null
        try {
            val sources = File(root, "originals").also { check(it.mkdir()) }
            val manager = PluginManager(File(sources, "store").toPath(), HostCompatibility(PlatformModel.ANDROID,
                ArchitectureModel.UNIVERSAL, android.os.Build.VERSION.SDK_INT, 1, 0))
            val installations = listOf("scan-api", "scan-trailing", "scan-todo", "scan-owner", "scan-caller").map { name ->
                val archive = File(sources, "$name.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream("scan-distributions/$name-1.0.0-android.zip"))
                    .use { source -> archive.outputStream().use(source::copyTo) }
                manager.installDistribution(PathPluginArchiveSource(archive.toPath(), PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
            }
            val identities = installations.map { InstalledFeatureIdentity(it.archiveSha256, it.features.single().id) }.toSet()
            identities.forEach { manager.setFeatureGloballyEnabled(it, true) }
            val caller = installations.single { it.features.single().id.artifactId == "scan-caller" }
            val callerBundle = caller.declarationCatalog.single().bundles.single()
            val declaration = (callerBundle.state as DeclarationCatalogState.Available).declarations.single { it.id == "example.scan.caller" }
            manager.putStandardDomain(StandardDomainRecord("component-qualification", ExecutionDomain.APP_UID, identities,
                StandardPublicationRef(InstalledFeatureIdentity(caller.archiveSha256, caller.features.single().id),
                    standardId(callerBundle.bundleId), callerBundle.bundle.sha256, declaration.kind, declaration.id,
                    requireNotNull(declaration.publication).componentName)), 0)
            val input = manager.captureStandardPreparation("component-qualification")
            val platformUrl = requireNotNull(javaClass.classLoader!!.getResource("osgi-runtime/platform-runtime-android.zip"))
            val platform = PackagedAndroidPlatformRuntime(platformUrl.toString(), platformUrl.openStream().use { it.readBytes() })
            val attempt = AndroidProviderPreparation(input, root.toPath(), platform, android.os.Build.SUPPORTED_ABIS.first())
            preparation = attempt // Own failures before any private output or framework initialization.
            assertFalse(Files.exists(attempt.directory))
            attempt.acquireInputs(manager)
            assertTrue(Files.isDirectory(attempt.directory))
            val platformIds = attempt.platformBundleIds.associateBy { it.artifactId }
            assertEquals(setOf("org.apache.felix.scr", "org.apache.felix.configadmin"), platformIds.keys)
            assertEquals("2.3.0", platformIds.getValue("org.apache.felix.scr").version)
            assertEquals("1.10.0", platformIds.getValue("org.apache.felix.configadmin").version)
            platformIds.values.forEach { id ->
                assertEquals("jar", id.type.orElse(null))
                assertEquals("android-runtime", id.classifier.orElse(null))
            }
            // There must be no open source ZipFile or original path to disguise a missing execution copy.
            deleteMaterializedDirectory(sources)
            assertFalse(sources.exists())
            attempt.startMetadata()
            val metadata = attempt.metadata
            assertEquals(5, metadata.size) // caller, class/function owner, and both contributions; API declares no service.
            assertEquals(setOf("example.scan.caller.ScanCaller", "example.scan.owner.ScanOperations"),
                metadata.map { it.serviceType.name }.filter { it.endsWith("ScanCaller") || it.endsWith("ScanOperations") }.toSet())
            assertTrue(attempt.directoryDiagnostics.isEmpty())
            val owner = metadata.single { it.serviceType.name == "example.scan.owner.ScanOperations" }
            assertTrue(attempt.resource(owner.location, "example/scan/owner/about.txt").decodeToString().contains("Scan Owner"))
            assertTrue(owner.wires.any { it.packageName == "example.scan.api" && it.providerLocation.startsWith("bundle:") })
            assertEquals(platform.sha256, attempt.platformSha256)
            val components = attempt.componentServices
            assertNotNull(components.componentRuntime.getComponentDescriptionDTOs())
            val configuration = components.configurationAdmin.getConfiguration("qualification.android.components", null)
            configuration.update(Hashtable<String, Any>().apply { put("value", "configured") })
            assertEquals("configured", configuration.properties["value"])
            assertEquals(configuration.pid, components.configurationAdmin.getConfiguration(configuration.pid, null).pid)
            configuration.delete()
            attempt.close()
            assertFalse(Files.exists(attempt.directory))
        } finally {
            preparation?.close()
            // A failed close deliberately leaves its owned preparation root for the still-held handle.
            if (preparation == null || !Files.exists(preparation.directory)) deleteMaterializedDirectory(root)
        }
    }
}
