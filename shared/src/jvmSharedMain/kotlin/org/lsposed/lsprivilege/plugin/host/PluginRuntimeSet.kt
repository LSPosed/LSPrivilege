package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Path

internal class PluginRuntimeSet internal constructor(
    val pluginSet: PluginSet,
    val modules: PluginModuleRuntime,
    val extensions: PluginExtensionRuntime,
    val operations: OperationRuntimeAdmission,
    private val contexts: ProviderContexts,
    private val dataRoot: Path,
    private val classLoaders: ModuleClassLoaderFactory,
    private val environment: PluginRuntimeEnvironment,
    private val compatibility: HostCompatibility,
    private val hostApiMajor: Int,
    private val hostApiMinor: Int,
) : AutoCloseable {
    internal fun resourceLibrary(module: RuntimeModuleId) = contexts.resourceLibrary(module)

    private var dataRuntime: PluginDataRuntime? = null
    private var activeDataRuntimeOpenCalls = 0
    private var state = RuntimeSetState.OPEN

    fun runCoordinator(
        dataRuntime: PluginDataRuntime,
        workspaceRoot: Path,
        runLauncher: PluginRunLauncher,
    ): PluginRunCoordinator {
        synchronized(this) {
            requireOpen("open a run coordinator")
            require(this.dataRuntime === dataRuntime && dataRuntime.owner === this) {
                "run coordinator data runtime is not owned by this plugin runtime"
            }
        }
        return PluginRunCoordinator(
            source = this,
            dataRuntime = dataRuntime,
            workspaceRoot = workspaceRoot,
            classLoaders = classLoaders,
            environment = environment,
            hostApiMajor = hostApiMajor,
            hostApiMinor = hostApiMinor,
            runLauncher = runLauncher,
        ).also(dataRuntime::bindRunCoordinator)
    }

    fun openDataRuntime(io: PluginDataIo): PluginDataRuntime {
        synchronized(this) {
            requireOpen("open a data runtime")
            check(dataRuntime == null && activeDataRuntimeOpenCalls == 0) {
                "plugin runtime already owns a data runtime"
            }
            activeDataRuntimeOpenCalls++
        }
        try {
            createNoFollowDirectories(requireNotNull(dataRoot.parent), Path.of(dataRoot.fileName.toString()))
            val opened = PluginDataRuntime.open(
                owner = this,
                root = dataRoot,
                extensions = extensions,
                modules = modules,
                contexts = contexts,
                io = io,
            )
            synchronized(this) {
                check(state == RuntimeSetState.OPEN) { "plugin runtime closed while opening a data runtime" }
                check(dataRuntime == null)
                dataRuntime = opened
            }
            return opened
        } finally {
            synchronized(this) { activeDataRuntimeOpenCalls-- }
        }
    }

    @Synchronized
    internal fun dataRuntimeClosed(runtime: PluginDataRuntime) {
        check(dataRuntime === runtime) { "data runtime is not owned by this plugin runtime" }
        dataRuntime = null
    }

    internal fun contextForAttack(
        module: RuntimeModuleId,
        activation: OperationActivationScope,
    ): ExecutionContext = contexts.context(module, activation)

    internal fun closeFailure(
        context: ExecutionContext,
        subject: String,
        error: Throwable,
    ) = contexts.closeFailure(context, subject, error)

    internal fun openAttackHost(
        dataRuntime: PluginDataRuntime,
        coordinator: PluginRunCoordinator,
        hostDomainId: String,
        executionDomain: org.lsposed.lsprivilege.plugin.api.ExecutionDomain,
        bindings: OperationBindingPlan,
    ): AttackRuntimeHost {
        synchronized(this) {
            requireOpen("open Attack contributions")
            require(this.dataRuntime === dataRuntime && dataRuntime.owner === this) {
                "Attack Host data runtime is not owned by this plugin runtime"
            }
        }
        return AttackRuntimeHost(this, dataRuntime, coordinator, hostDomainId, executionDomain, bindings)
    }

    override fun close() {
        synchronized(this) {
            when (state) {
                RuntimeSetState.CLOSED -> return
                RuntimeSetState.CLOSING -> throw IllegalStateException("plugin runtime close is already in progress")
                RuntimeSetState.OPEN -> Unit
            }
            if (activeDataRuntimeOpenCalls != 0 || dataRuntime != null) {
                throw IllegalStateException(
                    "plugin runtime still has $activeDataRuntimeOpenCalls data runtime open call(s) " +
                        "and ${if (dataRuntime == null) 0 else 1} open data runtime",
                )
            }
            state = RuntimeSetState.CLOSING
        }
        val failures = ArrayList<Throwable>()
        closeInto(extensions, failures)
        closeInto(contexts, failures)
        closeInto(modules, failures)
        closeInto(pluginSet, failures)
        synchronized(this) { state = RuntimeSetState.CLOSED }
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("one or more PluginSet runtime owners failed to close", failures)
        }
    }

    private fun requireOpen(action: String) {
        check(state == RuntimeSetState.OPEN) { "cannot $action after plugin runtime close begins" }
    }


}

private enum class RuntimeSetState {
    OPEN,
    CLOSING,
    CLOSED,
}

internal class PluginRuntimeBuildResult internal constructor(
    val runtime: PluginRuntimeSet?,
    val unavailable: Map<org.lsposed.lsprivilege.plugin.api.PluginCoordinate, String>,
    val installedButUnselected: Set<org.lsposed.lsprivilege.plugin.api.PluginCoordinate>,
    val corruptSelections: Set<org.lsposed.lsprivilege.plugin.api.PluginCoordinate>,
    val minimalHostReason: String?,
) {
    init {
        require((runtime == null) == (minimalHostReason != null)) {
            "minimal Host must not expose a plugin runtime"
        }
    }
}

internal fun closeInto(closeable: AutoCloseable, failures: MutableList<Throwable>) {
    try {
        closeable.close()
    } catch (error: Throwable) {
        failures += error
    }
}
