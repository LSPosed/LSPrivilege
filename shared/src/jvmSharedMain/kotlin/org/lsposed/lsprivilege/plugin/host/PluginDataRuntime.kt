package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.*
import org.lsposed.lsprivilege.plugin.host.PackageExtensionRef as ExactExtensionRef
import org.lsposed.lsprivilege.plugin.core.*
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.CancellationException

class PluginDataImportRequest internal constructor(
    val kind: String,
    internal val importer: ExactExtensionRef?,
)

class PluginDataExportRequest internal constructor(
    val suggestedName: String,
    val mediaType: String,
    internal val exporter: ExactExtensionRef?,
)

interface PluginDataIo {
    suspend fun openImport(request: PluginDataImportRequest): ArtifactReader?
    suspend fun openExport(request: PluginDataExportRequest): ArtifactWriter?
}

class PluginDataBusyException(message: String) : IllegalStateException(message)

internal class PluginDataRuntime private constructor(
    internal val owner: PluginRuntimeSet,
    private val root: Path,
    private val extensions: PluginExtensionRuntime,
    private val modules: PluginModuleRuntime,
    private val contexts: ProviderContexts,
    private val io: PluginDataIo,
) : AutoCloseable {
    private val catalog: PluginDataCatalog
    private val packageArtifacts = LinkedHashMap<String, Path>()
    private val artifactFlows = HashMap<String, MutableStateFlow<List<ArtifactRecord>>>()
    private val activatedDomains = LinkedHashSet<OperationActivationDomain>()
    private val activatedOperationCallers = LinkedHashSet<Pair<OperationActivationDomain, ExactExtensionRef>>()
    private val operationBindingPlans = LinkedHashMap<OperationActivationDomain, OperationBindingPlan>()
    private var packageResourcesProjected = false
    private val operationRoutes = LinkedHashMap<Pair<ExactExtensionRef, OperationActivationDomain>, GeneratedOperationRoute>()
    private val dataFailures = ArrayList<PluginFailure>()
    private var state = DataRuntimeState.OPEN
    private var activeOperations = 0
    private var activePayloadLeases = 0
    private var runCoordinator: PluginRunCoordinator? = null
    private val publicationLock = Any()
    private val refreshLock = Any()

    val artifacts: ArtifactManager

    init {
        createNoFollowDirectories(root, Path.of("objects", "artifact"))
        createNoFollowDirectories(root, Path.of("staging"))
        cleanStaging()
        catalog = PluginDataCatalog(root, ::validateStoredArtifact)
        artifacts = ArtifactManagerImpl()
        isolatePreexistingH4Failures()
        reclaimOrphans()
    }

    fun failures(): List<PluginFailure> = synchronized(this) { extensions.failures() + dataFailures.toList() }

    @Synchronized
    internal fun activate(activation: OperationActivationScope) {
        requireOpen("activate PluginDataRuntime")
        val existingPlan = operationBindingPlans[activation.domain]
        require(existingPlan == null || existingPlan == activation.bindingPlan) {
            "operation binding plan changed after activation began"
        }
        activation.bindingPlan.domainEnabledInstallations.forEach { identity ->
            require(owner.pluginSet.plugins.any { it.installed.identity == identity }) {
                "domain-enabled installation is not globally enabled and loaded: $identity"
            }
        }
        activation.bindingPlan.requireDomainEnabledSelections()
        require(activation.caller.plugin.toPackageIdentity() in activation.bindingPlan.domainEnabledInstallations) {
            "activation caller is not enabled in this domain: ${activation.caller}"
        }
        if (existingPlan == null) operationBindingPlans[activation.domain] = activation.bindingPlan
        extensions.activate(activation)
        val operationKey = activation.domain to activation.caller
        if (operationKey !in activatedOperationCallers) {
            owner.operations.activate(activation.domain, activation.caller, activation.bindingPlan)
            activatedOperationCallers += operationKey
        }
        if (activation.domain in activatedDomains) return
        try {
            if (!packageResourcesProjected) {
                projectPackageResources(activation)
                packageResourcesProjected = true
            }
            activatedDomains += activation.domain
        } catch (error: Throwable) {
            throw error
        }
    }

    @Synchronized
    internal fun operationBindingPlan(domain: OperationActivationDomain): OperationBindingPlan =
        requireNotNull(operationBindingPlans[domain]) {
            "operation activation domain has no Host binding plan"
        }

    internal suspend fun freezeRunArtifact(ref: ArtifactRef): ArtifactSnapshot = artifacts.snapshot(ref)

    internal fun operationRoute(
        caller: ExactExtensionRef,
        activationDomain: OperationActivationDomain,
        executionDomain: ExecutionDomain,
    ): GeneratedOperationRoute = synchronized(this) {
        requireOpen("create an Operation route")
        val key = caller to activationDomain
        operationRoutes.getOrPut(key) {
            object : GeneratedOperationRoute, AutoCloseable {
                private var delegate: GeneratedOperationRoute? = null

                private fun route(): GeneratedOperationRoute = synchronized(this@PluginDataRuntime) {
                    requireOpen("invoke an Operation")
                    delegate ?: requireNotNull(runCoordinator) { "Operation child runtime is unavailable" }
                        .operationRoute(caller, activationDomain, executionDomain, operationBindingPlan(activationDomain))
                        .also { delegate = it }
                }

                override suspend fun invoke(
                    ref: OperationRef<*, *>,
                    arguments: List<Any?>,
                ): Any? = route().invoke(ref, arguments)

                override fun invokeBlocking(
                    ref: OperationRef<*, *>,
                    arguments: List<Any?>,
                ): Any? = route().invokeBlocking(ref, arguments)

                override fun close() {
                    (delegate as? AutoCloseable)?.close()
                }
            }
        }
    }

    internal fun bindRunCoordinator(coordinator: PluginRunCoordinator) = synchronized(this) {
        requireOpen("bind a run coordinator")
        val current = runCoordinator
        require(current == null || current === coordinator) { "data runtime already has a different run coordinator" }
        runCoordinator = coordinator
    }

    override fun close() {
        synchronized(this) {
            when (state) {
                DataRuntimeState.CLOSED -> return
                DataRuntimeState.CLOSING -> throw PluginDataBusyException("data runtime close is already in progress")
                DataRuntimeState.OPEN -> Unit
            }
            if (activeOperations != 0 || activePayloadLeases != 0) {
                throw PluginDataBusyException(
                    "data runtime has $activeOperations active operation(s) and $activePayloadLeases active lease(s)",
                )
            }
            state = DataRuntimeState.CLOSING
        }
        try {
            val failures = ArrayList<Throwable>()
            synchronized(this) { operationRoutes.values.toList().asReversed() }
                .forEach { route -> runCatching { (route as? AutoCloseable)?.close() }.exceptionOrNull()?.let(failures::add) }
            if (failures.isNotEmpty()) {
                val first = failures.removeAt(0)
                failures.forEach(first::addSuppressed)
                throw first
            }
            synchronized(this) { operationRoutes.clear() }
        } catch (error: Throwable) {
            synchronized(this) { state = DataRuntimeState.OPEN }
            throw error
        }
        owner.dataRuntimeClosed(this)
        synchronized(this) { state = DataRuntimeState.CLOSED }
    }

    private fun isolatePreexistingH4Failures() {
        extensions.failures().filter { failure -> failure.subject.substringBefore('/') in H4_POINTS }
            .groupBy { failure -> checkNotNull(contexts.moduleForIdentity(failure.module)) { "Failure module has no supplied execution identity" } }
            .forEach { (moduleId, failures) ->
                H4_POINTS.flatMap(extensions::coreContributions)
                    .filter { it.owner.dataRuntimeId() == moduleId }
                    .forEach(extensions::removeCoreContribution)
                dataFailures += contexts.failure(moduleId, "h4-fragment", PluginFailurePhase.VALIDATE, failures.first())
            }
    }

    private fun projectPackageResources(activation: OperationActivationScope) {
        val contributions = extensions.coreContributions(ARTIFACT_RESOURCE_POINT).groupBy { it.owner.dataRuntimeId() }
        contributions.values.forEach { moduleContributions ->
            val owner = moduleContributions.first()
            try {
                val artifacts = moduleContributions
                    .filter { it.model.point == ARTIFACT_RESOURCE_POINT }
                    .map(::projectArtifactResource)
                catalog.reconcilePackageRecords(
                    artifacts.map { it.first },
                )
                artifacts.forEach { (stored, path) -> packageArtifacts[stored.artifactId] = path }
            } catch (error: Throwable) {
                isolateOptional(owner, error)
            }
        }
        refreshAll()
    }

    private fun projectArtifactResource(contribution: CoreRuntimeContribution): Pair<StoredArtifact, Path> {
        val properties = contribution.properties as ArtifactResourceBeanModel
        val resource = contribution.owner.module.resources.single { it.id == properties.resourceId }
        val path = packageResourcePath(contribution, resource)
        val digest = dataSha256(Files.readAllBytes(path))
        val id = packageRecordId(contribution)
        val resourceRef = StoredResourceRef(contribution.owner.plugin.identity.stored(), contribution.owner.module.id, resource.id)
        val stored = StoredArtifact(
            id, properties.kind, digest, properties.displayNameKey, properties.mediaType,
            "package", originResource = resourceRef,
        )
        return stored to path
    }

    private fun packageResourcePath(contribution: CoreRuntimeContribution, resource: ResourceModel): Path {
        val path = contribution.owner.plugin.directory.resolve(resource.path).normalize()
        requireNoFollowFile(contribution.owner.plugin.directory, path)
        return path
    }

    private fun validateStoredArtifact(record: StoredArtifact) {
        if (record.originKind == "package") return
        val path = root.resolve("objects/artifact/${record.payloadDigest}.blob")
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) { "artifact object is missing" }
        require(dataSha256(Files.readAllBytes(path)) == record.payloadDigest) { "artifact object digest differs" }
    }

    private fun isolateOptional(contribution: CoreRuntimeContribution, error: Throwable): Nothing? {
        if (contribution.owner.module.loading != ModuleLoadingModel.OPTIONAL) throw error
        val moduleId = contribution.owner.dataRuntimeId()
        H4_POINTS.flatMap(extensions::coreContributions)
            .filter { it.owner.dataRuntimeId() == moduleId }
            .forEach(extensions::removeCoreContribution)
        dataFailures += contexts.failure(moduleId, "h4-fragment", PluginFailurePhase.VALIDATE, error)
        return null
    }

    private inline fun <T> operation(block: () -> T): T {
        synchronized(this) {
            requireOpen("use data runtime")
            activeOperations++
        }
        try {
            return block()
        } finally {
            synchronized(this) { activeOperations-- }
        }
    }

    private suspend fun <T> suspendOperation(block: suspend () -> T): T {
        synchronized(this) {
            requireOpen("use data runtime")
            activeOperations++
        }
        try {
            return block()
        } finally {
            synchronized(this) { activeOperations-- }
        }
    }

    private fun acquirePayloadLease() = synchronized(this) {
        requireOpen("acquire a data payload lease")
        activePayloadLeases++
    }

    private fun releasePayloadLease() {
        val reclaim = synchronized(this) {
            check(activePayloadLeases > 0) { "data payload lease underflow" }
            activePayloadLeases--
            activePayloadLeases == 0 && state == DataRuntimeState.OPEN
        }
        if (reclaim) reclaimOrphans()
    }

    private fun requireOpen(action: String) {
        check(state == DataRuntimeState.OPEN) { "cannot $action after data runtime close begins" }
    }

    private fun artifactPath(record: StoredArtifact): Path =
        packageArtifacts[record.artifactId] ?: root.resolve("objects/artifact/${record.payloadDigest}.blob")

    private fun storeObject(pool: String, suffix: String, bytes: ByteArray): String {
        val digest = dataSha256(bytes)
        val destination = root.resolve("objects/$pool/$digest.$suffix")
        if (!Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) atomicWriteNew(destination, bytes)
        else require(dataSha256(Files.readAllBytes(destination)) == digest) { "content-addressed object is corrupt" }
        return digest
    }

    private fun refreshAll() {
        val artifactKeys = synchronized(this) { artifactFlows.keys.toList() }
        artifactKeys.forEach(::refreshArtifacts)
    }

    private fun refreshArtifacts(kind: String) {
        synchronized(refreshLock) {
            val values = catalog.artifactSnapshot().values.filter { !it.deleted && it.kind == kind }.map { stored ->
                ArtifactRecord(
                    stored.artifactRef(), stored.artifactOrigin(contexts), stored.displayName, stored.mediaType,
                    Files.isRegularFile(artifactPath(stored), LinkOption.NOFOLLOW_LINKS) &&
                        runCatching { dataSha256(Files.readAllBytes(artifactPath(stored))) == stored.payloadDigest }.getOrDefault(false),
                )
            }
            synchronized(this) {
                artifactFlows.getOrPut(kind) { MutableStateFlow(emptyList()) }.value = values
            }
        }
    }

    private inner class ArtifactManagerImpl : ArtifactManager {
        override fun observe(kind: String): Flow<List<ArtifactRecord>> = operation {
            refreshArtifacts(kind)
            synchronized(this@PluginDataRuntime) { artifactFlows.getValue(kind) }
        }

        override suspend fun import(kind: String): ArtifactRef? = suspendOperation {
            val reader = io.openImport(PluginDataImportRequest(kind, null)) ?: return@suspendOperation null
            reader.use {
                val bytes = readAll(it)
                val stored = synchronized(publicationLock) {
                    val digest = storeObject("artifact", "blob", bytes)
                    val id = artifactRecordId(digest)
                    StoredArtifact(id, kind, digest, id, "application/octet-stream", "import").also {
                        catalog.createArtifact(it)
                    }
                }
                refreshArtifacts(kind)
                stored.artifactRef()
            }
        }

        override suspend fun ingest(
            kind: String,
            displayName: String,
            mediaType: String,
            payload: ReadablePayload,
        ): ArtifactIngestResult = suspendOperation {
            require(kind.isNotBlank() && displayName.isNotBlank() && mediaType.isNotBlank()) {
                "artifact ingest metadata must not be blank"
            }
            val stage = root.resolve("staging/${UUID.randomUUID()}.artifact")
            try {
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                payload.open().use { input ->
                    Files.newOutputStream(stage, java.nio.file.StandardOpenOption.CREATE_NEW).use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = input.read(buffer, 0, buffer.size)
                            if (count < 0) break
                            digest.update(buffer, 0, count)
                            output.write(buffer, 0, count)
                            size += count
                        }
                    }
                }
                require(size > 0L) { "artifact payload is empty" }
                val payloadDigest = digest.digest().joinToString("") { "%02x".format(it) }
                val stored = synchronized(publicationLock) {
                    val destination = root.resolve("objects/artifact/$payloadDigest.blob")
                    if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS)) {
                        require(hashFile(destination) == payloadDigest) { "content-addressed artifact object is corrupt" }
                        Files.deleteIfExists(stage)
                    } else {
                        Files.move(stage, destination, StandardCopyOption.ATOMIC_MOVE)
                    }
                    StoredArtifact(
                        artifactRecordId(payloadDigest), kind, payloadDigest, displayName, mediaType, "created",
                    ).also(catalog::createArtifact)
                }
                refreshArtifacts(kind)
                ArtifactIngestResult.Committed(stored.artifactRef())
            } catch (error: Throwable) {
                Files.deleteIfExists(stage)
                if (error is CancellationException) throw error
                ArtifactIngestResult.Failed("ARTIFACT_INGEST_FAILED")
            }
        }

        override suspend fun open(ref: ArtifactRef): ArtifactReader = operation {
            val stored = requireArtifact(ref)
            acquirePayloadLease()
            try {
                FileArtifactReader(artifactPath(stored), ::releasePayloadLease)
            } catch (error: Throwable) {
                releasePayloadLease()
                throw error
            }
        }

        override suspend fun export(ref: ArtifactRef): Boolean = suspendOperation {
            val stored = requireArtifact(ref)
            val writer = io.openExport(PluginDataExportRequest(stored.displayName, stored.mediaType, null))
                ?: return@suspendOperation false
            writer.use { output ->
                FileArtifactReader(artifactPath(stored), {}).use { input -> copy(input, output) }
                output.finish()
            }
            true
        }

        override suspend fun snapshot(ref: ArtifactRef): ArtifactSnapshot = operation {
            val stored = requireArtifact(ref)
            acquirePayloadLease()
            try {
                FileArtifactSnapshot(stored, artifactPath(stored), ::acquirePayloadLease, ::releasePayloadLease)
            } catch (error: Throwable) {
                releasePayloadLease()
                throw error
            }
        }

        override suspend fun delete(ref: ArtifactRef): ArtifactDeleteResult = operation {
            val stored = catalog.artifact(ref.id) ?: return@operation ArtifactDeleteResult.Missing(ref.id)
            if (stored.deleted) return@operation ArtifactDeleteResult.Missing(ref.id)
            if (stored.originKind == "package") return@operation ArtifactDeleteResult.Conflict("package artifacts cannot be deleted")
            catalog.deleteArtifact(stored.artifactId, stored.payloadDigest)
            refreshArtifacts(stored.kind)
            if (synchronized(this@PluginDataRuntime) { activePayloadLeases == 0 }) reclaimOrphans()
            ArtifactDeleteResult.Deleted
        }
    }

    private fun requireArtifact(ref: ArtifactRef): StoredArtifact {
        val stored = requireNotNull(catalog.artifact(ref.id)) { "artifact record is missing" }
        stored.requireRunEligible(ref)
        val path = artifactPath(stored)
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && dataSha256(Files.readAllBytes(path)) == ref.digest) {
            "artifact payload is unavailable or corrupt"
        }
        return stored
    }

    private fun cleanStaging() {
        val staging = root.resolve("staging")
        if (!Files.isDirectory(staging)) return
        Files.list(staging).use { paths -> paths.forEach(::deleteTree) }
    }

    private fun reclaimOrphans() {
        if (synchronized(this) { activeOperations != 0 }) return
        synchronized(publicationLock) {
            val artifactDigests = catalog.artifactSnapshot().values.filterNot(StoredArtifact::deleted)
                .filterNot { it.originKind == "package" }.mapTo(hashSetOf(), StoredArtifact::payloadDigest)
            if (synchronized(this) { activePayloadLeases == 0 }) {
                reclaimPool(root.resolve("objects/artifact"), artifactDigests)
            }
        }
    }

    private fun reclaimPool(directory: Path, retained: Set<String>) {
        if (!Files.isDirectory(directory)) return
        Files.list(directory).use { paths ->
            paths.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }.forEach { path ->
                val digest = path.fileName.toString().substringBefore('.')
                if (digest !in retained) Files.deleteIfExists(path)
            }
        }
    }

    companion object {
        internal fun open(
            owner: PluginRuntimeSet,
            root: Path,
            extensions: PluginExtensionRuntime,
            modules: PluginModuleRuntime,
            contexts: ProviderContexts,
            io: PluginDataIo,
        ): PluginDataRuntime = PluginDataRuntime(
            owner, root.toAbsolutePath().normalize(), extensions, modules, contexts, io,
        )
    }
}

private fun hashFile(path: Path): String {
    val digest = MessageDigest.getInstance("SHA-256")
    Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

private enum class DataRuntimeState { OPEN, CLOSING, CLOSED }

private class FileArtifactReader(
    private val path: Path,
    private val onClose: () -> Unit,
) : ArtifactReader {
    private val input = Files.newInputStream(path)
    private var closed = false
    override val size: Long = Files.size(path)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int = synchronized(this) {
        check(!closed) { "artifact reader is closed" }
        input.read(buffer, offset, length)
    }
    override fun close() {
        val release = synchronized(this) { if (closed) false else { closed = true; true } }
        if (release) try { input.close() } finally { onClose() }
    }
}

private class FileArtifactSnapshot(
    record: StoredArtifact,
    private val path: Path,
    private val acquire: () -> Unit,
    private val release: () -> Unit,
) : ArtifactSnapshot {
    override val ref = record.artifactRef()
    override val mediaType = record.mediaType
    override val size = Files.size(path)
    override val digest = record.payloadDigest
    private var closed = false
    override val source = object : ReadablePayload {
        override fun open(): ArtifactReader = synchronized(this@FileArtifactSnapshot) {
            check(!closed) { "artifact snapshot is closed" }
            acquire()
            try { FileArtifactReader(path, release) } catch (error: Throwable) { release(); throw error }
        }
    }
    override fun close() {
        val doRelease = synchronized(this) { if (closed) false else { closed = true; true } }
        if (doRelease) release()
    }
}

private fun copy(input: ArtifactReader, output: ArtifactWriter) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer, 0, buffer.size)
        if (count < 0) return
        output.write(buffer, 0, count)
    }
}

private fun readAll(input: ArtifactReader): ByteArray {
    val output = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    while (true) {
        val count = input.read(buffer, 0, buffer.size)
        if (count < 0) return output.toByteArray()
        output.write(buffer, 0, count)
    }
}

private fun artifactRecordId(digest: String) = "usr-${digest.take(16)}-${UUID.randomUUID().toString().replace("-", "").take(12)}"
private fun LoadedPluginModule.dataRuntimeId() = runtimeId()
private fun packageRecordId(contribution: CoreRuntimeContribution) =
    packageResourceRecordId(
        contribution.owner.plugin.identity,
        contribution.owner.module.id,
        contribution.model.id,
    )

internal fun packageResourceRecordId(
    plugin: PluginPackageIdentity,
    moduleId: String,
    contributionId: String,
): String {
    val coordinate = listOf(
        plugin.coordinate.groupId,
        plugin.coordinate.pluginId,
        plugin.versionCode.toString(),
        plugin.target.platform.name,
        plugin.target.architecture.name,
        plugin.target.minimumPlatformVersion?.toString() ?: "-",
        moduleId,
        contributionId,
    ).joinToString(":")
    return "pkg-${dataSha256(coordinate.encodeToByteArray()).take(32)}"
}

private fun StoredArtifact.artifactRef() = ArtifactRef(artifactId, kind, payloadDigest)
private fun PluginPackageIdentity.stored() = StoredPluginIdentity(
    coordinate.groupId, coordinate.pluginId, versionCode,
    target.platform.name, target.architecture.name, target.minimumPlatformVersion,
)
private fun StoredPluginIdentity.module(moduleId: String, contexts: ProviderContexts): ModuleIdentity = contexts.moduleIdentity(
    RuntimeModuleId(PluginPackageIdentity(PluginCoordinate(groupId, pluginId), versionCode,
        TargetModel(PlatformModel.valueOf(platform), ArchitectureModel.valueOf(architecture), minimumPlatformVersion)), moduleId))
private fun StoredExactRef.toApi(contexts: ProviderContexts) = org.lsposed.lsprivilege.plugin.api.ExactExtensionRef(plugin.module(moduleId, contexts), extensionPointId, extensionId)
private fun StoredResourceRef.toApi(contexts: ProviderContexts) = PluginResourceRef(plugin.module(moduleId, contexts), resourceId)
private fun StoredArtifact.artifactOrigin(contexts: ProviderContexts): ArtifactOrigin = when (originKind) {
    "package" -> ArtifactOrigin.Package(requireNotNull(originResource).toApi(contexts))
    "import" -> ArtifactOrigin.UserImport(originExtension?.toApi(contexts))
    "created" -> ArtifactOrigin.UserCreated(originExtension?.toApi(contexts))
    else -> error("unknown artifact origin $originKind")
}
private const val EXTRACTION_CATALOG_POINT = "lsprivilege.extractionCatalog"
private const val ARTIFACT_RESOURCE_POINT = "lsprivilege.artifactResource"
private val H4_POINTS = listOf(
    EXTRACTION_CATALOG_POINT,
    ARTIFACT_RESOURCE_POINT,
)
