package org.lsposed.lsprivilege.plugin.host

import org.lsposed.lsprivilege.plugin.api.ArtifactRef
import org.lsposed.lsprivilege.plugin.api.EncodedResourceRef
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import org.lsposed.lsprivilege.plugin.api.ArtifactSnapshot
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.OperationRef
import org.lsposed.lsprivilege.plugin.api.OperationRequestEncoder
import org.lsposed.lsprivilege.plugin.api.GeneratedOperationRoute
import org.lsposed.lsprivilege.plugin.api.RootRequestBinder
import org.lsposed.lsprivilege.plugin.api.OperationOutcome
import org.lsposed.lsprivilege.plugin.api.OperationCall
import org.lsposed.lsprivilege.plugin.api.OperationCallResult
import org.lsposed.lsprivilege.plugin.api.OperationType
import org.lsposed.lsprivilege.plugin.api.OperationValue
import org.lsposed.lsprivilege.plugin.api.PluginTypeId
import org.lsposed.lsprivilege.plugin.core.ModuleModel
import org.lsposed.lsprivilege.plugin.core.FileKindModel
import org.lsposed.lsprivilege.plugin.core.OperationRefModel
import org.lsposed.lsprivilege.plugin.core.PLUGIN_MANIFEST_PATH
import org.lsposed.lsprivilege.plugin.api.ReadablePayload
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow

enum class PluginRunKind {
    ATTACK_ROOT,
    NESTED_OPERATION,
}

enum class FrozenRunFileRole {
    MANIFEST,
    CODE,
    NATIVE,
    RESOURCE,
    I18N,
}

data class FrozenRunModule(
    val id: RuntimeModuleId,
    val plugin: PluginPackageIdentity,
    val model: ModuleModel,
    val fileIds: List<String>,
    val resolvedDependencies: List<RuntimeModuleId> = emptyList(),
)

data class FrozenRunFile(
    val id: String,
    val plugin: PluginPackageIdentity,
    val relativePath: String,
    val role: FrozenRunFileRole,
    val size: Long,
    val sha256: String,
    internal val source: Path,
)

data class FrozenRunResource(
    val ref: ResourceRef<*>,
    val valueType: PluginTypeId,
    val bytes: ByteArray,
)

class FrozenRunSnapshot internal constructor(
    val runId: String,
    val hostApiMajor: Int,
    val hostApiMinor: Int,
    val kind: PluginRunKind,
    val caller: ExactExtensionRef,
    val executionDomain: ExecutionDomain,
    internal val activationDomain: OperationActivationDomain,
    val operation: OperationRef<*, *>,
    val request: OperationValue,
    val locale: String,
    modules: List<FrozenRunModule>,
    files: List<FrozenRunFile>,
    artifacts: List<ArtifactSnapshot>,
    private var directoryRetention: RetainedInstalledDirectories?,
    internal val operationBindings: OperationBindingPlan = OperationBindingPlan.EMPTY,
    resources: List<FrozenRunResource> = emptyList(),
) : AutoCloseable {
    val modules: List<FrozenRunModule> = java.util.List.copyOf(modules)
    val files: List<FrozenRunFile> = java.util.List.copyOf(files)
    val artifacts: List<ArtifactSnapshot> = java.util.List.copyOf(artifacts)
    val resources: List<FrozenRunResource> = java.util.List.copyOf(resources)

    private var state = FrozenSnapshotState.AVAILABLE

    init {
        requireCanonicalFrozenLocale(locale)
        require(modules.any { it.contains(activationDomain.attackRoot) }) {
            "exact operation activation root is outside the frozen module set"
        }
        require(this.modules.isNotEmpty()) { "run module closure must not be empty" }
        require(this.files.map(FrozenRunFile::id).toSet().size == this.files.size) { "run file ids must be unique" }
        require(this.artifacts.map(ArtifactSnapshot::ref).toSet().size == this.artifacts.size) {
            "run artifact refs must be unique"
        }
        require(this.resources.map { it.ref }.toSet().size == this.resources.size) {
            "run resource refs must be unique"
        }
    }

    @Synchronized
    internal fun split(): FrozenRunParts {
        check(state == FrozenSnapshotState.AVAILABLE) { "run snapshot is no longer available" }
        state = FrozenSnapshotState.SPLIT
        return FrozenRunParts(
            physical = FrozenPhysicalRunPreparation(
                runId,
                hostApiMajor,
                hostApiMinor,
                kind,
                executionDomain,
                activationDomain,
                locale,
                modules,
                files,
                artifacts,
                FrozenRunOwners(
                    requireNotNull(directoryRetention).also { directoryRetention = null },
                    artifacts,
                ),
                operationBindings,
                resources,
            ),
            invocation = FrozenOperationInvocation(caller, operation, request),
        )
    }

    /** Transfers this frozen run into a physical carrier plus separate operation invocation data. */
    fun prepareForPhysicalRun(): PreparedPluginRun = preparePluginRun(this)

    @Synchronized
    override fun close() {
        if (state != FrozenSnapshotState.AVAILABLE) return
        state = FrozenSnapshotState.CLOSED
        val failures = ArrayList<Throwable>()
        artifacts.asReversed().forEach { closeRunOwner(it, failures) }
        directoryRetention?.let { closeRunOwner(it, failures) }
        directoryRetention = null
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("run snapshot cleanup failed", failures)
    }
}

internal suspend fun <T> afterCanonicalFrozenLocale(
    localeValues: Flow<String>,
    block: suspend (String) -> T,
): T {
    val locale = requireCanonicalFrozenLocale(localeValues.first())
    return block(locale)
}

internal class FrozenRunOwners(
    private val directories: RetainedInstalledDirectories,
    private val artifacts: List<ArtifactSnapshot>,
) : AutoCloseable {
    private var closed = false

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val failures = ArrayList<Throwable>()
        artifacts.asReversed().forEach { closeRunOwner(it, failures) }
        closeRunOwner(directories, failures)
        if (failures.isNotEmpty()) throw PluginRuntimeCloseException("run source owner cleanup failed", failures)
    }
}

internal data class FrozenRunParts(
    val physical: FrozenPhysicalRunPreparation,
    val invocation: FrozenOperationInvocation,
)

internal data class FrozenOperationInvocation(
    val caller: ExactExtensionRef,
    val operation: OperationRef<*, *>,
    val request: OperationValue,
)

internal class FrozenPhysicalRunPreparation(
    val runId: String,
    val hostApiMajor: Int,
    val hostApiMinor: Int,
    val kind: PluginRunKind,
    val executionDomain: ExecutionDomain,
    val activationDomain: OperationActivationDomain,
    val locale: String,
    modules: List<FrozenRunModule>,
    files: List<FrozenRunFile>,
    artifacts: List<ArtifactSnapshot>,
    private var owners: AutoCloseable?,
    val operationBindings: OperationBindingPlan = OperationBindingPlan.EMPTY,
    resources: List<FrozenRunResource> = emptyList(),
) : AutoCloseable {
    val modules: List<FrozenRunModule> = java.util.List.copyOf(modules)
    val files: List<FrozenRunFile> = java.util.List.copyOf(files)
    val artifacts: List<ArtifactSnapshot> = java.util.List.copyOf(artifacts)
    val resources: List<FrozenRunResource> = java.util.List.copyOf(resources)

    init {
        try {
            requireCanonicalFrozenLocale(locale)
            require(activationDomain.hostDomainId.isNotBlank()) { "operation activation Host domain id is blank" }
            require(this.modules.any { it.contains(activationDomain.attackRoot) }) {
                "exact operation activation root is outside the frozen module set"
            }
            require(this.resources.map { it.ref }.toSet().size == this.resources.size) {
                "frozen ResourceRefs must be unique"
            }
            this.resources.forEach { resource ->
                require(this.modules.any {
                    it.plugin.coordinate == resource.valueType.coordinate &&
                        it.id.moduleId == resource.valueType.moduleId
                }) { "resource type owner is outside the frozen module set" }
            }
        } catch (failure: Throwable) {
            val owned = owners
            owners = null
            try {
                owned?.close()
            } catch (cleanup: Throwable) {
                failure.addSuppressed(cleanup)
            }
            throw failure
        }
    }

    @Synchronized
    internal fun transferOwnersToMaterializer(): AutoCloseable {
        try {
            validateFrozenPhysicalPreparation(this)
        } catch (problem: Throwable) {
            val owned = owners
            owners = null
            try {
                owned?.close()
            } catch (cleanup: Throwable) {
                problem.addSuppressed(cleanup)
            }
            throw problem
        }
        return requireNotNull(owners).also { owners = null }
    }

    @Synchronized
    override fun close() {
        val owned = owners ?: return
        owners = null
        owned.close()
    }
}

private fun FrozenRunModule.contains(ref: ExactExtensionRef): Boolean {
    val target = plugin.target
    return plugin.coordinate == ref.plugin.coordinate &&
        plugin.versionCode == ref.plugin.versionCode &&
        target.platform.name == ref.plugin.target.platform.name &&
        target.architecture.name == ref.plugin.target.architecture.name &&
        target.minimumPlatformVersion == ref.plugin.target.minimumPlatformVersion &&
        id.moduleId == ref.moduleId
}

private enum class FrozenSnapshotState { AVAILABLE, SPLIT, CLOSED }

/**
 * Starts one run from [snapshot]. Calling [start] transfers ownership of the snapshot to the launcher;
 * it must either hand the frozen inputs to the execution owner or close them if startup fails.
 */
fun interface PluginRunLauncher {
    fun start(snapshot: FrozenRunSnapshot): PluginRunHandle
}

/** In-process runner used when the Host explicitly chooses local execution. */
class LocalPluginRunLauncher internal constructor(
    private val workspaceRoot: Path,
    private val classLoaders: ModuleClassLoaderFactory,
    private val environment: PluginRuntimeEnvironment,
    private val compatibility: HostCompatibility,
) : PluginRunLauncher {
    override fun start(snapshot: FrozenRunSnapshot): PluginRunHandle = startSession(snapshot)

    internal fun startWithAdmissionHookForTest(
        snapshot: FrozenRunSnapshot,
        beforeOperationAdmission: () -> Unit,
        onOperationAdmission: (Boolean) -> Unit,
    ): PluginRunSession = startSession(snapshot, beforeOperationAdmission, onOperationAdmission)

    private fun startSession(
        snapshot: FrozenRunSnapshot,
        beforeOperationAdmission: (() -> Unit)? = null,
        onOperationAdmission: ((Boolean) -> Unit)? = null,
    ): PluginRunSession {
        val parts = snapshot.split()
        val workspace = LocalRunMaterializer(workspaceRoot).materialize(parts.physical)
        return try {
            val runtime = PluginRunRuntime.open(workspace, parts.invocation, classLoaders, environment, compatibility)
            if (beforeOperationAdmission == null) {
                runtime.start()
            } else {
                runtime.startWithAdmissionHookForTest(
                    beforeOperationAdmission,
                    requireNotNull(onOperationAdmission),
                )
            }
        } catch (error: Throwable) {
            try {
                workspace.close()
            } catch (cleanup: Throwable) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }
}

class PluginRunCoordinator internal constructor(
    private val source: PluginRuntimeSet,
    private val dataRuntime: PluginDataRuntime,
    private val workspaceRoot: Path,
    private val classLoaders: ModuleClassLoaderFactory,
    private val environment: PluginRuntimeEnvironment,
    private val hostApiMajor: Int,
    private val hostApiMinor: Int,
    private val runLauncher: PluginRunLauncher,
) {
    internal fun attackContainer(
        caller: ExactExtensionRef,
        activationDomain: OperationActivationDomain,
        executionDomain: ExecutionDomain,
        bindingPlan: OperationBindingPlan,
    ): org.lsposed.lsprivilege.plugin.api.Container = object : org.lsposed.lsprivilege.plugin.api.Container {
        override suspend fun <Q : Any, R : Any> execute(
            operation: OperationRef<Q, R>,
            request: Q,
        ): OperationOutcome<R> {
            try {
                val activation = OperationActivationScope(
                    caller,
                    activationDomain,
                    source.operations.contracts,
                    dataRuntime.operationRoute(caller, activationDomain, executionDomain),
                    bindingPlan,
                )
                dataRuntime.activate(activation)
                val admitted = source.operations.activate(activationDomain, caller, bindingPlan).runtime(operation)
                val adapter = requireNotNull(admitted.contributionFactory.transportAdapter) {
                    "Attack root has no generated transport adapter"
                }
                val encoded = adapter.encode(operation, request)
                require(encoded.operation == operation) { "request encoder changed the Attack operation identity" }
                val root = RuntimeModuleId(caller.plugin.toPackageIdentity(), caller.moduleId)
                val snapshot = freeze(
                    PluginRunKind.ATTACK_ROOT,
                    caller,
                    executionDomain,
                    activationDomain,
                    operation,
                    encoded.value,
                    root,
                    encoded.artifactRefs,
                    encoded.resourceRefs,
                )
                val session = start(snapshot)
                try {
                    val terminal = session.await()
                    if (terminal.runtimeFailure != null || terminal.primaryOutcome == null) {
                        throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure(
                            terminal.runtimeFailure ?: "RunHost closed without a business outcome",
                        )
                    }
                    @Suppress("UNCHECKED_CAST")
                    return adapter.decodeResult(operation, terminal.primaryOutcome) as OperationOutcome<R>
                } finally {
                    session.close()
                }
            } catch (failure: org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure) {
                throw failure
            } catch (failure: Throwable) {
                throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure(
                    "Attack root could not be invoked through its frozen run snapshot",
                    failure,
                )
            }
        }
    }

    fun materializer(): LocalRunMaterializer = LocalRunMaterializer(workspaceRoot)

    fun start(snapshot: FrozenRunSnapshot): PluginRunHandle = runLauncher.start(snapshot)

    internal fun startWithAdmissionHookForTest(
        snapshot: FrozenRunSnapshot,
        beforeOperationAdmission: () -> Unit,
        onOperationAdmission: (Boolean) -> Unit,
    ): PluginRunSession = requireLocalLauncher().startWithAdmissionHookForTest(
        snapshot,
        beforeOperationAdmission,
        onOperationAdmission,
    )

    private fun requireLocalLauncher(): LocalPluginRunLauncher =
        runLauncher as? LocalPluginRunLauncher
            ?: error("admission test hook requires the explicitly selected local run launcher")

    internal fun operationRoute(
        caller: ExactExtensionRef,
        activationDomain: OperationActivationDomain,
        executionDomain: ExecutionDomain,
        bindingPlan: OperationBindingPlan = OperationBindingPlan.EMPTY,
    ): GeneratedOperationRoute = object : GeneratedOperationRoute, AutoCloseable {
        private var closed = false
        private val childSessions = LinkedHashSet<PluginRunHandle>()

        override suspend fun invoke(
            ref: OperationRef<*, *>,
            arguments: List<Any?>,
        ): Any? {
            val admitted = this@PluginRunCoordinator.source.operations
                .activate(activationDomain, caller, bindingPlan).runtime(ref)
            val adapter = requireNotNull(admitted.contributionFactory.transportAdapter) {
                "tool Operation has no generated transport adapter"
            }
            require(arguments.size == 1) { "container Operation transport requires one request argument" }
            val request = adapter.encode(ref, requireNotNull(arguments.single()) { "Operation request is null" })
            return adapter.decodeResult(ref, invokeEncoded(ref, request))
        }

        private suspend fun invokeEncoded(
            ref: OperationRef<*, *>,
            request: org.lsposed.lsprivilege.plugin.api.EncodedOperationRequest,
        ): org.lsposed.lsprivilege.plugin.api.OperationCallResult {
            check(!synchronized(this) { closed }) { "source operation executor is closed" }
            val callerContribution = try {
                this@PluginRunCoordinator.source.extensions.requireCoreContribution(caller)
            } catch (_: RuntimeException) {
                return OperationOutcome.Refused("operation.caller.unavailable", "operation caller is unavailable")
            }
            val operation = ref
            if (request.operation != operation) {
                return OperationOutcome.Refused("operation.request.invalid", "encoded request identifies another operation")
            }
            val admitted = this@PluginRunCoordinator.source.operations
                .activate(activationDomain, caller, bindingPlan).runtime(operation)
            val descriptor = admitted.descriptor.operations.singleOrNull { it.ref == operation }
                ?: return OperationOutcome.Refused("operation.missing", "tool operation is not admitted")
            if (executionDomain !in descriptor.domains) {
                return OperationOutcome.Refused("operation.domain.mismatch", "tool operation is unavailable in this domain")
            }
            try {
                requireProviderVisible(callerContribution.owner, admitted.owner)
            } catch (_: IllegalArgumentException) {
                return OperationOutcome.Refused("operation.provider.unavailable", "tool operation is not visible to this source")
            }
            val snapshot = try {
                freeze(
                    PluginRunKind.NESTED_OPERATION,
                    caller,
                    executionDomain,
                    activationDomain,
                    operation,
                    request.value,
                    RuntimeModuleId(caller.plugin.toPackageIdentity(), caller.moduleId),
                    request.artifactRefs,
                    request.resourceRefs,
                )
            } catch (_: RuntimeException) {
                return OperationOutcome.Refused("operation.request.resources-invalid", "tool request resources are invalid")
            }
            val session = try {
                start(snapshot)
            } catch (_: RuntimeException) {
                return OperationOutcome.Refused("operation.run.unavailable", "tool operation could not be started")
            }
            synchronized(this) {
                if (closed) {
                    session.close()
                    return OperationOutcome.Cancelled(org.lsposed.lsprivilege.plugin.api.ExternalEffectState.NONE)
                }
                childSessions += session
            }
            return try {
                val terminal = session.await()
                val result = terminal.primaryOutcome ?: OperationOutcome.Unknown(
                    "operation.result.missing",
                    "tool operation returned no result",
                    org.lsposed.lsprivilege.plugin.api.ExternalEffectState.UNKNOWN,
                )
                result
            } finally {
                session.close()
                synchronized(this) { childSessions.remove(session) }
            }
        }

        override fun invokeBlocking(
            ref: OperationRef<*, *>,
            arguments: List<Any?>,
        ): Any? = kotlinx.coroutines.runBlocking {
            invoke(ref, arguments)
        }

        override fun close() {
            val sessions = synchronized(this) {
                if (closed) return
                closed = true
                childSessions.toList()
            }
            sessions.forEach(PluginRunHandle::close)
        }
    }

    private suspend fun freeze(
        kind: PluginRunKind,
        caller: ExactExtensionRef,
        executionDomain: ExecutionDomain,
        activationDomain: OperationActivationDomain,
        operation: OperationRef<*, *>,
        request: OperationValue,
        root: RuntimeModuleId,
        artifactRefs: List<ArtifactRef>,
        resourceRefs: List<EncodedResourceRef> = emptyList(),
    ): FrozenRunSnapshot {
        val artifacts = ArrayList<ArtifactSnapshot>()
        var delegatedCleanup = false
        try {
            return afterCanonicalFrozenLocale(environment.locale) { locale ->
                val resources = resourceRefs.map { encoded ->
                    val type = encoded.valueType
                    val owner = source.modules.resolveUniqueModule(type.coordinate, type.moduleId)
                    val expectedClass = source.modules.requireOwnedClass(owner, type.className)
                    require(encoded.ref.typeId.isNotBlank()) { "resource reference has no resource type id" }
                    val resourceLibrary = environment.resourceLibraryFactory(
                        owner.plugin.toApiIdentity(),
                        org.lsposed.lsprivilege.plugin.api.ModuleIdentity(owner.plugin.toApiIdentity(), owner.moduleId),
                    )
                    val frozen = resourceLibrary.freeze(encoded.ref)
                    require(frozen.ref == encoded.ref) { "resource library froze another reference" }
                    FrozenRunResource(encoded.ref, type, frozen.bytes).also {
                        require(expectedClass.classLoader === source.modules.loader(owner)) {
                            "resource type has the wrong loaded owner"
                        }
                    }
                }
                artifactRefs.forEach { ref -> artifacts += dataRuntime.freezeRunArtifact(ref) }
                delegatedCleanup = true
                freezePrepared(
                    kind,
                    caller,
                    executionDomain,
                    activationDomain,
                    operation,
                    request,
                    locale,
                    root,
                    artifacts,
                    dataRuntime.operationBindingPlan(activationDomain),
                    resources,
                )
            }
        } catch (error: Throwable) {
            if (!delegatedCleanup) {
                artifacts.asReversed().forEach { artifact ->
                    try {
                        artifact.close()
                    } catch (cleanup: Throwable) {
                        error.addSuppressed(cleanup)
                    }
                }
            }
            throw error
        }
    }

    private fun freezePrepared(
        kind: PluginRunKind,
        caller: ExactExtensionRef,
        executionDomain: ExecutionDomain,
        activationDomain: OperationActivationDomain,
        operation: OperationRef<*, *>,
        request: OperationValue,
        locale: String,
        root: RuntimeModuleId,
        artifacts: List<ArtifactSnapshot>,
        operationBindings: OperationBindingPlan,
        resources: List<FrozenRunResource> = emptyList(),
    ): FrozenRunSnapshot {
            val selectedOperationRoots = operationBindings.selections.asSequence()
                .filter { it.caller == caller }
                .map { RuntimeModuleId(it.implementation.plugin.toPackageIdentity(), it.implementation.moduleId) }
                .plus(
                    operationBindings.extensionSelections.asSequence()
                        .filter { it.caller == caller }
                        .flatMap { it.contributions.asSequence() }
                        .map { RuntimeModuleId(it.plugin.toPackageIdentity(), it.moduleId) },
                )
                .plus(
                    operationBindings.domainEnabledInstallations.asSequence().flatMap { identity ->
                        source.pluginSet.moduleOrder.asSequence()
                            .filter { it.plugin.identity == identity }
                            .map { it.runtimeId() }
                    },
                )
                .toList()
            val closure = moduleClosure(root, selectedOperationRoots)
        val plugins = closure.map { it.plugin }.distinctBy { it.identity }
        val retention = source.pluginSet.retainInstalledDirectories(plugins.map { it.directory })
        try {
            val (modules, files) = freezeModuleFiles(closure)
            return FrozenRunSnapshot(
                runId = java.util.UUID.randomUUID().toString().replace("-", ""),
                hostApiMajor = hostApiMajor,
                hostApiMinor = hostApiMinor,
                kind = kind,
                caller = caller,
                executionDomain = executionDomain,
                activationDomain = activationDomain,
                operation = operation,
                request = request,
                locale = locale,
                modules = modules,
                files = files,
                artifacts = artifacts,
                resources = resources,
                directoryRetention = retention,
                operationBindings = operationBindings,
            )
        } catch (error: Throwable) {
            artifacts.asReversed().forEach { artifact ->
                try {
                    artifact.close()
                } catch (cleanup: Throwable) {
                    error.addSuppressed(cleanup)
                }
            }
            try {
                retention.close()
            } catch (cleanup: Throwable) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    private fun moduleClosure(
        root: RuntimeModuleId,
        additionalRoots: Collection<RuntimeModuleId> = emptyList(),
    ): List<LoadedPluginModule> {
        val byId = source.pluginSet.moduleOrder.associateBy(LoadedPluginModule::runtimeId)
        val included = linkedSetOf<RuntimeModuleId>()
        fun include(id: RuntimeModuleId) {
            if (!included.add(id)) return
            val loaded = requireNotNull(byId[id]) { "run module is not loaded: $id" }
            loaded.resolvedDependencies.forEach(::include)
        }
        include(root)
        additionalRoots.forEach(::include)
        return source.pluginSet.moduleOrder.filter { it.runtimeId() in included }
    }

    private fun requireProviderVisible(caller: LoadedPluginModule, provider: RuntimeModuleId) {
        val visible = moduleClosure(caller.runtimeId())
            .mapTo(hashSetOf(), LoadedPluginModule::runtimeId)
        require(provider in visible) { "operation surface provider is not visible to the backend module" }
    }

    private fun freezeModuleFiles(
        closure: List<LoadedPluginModule>,
    ): Pair<List<FrozenRunModule>, List<FrozenRunFile>> {
        val files = linkedMapOf<String, FrozenRunFile>()
        val modules = closure.map { loaded ->
            val plugin = loaded.plugin.identity
            val roles = linkedMapOf<String, FrozenRunFileRole>()
            loaded.module.codeRoots.forEach { roles[it] = FrozenRunFileRole.CODE }
            loaded.module.nativeLibraries.forEach { roles[it.path] = FrozenRunFileRole.NATIVE }
            loaded.module.resources.forEach { roles.putIfAbsent(it.path, FrozenRunFileRole.RESOURCE) }
            loaded.module.i18n.forEach { roles.putIfAbsent(it.path, FrozenRunFileRole.I18N) }
            val fileIds = roles.flatMap { (relative, role) ->
                val declaration = loaded.plugin.admitted.manifest.files.single { it.path == relative }
                val declaredPath = loaded.plugin.directory.resolve(relative).normalize()
                val payloadPaths = when (declaration.kind) {
                    FileKindModel.FILE -> listOf(declaredPath)
                    FileKindModel.DIRECTORY -> Files.walk(declaredPath).use { paths ->
                        paths.peek { path ->
                            require(!Files.isSymbolicLink(path)) {
                                "run directory payload contains a symbolic link: $relative"
                            }
                        }.filter { Files.isRegularFile(it, LinkOption.NOFOLLOW_LINKS) }
                            .sorted()
                            .toList()
                    }.also { children ->
                        require(children.isNotEmpty()) { "run directory payload is empty: $relative" }
                    }
                }
                payloadPaths.map { path ->
                    require(path.startsWith(loaded.plugin.directory) && Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                        "run payload is not a regular installed file: $path"
                    }
                    val payloadRelative = loaded.plugin.directory.relativize(path).joinToString("/")
                    val id = fileId(plugin, payloadRelative)
                    val digest = declaration.sha256?.takeIf { declaration.kind == FileKindModel.FILE } ?: runSha256(path)
                    val frozen = FrozenRunFile(id, plugin, payloadRelative, role, Files.size(path), digest, path)
                    files[id]?.let { require(it == frozen) { "shared run file declaration differs" } }
                    files.putIfAbsent(id, frozen)
                    id
                }
            }
            FrozenRunModule(
                RuntimeModuleId(plugin, loaded.module.id),
                plugin,
                loaded.module,
                java.util.List.copyOf(fileIds),
                loaded.resolvedDependencies,
            )
        }
        closure.map { it.plugin }.distinctBy { it.identity }.forEach { installed ->
            val relative = PLUGIN_MANIFEST_PATH
            val path = installed.directory.resolve(relative)
            val id = fileId(installed.identity, relative)
            files[id] = FrozenRunFile(
                id,
                installed.identity,
                relative,
                FrozenRunFileRole.MANIFEST,
                Files.size(path),
                runSha256(path),
                path,
            )
        }
        return java.util.List.copyOf(modules) to java.util.List.copyOf(files.values)
    }

    private fun <T> requireExactRefs(label: String, declared: List<T>, encoded: List<T>) {
        require(declared.toSet().size == declared.size) { "$label refs contain duplicates" }
        require(encoded.toSet().size == encoded.size) { "encoded $label refs contain duplicates" }
        require(declared.toSet() == encoded.toSet()) { "$label refs differ from the encoded request" }
    }
}

private fun OperationRefModel.toApi() = OperationRef<Any, Any>(contractId, dispatchKey)

internal fun fileId(plugin: PluginPackageIdentity, relativePath: String): String =
    "${plugin.coordinate.groupId}:${plugin.coordinate.pluginId}:${plugin.versionCode}:${plugin.target.platform.name}:${plugin.target.architecture.name}:${plugin.target.minimumPlatformVersion ?: "any"}:$relativePath"

private fun closeRunOwner(owner: AutoCloseable, failures: MutableList<Throwable>) {
    try {
        owner.close()
    } catch (error: Throwable) {
        failures += error
    }
}

internal class LocalRunRouteUnavailableException(val executionDomain: ExecutionDomain) :
    IllegalStateException("local run route is unavailable for $executionDomain")

private class BorrowedArtifactSnapshot(
    private val delegate: ArtifactSnapshot,
) : ArtifactSnapshot {
    override val ref: ArtifactRef get() = delegate.ref
    override val mediaType: String get() = delegate.mediaType
    override val size: Long get() = delegate.size
    override val digest: String get() = delegate.digest
    override val source: ReadablePayload get() = delegate.source
    override fun close() = Unit
}
