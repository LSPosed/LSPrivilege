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
import org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider
import org.lsposed.lsprivilege.plugin.host.FileResourceLibrary
import org.lsposed.lsprivilege.plugin.host.HostCompatibility
import org.lsposed.lsprivilege.plugin.host.PluginManager
import org.lsposed.lsprivilege.plugin.host.distribution.PathPluginArchiveSource
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceFact
import org.lsposed.lsprivilege.plugin.host.distribution.PluginArchiveSourceKind
import org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState
import org.lsposed.lsprivilege.plugin.core.ArchitectureModel
import org.lsposed.lsprivilege.plugin.core.PlatformModel
import org.osgi.framework.FrameworkEvent
import org.osgi.framework.namespace.PackageNamespace
import org.osgi.framework.wiring.BundleWiring
import org.osgi.util.tracker.ServiceTracker
import java.io.File
import java.nio.file.Files

/** Manager installs normal distributions before Android bundles and caller-private Koin aggregate ordinary objects. */
@RunWith(AndroidJUnit4::class)
class AndroidScanAggregationDeviceTest {
    @Test fun independentAndroidCallerResolvesConcreteOwnerAndAggregatesTwoContributionsThroughPrivateKoin() = runBlocking {
        val testContext = InstrumentationRegistry.getInstrumentation().context
        val root = Files.createTempDirectory(testContext.cacheDir.toPath(), "scan-ds-").toFile()
        val prepared = mutableListOf<MaterializedAndroidBundle>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        var runtime: AndroidFelixRuntime? = null
        var components: AndroidComponentServices? = null
        val users = ArrayList<AutoCloseable>()
        try {
            val assets = listOf("configadmin", "scr").associateWith { "osgi-runtime/$it.jar" }
            for ((name, resource) in assets) {
                val file = File(root, "$name.jar")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream(resource)) { "Missing built bundle $resource" }
                    .use { input -> file.outputStream().use(input::copyTo) }
                prepared += AndroidBundleMaterializer.materialize(name, file, File(root, "prepared"),
                    android.os.Build.SUPPORTED_ABIS.first(), retainedInputs = AutoCloseable { })
            }
            val manager = PluginManager(File(root, "store").toPath(), HostCompatibility(PlatformModel.ANDROID,
                ArchitectureModel.UNIVERSAL, android.os.Build.VERSION.SDK_INT, 1, 0))
            for (name in listOf("scan-api", "scan-trailing", "scan-todo", "scan-owner", "scan-caller")) {
                val resource = "scan-distributions/$name-1.0.0-android.zip"
                val archive = File(root, "$name.zip")
                requireNotNull(javaClass.classLoader!!.getResourceAsStream(resource)) { "Missing built distribution $resource" }
                    .use { input -> archive.outputStream().use(input::copyTo) }
                val installed = manager.installDistribution(PathPluginArchiveSource(archive.toPath(), PluginArchiveSourceFact(PluginArchiveSourceKind.BUNDLED)))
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
                val bundle = installed.bundles.single()
                prepared += AndroidBundleMaterializer.materialize(name, installed.bundleFile(bundle).toFile(), File(root, "prepared"),
                    android.os.Build.SUPPORTED_ABIS.first(), retainedInputs = AutoCloseable { })
            }
            assertEquals(5, manager.distributionInventory().size)
            val exports = AndroidComponentServices.systemPackageExports + listOf(
                "org.lsposed.lsprivilege.plugin.api", "kotlin", "kotlin.collections", "kotlin.comparisons",
                "kotlin.coroutines", "kotlin.coroutines.intrinsics", "kotlin.coroutines.jvm.internal", "kotlin.jvm.functions", "kotlin.jvm.internal", "kotlin.text",
            )
            val opened = AndroidFelixRuntime.create(File(root, "framework"), prepared.map { it.revision }, exports)
            runtime = opened
            opened.start(); opened.resolve()
            val services = AndroidComponentServices(opened)
            components = services
            services.start("configadmin", "scr", 10_000)
            val registry = opened.framework.bundleContext
            val api = opened.bundles.getValue("scan-api")
            val owner = opened.bundles.getValue("scan-owner")
            val caller = opened.bundles.getValue("scan-caller")
            for (name in listOf("scan-owner", "scan-trailing", "scan-todo")) {
                val bundle = opened.bundles.getValue(name)
                val wire = bundle.adapt(BundleWiring::class.java).getRequiredWires(PackageNamespace.PACKAGE_NAMESPACE)
                    .single { it.capability.attributes[PackageNamespace.PACKAGE_NAMESPACE] == "example.scan.api" }
                assertSame(api, wire.providerWiring.bundle)
            }
            val ownerWire = caller.adapt(BundleWiring::class.java).getRequiredWires(PackageNamespace.PACKAGE_NAMESPACE)
                .single { it.capability.attributes[PackageNamespace.PACKAGE_NAMESPACE] == "example.scan.owner" }
            assertSame(owner, ownerWire.providerWiring.bundle)
            val extensionTracker = ServiceTracker<PluginDefinitionProvider, PluginDefinitionProvider>(registry,
                registry.createFilter("(&(objectClass=${PluginDefinitionProvider::class.java.name})(lsprivilege.extension.point=example.scan.checks))"), null)
            extensionTracker.open(); users += AutoCloseable { extensionTracker.close() }
            opened.bundles.getValue("scan-trailing").start()
            opened.bundles.getValue("scan-todo").start()
            val deadline = System.nanoTime() + 10_000_000_000L
            while (extensionTracker.serviceReferences.orEmpty().size < 2 && System.nanoTime() < deadline) Thread.sleep(20)
            val references = extensionTracker.serviceReferences.orEmpty().toList()
            assertEquals(2, references.size)
            assertEquals(setOf("scan-trailing", "scan-todo"), references.map { it.bundle.location }.toSet())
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
            owner.start()
            val ownerTracker = ServiceTracker<PluginDefinitionProvider, PluginDefinitionProvider>(registry,
                registry.createFilter("(&(objectClass=${PluginDefinitionProvider::class.java.name})(service.bundleid=${owner.bundleId})(lsprivilege.operation.id=example.scan.local))"), null)
            ownerTracker.open(); users += AutoCloseable { ownerTracker.close() }
            checkNotNull(ownerTracker.waitForService(10_000))
            val describeTracker = ServiceTracker<PluginDefinitionProvider, PluginDefinitionProvider>(registry,
                registry.createFilter("(&(objectClass=${PluginDefinitionProvider::class.java.name})(service.bundleid=${owner.bundleId})(lsprivilege.operation.id=example.scan.describe))"), null)
            describeTracker.open(); users += AutoCloseable { describeTracker.close() }
            val describeType = checkNotNull(describeTracker.waitForService(10_000)).serviceType
            assertSame(owner.adapt(BundleWiring::class.java).classLoader, describeType.classLoader)
            caller.start()
            val callerTracker = ServiceTracker<PluginDefinitionProvider, PluginDefinitionProvider>(registry,
                registry.createFilter("(&(objectClass=${PluginDefinitionProvider::class.java.name})(service.bundleid=${caller.bundleId})(lsprivilege.operation.id=example.scan.caller))"), null)
            callerTracker.open(); users += AutoCloseable { callerTracker.close() }
            checkNotNull(callerTracker.waitForService(10_000))
            val ownerKey = "scan-owner/exact-revision/config"
            val callerKey = "scan-caller/exact-revision/config"
            val describeKey = "scan-owner/describe/exact-revision/config"
            val ownerType = owner.loadClass("example.scan.owner.ScanOperations")
            val extensionKeys = references.map { "${it.bundle.location}/exact-revision/config" }
            val graph = OsgiCallerDefinitionGraph.create(registry,
                references.zip(extensionKeys).map { (reference, key) ->
                    OsgiDefinitionBinding(key, reference, { operations, extensions -> contextFor(reference.bundle.location, operations, extensions) })
                } + OsgiDefinitionBinding(ownerKey, ownerTracker.serviceReference,
                    { operations, extensions -> contextFor("scan-owner", operations, extensions) },
                    extensions = mapOf("example.scan.checks" to extensionKeys)) +
                OsgiDefinitionBinding(describeKey, describeTracker.serviceReference,
                    { operations, extensions -> contextFor("scan-owner", operations, extensions) }) +
                OsgiDefinitionBinding(callerKey, callerTracker.serviceReference,
                    { operations, extensions -> contextFor("scan-caller", operations, extensions) },
                    operations = mapOf(ownerType to ownerKey, describeType to describeKey)))
            val callerType = caller.loadClass("example.scan.caller.ScanCaller")
            val operation = OsgiOperations({ graph }, mapOf(callerType to callerKey)).resolve(callerType)
            assertSame(caller.adapt(BundleWiring::class.java).classLoader, operation.javaClass.classLoader)
            @Suppress("UNCHECKED_CAST")
            val invoke = operation as (suspend (String, Boolean) -> List<String>)
            val description = services.componentRuntime.getComponentDescriptionDTO(owner, "example.scan.owner.ScanOperations")
            val configurations = services.componentRuntime.getComponentConfigurationDTOs(requireNotNull(description))
            val componentId = ownerTracker.serviceReference.getProperty("component.id")
            assertTrue("Selected component=$componentId (${componentId?.javaClass?.name}); configurations=" +
                configurations.joinToString { "${it.id}:refs=${it.satisfiedReferences.map { reference -> reference.name }}" },
                configurations.any { dto -> dto.id == componentId && dto.satisfiedReferences.all {
                    reference -> reference.name == "osgi.ds.satisfying.condition"
                } })
            assertNull(registry.getServiceReference(PluginContext::class.java))
            val all = invoke("TODO ", true)
            assertEquals(2, all.size)
            assertTrue(all[0].toString().contains("ruleId=todo"))
            assertTrue(all[1].toString().contains("ruleId=trailing"))
            val filtered = invoke("TODO ", false)
            assertEquals(1, filtered.size)
            assertTrue(filtered.single().toString().contains("ruleId=trailing"))
        } finally {
            try {
                var cleanupFailure: Throwable? = null
                users.asReversed().forEach { owner ->
                    try { owner.close() } catch (failure: Throwable) {
                        if (cleanupFailure == null) cleanupFailure = failure else cleanupFailure!!.addSuppressed(failure)
                    }
                }
                cleanupFailure?.let { throw it }
            } finally {
                try { components?.close() } finally {
                    val stopped = runtime?.stop(10_000)?.type ?: FrameworkEvent.STOPPED
                    scope.cancel()
                    if (stopped == FrameworkEvent.STOPPED) {
                        prepared.asReversed().forEach { it.close() }
                        root.deleteRecursively()
                    }
                    assertEquals(FrameworkEvent.STOPPED, stopped)
                }
            }
        }
    }
}
