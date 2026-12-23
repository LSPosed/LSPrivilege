package org.lsposed.lsprivilege.plugin.host.osgi

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.apache.logging.log4j.LogManager
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.host.FileResourceLibrary
import org.lsposed.lsprivilege.plugin.host.HostCompatibility
import org.lsposed.lsprivilege.plugin.host.PluginManager
import org.lsposed.lsprivilege.plugin.host.StandardDomainRecord
import org.lsposed.lsprivilege.plugin.host.StandardPublicationRef
import org.lsposed.lsprivilege.plugin.host.standardId
import org.lsposed.lsprivilege.plugin.host.InstalledFeatureIdentity
import org.lsposed.lsprivilege.plugin.host.distribution.PathPluginArchiveSource
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.osgi.framework.FrameworkEvent
import org.osgi.framework.launch.Framework
import org.osgi.framework.namespace.PackageNamespace
import org.osgi.framework.wiring.BundleWiring
import java.io.File
import java.nio.file.Files

/** Manager installs normal distributions before Android bundles and caller-private Koin aggregate ordinary objects. */
@RunWith(AndroidJUnit4::class)
class AndroidScanAggregationDeviceTest {
    @Test fun independentAndroidCallerResolvesConcreteOwnerAndAggregatesTwoContributionsThroughPrivateKoin() =
        runScan(stopFramework = false)

    // Qualifies held-loader resources and first business use; it does not prove a class was not loaded.
    @Test fun heldCallerResourcesAndFirstBusinessUseAfterPublicFrameworkStop() = runScan(stopFramework = true)

    private fun runScan(stopFramework: Boolean) = runBlocking {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val root = Files.createTempDirectory(testContext.cacheDir.toPath(), "scan-ds-").toFile()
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
            manager.putStandardDomain(StandardDomainRecord("scan-caller-qualification", ExecutionDomain.APP_UID, identities,
                StandardPublicationRef(InstalledFeatureIdentity(callerInstallation.archiveSha256, callerInstallation.features.single().id),
                    standardId(callerCatalog.bundleId), callerCatalog.bundle.sha256, callerDeclaration.kind, callerDeclaration.id,
                    requireNotNull(callerDeclaration.publication).componentName)), 0)
            val input = manager.captureStandardPreparation("scan-caller-qualification")
            val platform = requireNotNull(javaClass.classLoader!!.getResource("osgi-runtime/platform-runtime-android.zip"))
            val attempt = AndroidProviderPreparation(input, root.toPath(), PackagedAndroidPlatformRuntime(platform.toString(),
                platform.openStream().use { it.readBytes() }), android.os.Build.SUPPORTED_ABIS.first())
            preparation = attempt
            attempt.acquireInputs(manager)
            attempt.startMetadata()
            val plan = attempt.bindingPlan()
            val services = attempt.componentServices
            val registry = attempt.registry
            val ownerRoutes = plan.providers.single { it.metadata.serviceType.name == "example.scan.owner.ScanOperations" }
            val callerRoutes = plan.caller
            val owner = attempt.bundle(ownerRoutes.metadata.location)
            val caller = attempt.bundle(callerRoutes.metadata.location)
            val apiBundle = input.features.single { it.installation.featureId.artifactId == "scan-api" }.bundles.single()
            val api = attempt.bundle("bundle:${apiBundle.id}:${apiBundle.sha256}")
            for (bundle in plan.providers.filter { it.publication.installation.featureId.artifactId in setOf("scan-owner", "scan-trailing", "scan-todo") }
                .map { attempt.bundle(it.metadata.location) }.distinct()) {
                val wire = bundle.adapt(BundleWiring::class.java).getRequiredWires(PackageNamespace.PACKAGE_NAMESPACE)
                    .single { it.capability.attributes[PackageNamespace.PACKAGE_NAMESPACE] == "example.scan.api" }
                assertSame(api, wire.providerWiring.bundle)
            }
            val ownerWire = caller.adapt(BundleWiring::class.java).getRequiredWires(PackageNamespace.PACKAGE_NAMESPACE)
                .single { it.capability.attributes[PackageNamespace.PACKAGE_NAMESPACE] == "example.scan.owner" }
            assertSame(owner, ownerWire.providerWiring.bundle)
            // This is the existing legacy SDK test Context, not a Feature/versionCode conversion.
            val plugin = PluginIdentity(PluginCoordinate("example.scan", "scan-owner"), 1,
                PluginRuntimeTarget(PluginPlatform.ANDROID, PluginArchitecture.UNIVERSAL, 31))
            // These non-scan capabilities are lightweight test fixtures, not product-service qualifications.
            val storage = object : PluginStorage {
                override val dataRoot = File(root, "data").toPath().also { Files.createDirectories(it) }
                override val cacheRoot = File(root, "cache").toPath().also { Files.createDirectories(it) }
                override val temporaryRoot = File(root, "temporary").toPath().also { Files.createDirectories(it) }
                override fun resolveData(relative: String) = dataRoot.resolve(relative)
                override fun resolveCache(relative: String) = cacheRoot.resolve(relative)
                override fun resolveTemporary(relative: String) = temporaryRoot.resolve(relative)
            }
            fun contextFor(id: String, operations: Operations, extensions: ExtensionArea): PluginContext {
                val identity = plugin.copy(coordinate = PluginCoordinate("example.scan", id))
                return OsgiPluginContext(identity, ModuleIdentity(identity, id), operations, extensions, object : PluginLocalization {
                    override val locale = MutableStateFlow("en")
                    override fun openBundle(namespace: String, requestedLocale: String) = PluginBundleOpenResult.MissingNamespace(namespace)
                }, FileResourceLibrary(File(root, "resources").toPath()), storage, object : PluginFiles {
                    override fun open(resourceId: String, child: String?) = PluginFileOpenResult.MissingResource(resourceId)
                }, PreferenceDataStoreFactory.create(scope = scope) { File(root, "$id.preferences_pb") }, LogManager::getLogger)
            }
            val graph = OsgiCallerDefinitionGraph.create(registry, plan.providers.map { provider ->
                OsgiDefinitionBinding(provider.exactKey, attempt.providerReference(provider),
                    { operations, extensions -> contextFor(provider.publication.installation.featureId.artifactId, operations, extensions) },
                    dependencyKeys = provider.dependencyKeys, collectionKeys = provider.collectionKeys,
                    operations = provider.operations, extensions = provider.extensions,
                    operationDiagnostics = provider.operationDiagnostics, extensionDiagnostics = provider.extensionDiagnostics,
                    constructionDiagnostics = provider.constructionDiagnostics)
            })
            val operation = graph.get(plan.callerKey)
            assertSame(caller.adapt(BundleWiring::class.java).classLoader, operation.javaClass.classLoader)
            @Suppress("UNCHECKED_CAST")
            val invoke = operation as (suspend (String, Boolean) -> List<String>)
            val description = services.componentRuntime.getComponentDescriptionDTO(owner, "example.scan.owner.ScanOperations")
            val configurations = services.componentRuntime.getComponentConfigurationDTOs(requireNotNull(description))
            val componentId = attempt.providerReference(ownerRoutes).getProperty("component.id")
            assertTrue("Selected component=$componentId (${componentId?.javaClass?.name}); configurations=" +
                configurations.joinToString { "${it.id}:refs=${it.satisfiedReferences.map { reference -> reference.name }}" },
                configurations.any { dto -> dto.id == componentId && dto.satisfiedReferences.all {
                    reference -> reference.name == "osgi.ds.satisfying.condition"
                } })
            assertNull(registry.getServiceReference(PluginContext::class.java))
            val ownerLoader = owner.adapt(BundleWiring::class.java).classLoader
            val framework = registry.getBundle(0) as Framework
            if (stopFramework) {
                framework.stop()
                val stopped = framework.waitForStop(10_000)
                assertEquals(FrameworkEvent.STOPPED, stopped.type)
                assertNull(stopped.throwable)
            }
            fun resource(path: String): String = requireNotNull(ownerLoader.getResourceAsStream(path)) {
                "Held owner loader could not open $path (stopFramework=$stopFramework)"
            }.bufferedReader().use { it.readText() }
            assertEquals("Scan Owner: aggregates the selected TextCheck contributions.\n", resource("example/scan/owner/about.txt"))
            assertEquals("Scan API: shared TextCheck contract and Finding values.\n", resource("example/scan/api/about.txt"))
            val all = invoke("TODO ", true)
            assertEquals(2, all.size)
            assertTrue(all[0].toString().contains("ruleId=todo"))
            assertTrue(all[1].toString().contains("ruleId=trailing"))
            val filtered = invoke("TODO ", false)
            assertEquals(1, filtered.size)
            assertTrue(filtered.single().toString().contains("ruleId=trailing"))
        } catch (error: Throwable) {
            failure = error
            throw error
        } finally {
            scope.cancel()
            try {
                preparation?.close()
            } catch (cleanup: Throwable) {
                if (failure == null) throw cleanup else failure.addSuppressed(cleanup)
            }
            if (preparation == null || !Files.exists(preparation.directory)) root.deleteRecursively()
        }
    }
}
