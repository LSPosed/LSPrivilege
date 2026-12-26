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
    val identity: org.lsposed.lsprivilege.plugin.api.ModuleIdentity,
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

private fun FrozenRunModule.contains(ref: ExactExtensionRef): Boolean = identity == ref.module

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
    private val prepareExecution: ((MaterializedRunWorkspace, FrozenOperationInvocation) -> PluginRunRuntime)? = null,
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
            val prepare = requireNotNull(prepareExecution) { "The retired Operation request transport has no execution backend" }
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
    internal fun attackContainer(): org.lsposed.lsprivilege.plugin.api.Container =
        object : org.lsposed.lsprivilege.plugin.api.Container {
            override suspend fun <R> execute(block: suspend () -> R): R {
                // The old OperationRef transport cannot transfer an arbitrary closure.
                // Never execute it locally while presenting a physical Container result.
                throw org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure(
                    "The selected runtime does not yet provide generic Container execution",
                )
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
