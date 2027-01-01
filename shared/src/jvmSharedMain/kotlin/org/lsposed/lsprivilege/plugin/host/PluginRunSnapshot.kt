package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Path
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.Flow

class FrozenRunSnapshot internal constructor(
    val runId: String,
    internal val preparation: FrozenPhysicalRunPreparation,
    internal val invocation: FrozenContainerInvocation,
) : AutoCloseable {
    val executionDomain get() = org.lsposed.lsprivilege.plugin.api.ExecutionDomain.valueOf(preparation.descriptor.executionDomain)
    private var available = true

    init { require(runId == preparation.runId) }

    @Synchronized
    internal fun split(): FrozenRunParts {
        check(available) { "run snapshot is no longer available" }
        available = false
        return FrozenRunParts(preparation, invocation)
    }

    fun prepareForPhysicalRun(): PreparedPluginRun = preparePluginRun(this)

    @Synchronized
    override fun close() {
        if (!available) return
        var failure: Throwable? = null
        try { preparation.close() } catch (error: Throwable) { failure = error }
        try { invocation.serviceOwner?.close() } catch (error: Throwable) {
            if (failure == null) failure = error else failure!!.addSuppressed(error)
        }
        available = false
        failure?.let { throw it }
    }
}

internal suspend fun <T> afterCanonicalFrozenLocale(
    localeValues: Flow<String>,
    block: suspend (String) -> T,
): T {
    val locale = requireCanonicalFrozenLocale(localeValues.first())
    return block(locale)
}

internal data class FrozenRunParts(
    val physical: FrozenPhysicalRunPreparation,
    val invocation: FrozenContainerInvocation,
)

internal data class FrozenContainerInvocation(
    val graph: ContainerObjectGraph,
    val serviceOwner: ContainerCapturedServiceOwner? = null,
    val resourceStorage: (suspend (Int, String, String, ContainerObjectGraph) -> ContainerObjectGraph)? = null,
    val transfer: (suspend (ContainerTransferTarget, ContainerObjectGraph) -> ContainerExecutionResult)? = null,
)

internal class FrozenPhysicalRunPreparation(
    val runId: String,
    val locale: String,
    val descriptor: PhysicalRunDescriptor,
    sources: Map<String, Path>,
    owners: AutoCloseable?,
    payloads: Map<String, ContainerFrozenPayload> = emptyMap(),
) : AutoCloseable {
    val sources = sources.toMap()
    val payloads = payloads.toMap()
    private var owners: AutoCloseable? = owners?.let { materialOwner ->
        object : AutoCloseable {
            private val remaining = mutableListOf<AutoCloseable>(materialOwner).apply {
                addAll(this@FrozenPhysicalRunPreparation.payloads.values)
            }
            @Synchronized override fun close() {
                val failures = arrayListOf<Throwable>()
                val entries = remaining.iterator()
                while (entries.hasNext()) {
                    try { entries.next().close(); entries.remove() } catch (failure: Throwable) { failures += failure }
                }
                if (failures.isNotEmpty()) throw PluginRuntimeCloseException("Frozen input owners failed to close", failures)
            }
        }
    }

    init {
        try {
            org.lsposed.lsprivilege.core.runhost.RunHostIdentity(runId, 1L)
            requireCanonicalFrozenLocale(locale)
            require(locale == descriptor.locale)
            require(this.sources.keys.intersect(this.payloads.keys).isEmpty()) { "Repeated frozen input source" }
            require(this.sources.keys + this.payloads.keys == descriptor.inputFacts().keys) { "Incomplete frozen input set" }
        } catch (failure: Throwable) {
            runCatching { close() }.onFailure(failure::addSuppressed)
            throw failure
        }
    }

    @Synchronized
    internal fun transferOwnersToMaterializer(): AutoCloseable =
        requireNotNull(owners) { "Frozen inputs already transferred" }.also { owners = null }

    @Synchronized
    override fun close() {
        val owned = owners ?: return
        owned.close()
        owners = null
    }
}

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
    private val prepareExecution: ((MaterializedRunWorkspace, FrozenContainerInvocation) -> PluginRunRuntime)? = null,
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
            val prepare = requireNotNull(prepareExecution) { "Container execution backend is unavailable" }
            val runtime = prepare(workspace, parts.invocation)
            require(runtime.workspace === workspace) { "Prepared execution owns a different workspace" }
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
    private val workspaceRoot: Path,
    private val runLauncher: PluginRunLauncher,
) {
    internal fun attackContainer(runtime: PluginRuntimeSet): org.lsposed.lsprivilege.plugin.api.Container =
        container(runtime) { runtime.environment.locale.first() }

    internal fun hostContainer(locale: String,
        executionDomain: org.lsposed.lsprivilege.plugin.api.ExecutionDomain = org.lsposed.lsprivilege.plugin.api.ExecutionDomain.APP_UID,
    ): org.lsposed.lsprivilege.plugin.api.Container {
        val frozenLocale = requireCanonicalFrozenLocale(locale)
        return container(null, executionDomain) { frozenLocale }
    }

    private fun container(runtime: PluginRuntimeSet?,
        executionDomain: org.lsposed.lsprivilege.plugin.api.ExecutionDomain = org.lsposed.lsprivilege.plugin.api.ExecutionDomain.APP_UID,
        locale: suspend () -> String): org.lsposed.lsprivilege.plugin.api.Container =
        object : org.lsposed.lsprivilege.plugin.api.Container {
            override suspend fun <R> execute(block: suspend () -> R): R {
                val callerContext = kotlinx.coroutines.currentCoroutineContext()
                return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    ContainerGraphCodec(runtime).use { codec ->
                        val graph = try { codec.encode(block, captureReferences = true) } catch (failure: Throwable) {
                            throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure("Container capture failed", failure)
                        }
                        val serviceOwner = try { codec.transferCapturedServiceOwner(callerContext) } catch (failure: Throwable) {
                            throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure("Container source Resource view capture failed", failure)
                        }
                        val snapshot = try {
                            val payloads = codec.physicalPayloads()
                            val capturedLocale = locale()
                            val origins = codec.capturedOrigins()
                            val descriptor = PhysicalRunDescriptor(locale = capturedLocale,
                                executionDomain = runtime?.input?.domain?.record?.executionDomain?.name
                                    ?: executionDomain.name,
                                graphs = origins.map { (id, origin) -> PhysicalRunCarrierCodec.capture(origin.input, id).copy(
                                    settingsStorageRoot = requireNotNull(origin.environment.settingsStorageRoot
                                        ?: origin.environment.contextRoot).toAbsolutePath().normalize().toString(),
                                    temporaryRoot = origin.environment.temporaryRoot?.toAbsolutePath()?.normalize()?.toString(),
                                ) },
                                payloads = payloads.map { it.physicalFact() })
                            descriptor.inputFacts()
                            val sources = origins.values.flatMap { it.containerSources.entries }.associate { it.toPair() }
                            val owner = object : AutoCloseable {
                                var retained: Map<Int, PluginRuntimeSet> = origins
                                override fun close() { retained = emptyMap() }
                            }
                            val runId = java.util.UUID.randomUUID().toString().replace("-", "")
                            FrozenRunSnapshot(runId,
                                FrozenPhysicalRunPreparation(runId, descriptor.locale, descriptor, sources, owner,
                                    codec.retainPhysicalPayloads()),
                                FrozenContainerInvocation(graph, serviceOwner))
                        } catch (failure: Throwable) {
                            runCatching { serviceOwner?.close() }.onFailure(failure::addSuppressed)
                            throw failure
                        }
                        val handle = try { runLauncher.start(snapshot) } catch (failure: Throwable) {
                            runCatching(snapshot::close).onFailure(failure::addSuppressed)
                            throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure("Container launch failed", failure)
                        }
                        try {
                            val terminal = handle.await()
                            terminal.runtimeFailure?.let { throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure(it) }
                            val result = terminal.result ?: throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure("Container returned no result")
                            fun decode(graph: ContainerObjectGraph): Any? = try { codec.decode(graph) } catch (failure: Throwable) {
                                throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure("Container result decoding failed", failure)
                            }
                            when (result.kind) {
                                ContainerExecutionResult.Kind.CANCELLED -> throw kotlinx.coroutines.CancellationException(result.detail)
                                // The worker already classified this as a body failure. Failure to restore
                                // its concrete Throwable must use the remote fallback, not change that origin.
                                ContainerExecutionResult.Kind.THREW -> throw (result.value?.let { graph ->
                                    runCatching { codec.decode(graph) as? Throwable }.getOrNull()
                                }
                                    ?: org.lsposed.lsprivilege.plugin.api.RemoteExecutionException(result.detail ?: "Remote body failed")).also { failure ->
                                        failure.stackTrace = result.remoteStack.map { StackTraceElement(it.className, it.methodName, it.fileName, it.line) }.toTypedArray()
                                    }
                                ContainerExecutionResult.Kind.RETURNED -> {
                                    @Suppress("UNCHECKED_CAST")
                                    return@withContext decode(requireNotNull(result.value)) as R
                                }
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            handle.requestStop()
                            throw cancelled
                        } finally {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable + kotlinx.coroutines.Dispatchers.IO) { handle.close() }
                        }
                    }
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

}
