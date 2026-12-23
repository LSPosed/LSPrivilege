package org.lsposed.lsprivilege.plugin.host.osgi

import java.net.URI
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.util.Collections
import java.util.UUID
import java.util.jar.JarFile
import java.util.zip.ZipFile
import kotlinx.serialization.json.*
import org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider
import org.lsposed.lsprivilege.plugin.host.*
import org.lsposed.lsprivilege.plugin.host.distribution.*
import org.osgi.framework.Bundle
import org.osgi.framework.FrameworkEvent
import org.osgi.framework.namespace.PackageNamespace
import org.osgi.framework.wiring.BundleWiring
import org.osgi.util.tracker.ServiceTracker

/** The packaged ZIP is an input fact, not a synthesized Feature or a runtime version selection. */
internal class PackagedAndroidPlatformRuntime(val source: String, bytes: ByteArray) {
    private val archive = bytes.copyOf()
    val sha256: String = sha256(archive)
    val size: Long = archive.size.toLong()
    internal fun writeTo(path: Path) = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW).use { it.write(archive) }
}

/** Metadata-stage owner only. Keep this handle after any failed acquire/start/close and retry close. */
internal class AndroidProviderPreparation(
    private val input: StandardPreparationInput,
    workRoot: Path,
    private val platform: PackagedAndroidPlatformRuntime,
) : AutoCloseable {
    val directory: Path = workRoot.resolve("provider-preparation-${UUID.randomUUID()}")
    private var ownsDirectory = false
    private var acquired = false
    private var startAttempted = false
    private var closed = false
    private var transferred = false
    private var lifetime: AndroidMaterialLifetime? = AndroidMaterialLifetime()
    private var cleanupRecord: AndroidMaterialReclaimer.Record? = null
    private var stopped = false
    private val children = arrayListOf<StandardBundleCopy>()
    private val materialized = arrayListOf<MaterializedAndroidBundle>()
    private var runtime: AndroidFelixRuntime? = null
    private var components: AndroidComponentServices? = null
    private var tracker: ServiceTracker<PluginDefinitionProvider, PluginDefinitionProvider>? = null
    private var result: List<PreparedProviderMetadata>? = null
    private var providerReferences = emptyMap<Pair<String, String>, org.osgi.framework.ServiceReference<PluginDefinitionProvider>>()
    val metadata: List<PreparedProviderMetadata> get() = checkNotNull(result) { "Provider metadata has not been prepared" }
    val componentServices: AndroidComponentServices get() = checkNotNull(components) { "Component services have not started" }
    val platformSource: String get() = platform.source
    val platformSha256: String get() = platform.sha256
    val platformBundleIds: List<org.osgi.service.feature.ID> get() = children.filter { it.id.groupId == "org.apache.felix" && it.id.artifactId in platformLibraries }
        .map { standardIdCopy(it.id) }
    val directoryDiagnostics: List<Pair<String, DeclarationCatalogState>> = Collections.unmodifiableList(input.features
        .filter { it.installation in input.eligibleFeatures }.flatMap { feature -> feature.bundles.mapNotNull { bundle ->
            bundle.declarationState.takeUnless { it is DeclarationCatalogState.Available }?.let { bundle.id.toString() to it }
        } })

    /** Copy and verify first. This operation does not create a framework or open a provider. */
    @Synchronized fun acquireInputs(manager: PluginManager) {
        check(!closed && !ownsDirectory && !acquired) { "Input acquisition already attempted" }
        Files.createDirectory(directory)
        ownsDirectory = true // A failed create never grants ownership of an existing directory.
        manager.copyStandardPreparation(input, directory) { children += it }
        val archive = directory.resolve("platform.zip")
        platform.writeTo(archive)
        verifyPreparationFile(archive, platform.size, platform.sha256)
        check(archive.toFile().setReadOnly())
        copyPlatform(archive)
        cleanupRecord = AndroidMaterialReclaimer.register(checkNotNull(lifetime), AndroidMaterialCleanup(directory, children.map { it.childRoot }))
        acquired = true
    }

    private fun copyPlatform(archive: Path) = ZipFile(archive.toFile()).use { zip ->
        val index = requireNotNull(zip.getEntry("repository.xml")) { "Platform Repository is missing" }
        val parsed = parsePluginRepositoryXml(zip.getInputStream(index).use { it.readBytes() })
        require(parsed.referrals.isEmpty() && parsed.resources.size == platformLibraries.size) { "Unexpected platform Repository membership" }
        val seen = hashSetOf<String>()
        parsed.resources.forEach { resource ->
            val identity = resource.getCapabilities("osgi.identity").single().attributes
            val name = identity["osgi.identity"] as String
            require(name in platformLibraries) { "Unexpected platform role" }
            val version = requireNotNull(identity["version"]).toString()
            require(identity["type"] == "osgi.bundle" && seen.add(name)) { "Unexpected platform identity" }
            val attributes = resource.getCapabilities("osgi.content").single().attributes
            val uri = URI(attributes["url"] as String)
            require(!uri.isAbsolute && uri.rawAuthority == null && uri.rawQuery == null && uri.rawFragment == null)
            val relative = requireArchivePath(requireNotNull(uri.path)).toString().replace('\\', '/')
            val hash = (attributes["osgi.content"] as String).lowercase()
            require(hash.matches(Regex("[0-9a-f]{64}")))
            val size = (attributes["size"] as Number).toLong()
            val child = StandardBundleCopy(standardId("org.apache.felix:$name:jar:android-runtime:$version"), hash, size,
                directory.resolve("children/platform-${children.size}"))
            children += child
            Files.createDirectory(child.childRoot)
            Files.createDirectory(child.source.parent)
            val entry = requireNotNull(zip.getEntry(relative)) { "Indexed platform bundle is missing" }
            require(!entry.isDirectory)
            zip.getInputStream(entry).use { source -> Files.newOutputStream(child.source, StandardOpenOption.CREATE_NEW).use(source::copyTo) }
            verifyPreparationFile(child.source, size, hash)
            JarFile(child.source.toFile()).use { jar ->
                val manifest = requireNotNull(jar.manifest).mainAttributes
                require(manifest.getValue("Bundle-SymbolicName")?.substringBefore(';')?.trim() == name && manifest.getValue("Bundle-Version") == version)
                val provenance = jar.getInputStream(requireNotNull(jar.getEntry("META-INF/lsprivilege/platform-derivation.json")))
                    .use { Json.parseToJsonElement(it.readBytes().decodeToString()).jsonObject }
                require(provenance.getValue("schemaVersion").jsonPrimitive.int == 1 &&
                    provenance.getValue("sourceCoordinate").jsonPrimitive.content == "org.apache.felix:$name:$version" &&
                    provenance.getValue("sourceSha256").jsonPrimitive.content.matches(Regex("[0-9a-f]{64}")) &&
                    provenance.getValue("classifier").jsonPrimitive.content == "android-runtime" &&
                    provenance.getValue("transformation").jsonPrimitive.content == "fixed-platform-ee-v1" &&
                    provenance.getValue("minSdk").jsonPrimitive.int <= android.os.Build.VERSION.SDK_INT) { "Unexpected fixed platform derivation" }
            }
            check(child.source.toFile().setReadOnly())
        }
        require(seen == platformLibraries)
    }

    /** Consumes only captured facts and owned copies; it never reads Manager or constructs a business object. */
    @Synchronized fun startMetadata(timeoutMillis: Long = 10_000) {
        check(acquired && !closed && !startAttempted) { "Acquire inputs before the single metadata start attempt" }
        require(timeoutMillis > 0)
        startAttempted = true
        children.forEach { child ->
            verifyPreparationFile(child.source, child.size, child.sha256)
            materialized += AndroidBundleMaterializer.materialize(child.location, child.source.toFile(), child.childRoot.resolve("derived").toFile(),
                retainedInputs = AutoCloseable { deleteMaterializedDirectory(child.source.parent.toFile()) })
        }
        val opened = AndroidFelixRuntime.create(directory.resolve("framework").toFile(), materialized.map { it.revision }, hostExports, materialLifetime = checkNotNull(lifetime),
            prepareNative = { revision, paths -> materialized.single { it.revision === revision }.prepareNative(paths) })
        runtime = opened
        opened.start()
        opened.resolve()
        val services = AndroidComponentServices(opened)
        components = services
        fun platformLocation(name: String) = children.single { it.id.groupId == "org.apache.felix" && it.id.artifactId == name }.location
        services.start(platformLocation("org.apache.felix.configadmin"), platformLocation("org.apache.felix.scr"), timeoutMillis)
        val expected = expectedPublications()
        val uses = ServiceTracker<PluginDefinitionProvider, PluginDefinitionProvider>(opened.framework.bundleContext,
            PluginDefinitionProvider::class.java, null)
        tracker = uses
        uses.open()
        val businessLocations = children.filterNot { it.id.groupId == "org.apache.felix" && it.id.artifactId in platformLibraries }.map { it.location }.toSet()
        businessLocations.forEach { opened.bundles.getValue(it).start(Bundle.START_TRANSIENT) }
        val deadline = System.nanoTime() + java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        while (true) {
            val refs = uses.serviceReferences.orEmpty().toList()
            val matched = expected.map { publication -> refs.filter { reference ->
                reference.bundle?.location == publication.location && reference.getProperty("component.name") == publication.declaration.publication!!.componentName
            } }
            check(matched.none { it.size > 1 }) { "Duplicate exact definition-provider publication" }
            if (matched.all { it.size == 1 }) {
                val metadata = expected.zip(matched).map { (publication, references) ->
                    val reference = references.single()
                    val bundle = opened.bundles.getValue(publication.location)
                    val provider = checkNotNull(uses.getService(reference)) { "Exact provider disappeared during metadata acquisition" }
                    val declaration = publication.declaration
                    val facts = requireNotNull(declaration.publication)
                    val description = checkNotNull(services.componentRuntime.getComponentDescriptionDTO(bundle, facts.componentName))
                    check(description.implementationClass == facts.definitionProvider && provider.javaClass === bundle.loadClass(facts.definitionProvider)) { "Provider implementation differs from captured component" }
                    val componentId = reference.getProperty("component.id")
                    check(services.componentRuntime.getComponentConfigurationDTOs(description).any { it.id == componentId }) { "Provider is not owned by the exact SCR component configuration" }
                    val service = provider.serviceType
                    val product = provider.declaredProductType
                    check(service.name == (declaration.contract?.type ?: declaration.type) && product.name == facts.declaredProductType) { "Provider type facts differ from captured publication" }
                    val dependencies = provider.dependencies.toList()
                    (listOf(service, product) + dependencies.map { it.contract }).forEach { type ->
                        check(bundle.loadClass(type.name) === type) { "Provider type is not the owner's resolved Class: ${type.name}" }
                    }
                    val wires = bundle.adapt(BundleWiring::class.java).getRequiredWires(PackageNamespace.PACKAGE_NAMESPACE).map { wire ->
                        check(wire.providerWiring.bundle === opened.framework || wire.providerWiring.bundle in opened.bundles.values) { "Wire leaves captured preparation" }
                        PreparedPackageWire(wire.capability.attributes[PackageNamespace.PACKAGE_NAMESPACE] as String, wire.providerWiring.bundle.location)
                    }
                    PreparedProviderMetadata(publication.location, facts.componentName, service, product,
                        Collections.unmodifiableList(dependencies), Collections.unmodifiableList(wires))
                }
                providerReferences = expected.zip(matched).associate { (publication, references) ->
                    (publication.location to publication.declaration.publication!!.componentName) to references.single()
                }
                result = Collections.unmodifiableList(metadata)
                return
            }
            check(System.nanoTime() < deadline) { "Incomplete captured publication set: ${expected.zip(matched).filter { it.second.isEmpty() }.map { it.first.declaration.id }}" }
            Thread.sleep(20)
        }
    }

    private data class Expected(val location: String, val declaration: StaticPluginDeclaration)
    private fun expectedPublications(): List<Expected> = input.features.filter { it.installation in input.eligibleFeatures }.flatMap { feature ->
        feature.bundles.flatMap { bundle ->
            val state = bundle.declarationState
            if (state !is DeclarationCatalogState.Available) emptyList() else state.declarations.filter { it.publication != null }.map {
                Expected(children.single { child -> child.id == bundle.id && child.sha256 == bundle.sha256 }.location, it)
            }
        }
    }.distinctBy { it.location to it.declaration.publication!!.componentName }

    val registry: org.osgi.framework.BundleContext get() = checkNotNull(runtime).framework.bundleContext
    fun bundle(location: String): Bundle = checkNotNull(runtime).bundles.getValue(location)

    fun bindingPlan(): StandardBindingPlan = StandardBindingPlan.create(input, metadata) { location, name ->
        try { checkNotNull(runtime).bundles.getValue(location).loadClass(name) } catch (_: ClassNotFoundException) { null }
    }

    fun providerReference(provider: StandardProviderRoutes): org.osgi.framework.ServiceReference<PluginDefinitionProvider> {
        check(metadata.any { it.location == provider.metadata.location && it.componentName == provider.metadata.componentName })
        val reference = providerReferences.getValue(provider.metadata.location to provider.metadata.componentName)
        check(reference.bundle != null && checkNotNull(tracker).getService(reference) != null) {
            "FrozenProviderUnavailable: ${provider.exactKey}"
        }
        return reference
    }

    fun resource(location: String, path: String): ByteArray = checkNotNull(runtime).bundles.getValue(location)
        .getResource(path).let { checkNotNull(it) { "Missing captured bundle resource $path" }.openStream().use { stream -> stream.readBytes() } }

    val materialLifetime: AndroidMaterialLifetime get() = checkNotNull(lifetime)
    fun copiedSource(id: org.osgi.service.feature.ID, sha256: String): Path = children.single { it.id == id && it.sha256 == sha256 }.source

    /** Definitions and Contexts already own the token before this one-way handoff. */
    @Synchronized fun transferMaterials() {
        check(!closed && !transferred && result != null)
        tracker?.let { it.close(); tracker = null }
        components?.let { it.close(); components = null }
        if (!stopped) runtime?.let {
            check(it.stop(10_000).type == FrameworkEvent.STOPPED) { "Framework did not stop; preparation retains all materials" }
            stopped = true
        }
        val record = checkNotNull(cleanupRecord)
        record.transferred = true
        transferred = true
        ownsDirectory = false
        // A retained preparation handle must not become a hidden business graph owner.
        lifetime = null
        result = null
        providerReferences = emptyMap()
        runtime = null
        materialized.clear()
    }

    @Synchronized override fun close() {
        if (transferred) { closed = true; return }
        if (closed) return
        val failures = arrayListOf<Throwable>()
        fun attempt(block: () -> Unit) { try { block() } catch (error: Throwable) { failures += error } }
        tracker?.let { value -> attempt { value.close(); tracker = null } }
        components?.let { value -> attempt { value.close(); components = null } }
        if (!stopped) runtime?.let { value -> attempt {
            check(value.stop(10_000).type == FrameworkEvent.STOPPED) { "Framework did not stop; preparation files remain owned" }
            stopped = true
        } }
        if (failures.isEmpty() && (runtime == null || stopped)) {
            materialized.toList().asReversed().forEach { value -> attempt { value.close(); materialized.remove(value) } }
            if (failures.isEmpty() && ownsDirectory) attempt { deleteMaterializedDirectory(directory.toFile()); ownsDirectory = false }
            if (failures.isEmpty()) { cleanupRecord?.let(AndroidMaterialReclaimer::discard); cleanupRecord = null; lifetime = null; result = null; providerReferences = emptyMap(); runtime = null; closed = true }
        }
        if (failures.isNotEmpty()) throw IllegalStateException("Provider preparation cleanup incomplete; retain this handle and retry", failures.first()).apply {
            failures.drop(1).forEach(::addSuppressed)
        }
    }

    companion object {
        // Release versions and original hashes are pinned by the APK producer, not a second runtime table.
        private val platformLibraries = setOf("org.apache.felix.scr", "org.apache.felix.configadmin")
        private val hostExports = AndroidComponentServices.systemPackageExports + listOf(
            "org.lsposed.lsprivilege.plugin.api", "org.osgi.service.feature;version=1.0.0", "kotlinx.serialization.json", "kotlin", "kotlin.collections", "kotlin.comparisons", "kotlin.coroutines",
            "kotlin.coroutines.intrinsics", "kotlin.coroutines.jvm.internal", "kotlin.jvm.functions", "kotlin.jvm.internal", "kotlin.text",
        )
    }
}
