package org.lsposed.lsprivilege.plugin.host

import java.nio.file.Path

class PluginRuntimeSet private constructor(
    val pluginSet: PluginSet,
    val modules: PluginModuleRuntime,
    val extensions: PluginExtensionRuntime,
    val operations: OperationRuntimeAdmission,
    private val contexts: PluginRuntimeContextFactory,
    private val dataRoot: Path,
    private val classLoaders: ModuleClassLoaderFactory,
    private val environment: PluginRuntimeEnvironment,
    private val compatibility: HostCompatibility,
    private val hostApiMajor: Int,
    private val hostApiMinor: Int,
) : AutoCloseable {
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

    /** Returns a local launcher for callers that explicitly select in-process execution. */
    fun localRunLauncher(workspaceRoot: Path): LocalPluginRunLauncher {
        synchronized(this) { requireOpen("create a local run launcher") }
        return LocalPluginRunLauncher(workspaceRoot, classLoaders, environment, compatibility)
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
    ): ScopedPluginContext = contexts.context(module, activation)

    internal fun closeFailure(
        context: ScopedPluginContext,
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

    companion object {
        internal fun prepareCaller(
            input: StandardPreparationInput,
            modules: PluginModuleRuntime,
            context: (StandardProviderRoutes, org.lsposed.lsprivilege.plugin.api.Operations,
                org.lsposed.lsprivilege.plugin.api.ExtensionArea) -> org.lsposed.lsprivilege.plugin.api.PluginContext,
            content: Map<String, StandardBundleContent> = emptyMap(),
        ): PreparedCaller {
            val publications = input.features.filter { it.installation in input.eligibleFeatures }
                .flatMap { it.bundles }.distinctBy { it.id.toString() to it.sha256 }.flatMap { bundle ->
                    val state = bundle.declarationState
                    if (state !is org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available) return@flatMap emptyList()
                    val location = "bundle:${bundle.id}:${bundle.sha256}"
                    state.declarations.mapNotNull { declaration ->
                        val publication = declaration.publication ?: return@mapNotNull null
                        val type = modules.requireOwnedClass(location, publication.definitionProvider)
                        require(org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider::class.java.isAssignableFrom(type)) {
                            "Generated definition entry has a different SDK Class: ${publication.definitionProvider}"
                        }
                        val provider = type.getConstructor().newInstance() as org.lsposed.lsprivilege.plugin.api.internal.PluginDefinitionProvider
                        require(provider.publicationId == publication.publicationId) { "Publication ID differs from its generated entry" }
                        require(provider.declaredProductType.name == publication.declaredProductType &&
                            provider.serviceType.name == (declaration.contract?.type ?: declaration.type)) {
                            "Generated definition types differ from the captured declaration: ${publication.publicationId}"
                        }
                        PreparedProviderMetadata(location, publication.publicationId, provider,
                            provider.serviceType, provider.declaredProductType, provider.dependencies.toList(),
                            declaration.contract?.takeIf { it.kind == "extension-point" }?.id)
                    }
                }
            val plan = StandardBindingPlan.create(input, publications) { location, name ->
                try { modules.loader(location).loadClass(name) } catch (_: ClassNotFoundException) { null }
            }
            return PreparedCaller(plan, plan.definitions(context), content)
        }

        internal class PreparedCaller(
            val plan: StandardBindingPlan,
            private val definitions: org.lsposed.lsprivilege.plugin.api.internal.CallerDefinitionGraph,
            content: Map<String, StandardBundleContent>,
        ) {
            val content = content.toMap()
            private fun contentFor(publication: StandardPublicationRef): StandardBundleContent {
                val provider = plan.providers.single { it.publication == publication }
                return content.getValue(provider.metadata.location)
            }
            fun files(publication: StandardPublicationRef, compatibility: HostCompatibility, scope: PluginContextScope): org.lsposed.lsprivilege.plugin.api.PluginFiles {
                val source = contentFor(publication)
                return PluginFilesImpl(source.root, source.files, source.resources, compatibility, scope, source.retention)
            }
            fun localization(publication: StandardPublicationRef, locale: kotlinx.coroutines.flow.StateFlow<String>,
                compatibility: HostCompatibility, scope: PluginContextScope): org.lsposed.lsprivilege.plugin.api.PluginLocalization {
                val source = contentFor(publication)
                return PluginLocalizationImpl(locale, source.root, source.files, source.localization, compatibility, scope, source.retention)
            }
            fun <T : Any> create(type: Class<T>): T {
                require(type.isAssignableFrom(plan.caller.metadata.serviceType)) { "Caller Class differs from its frozen entry" }
                return type.cast(definitions.get(plan.callerKey))
            }
        }

        fun open(
            pluginSet: PluginSet,
            stateRoot: Path,
            classLoaders: ModuleClassLoaderFactory,
            environment: PluginRuntimeEnvironment,
            compatibility: HostCompatibility,
        ): PluginRuntimeSet {
            val opened = ArrayList<AutoCloseable>()
            try {
                val scopedEnvironment = environment.copy(
                    resourceLibraryFactory = { plugin, module ->
                        FileResourceLibrary(
                            stateRoot.toAbsolutePath().normalize().resolve("plugin-resources")
                                .resolve(plugin.coordinate.groupId)
                                .resolve("${plugin.coordinate.pluginId}-${plugin.versionCode}")
                                .resolve(module.id),
                        )
                    },
                )
                val modules = PluginModuleRuntime.open(pluginSet, classLoaders).also(opened::add)
                val loadedModules = pluginSet.moduleOrder.associateBy {
                    it.runtimeId()
                }
                val contexts = PluginRuntimeContextFactory(
                    loadedModules,
                    scopedEnvironment,
                    compatibility,
                    scopedEnvironment.contextRoot ?: stateRoot.toAbsolutePath().normalize().resolve("plugin-context"),
                    settingsMigrationFactory = { loaded, migration ->
                        val extension = loaded.module.extensions.single {
                            it.point == migration.implementationPoint && it.id == migration.implementationId
                        }
                        val className = requireNotNull(extension.implementationClass)
                        val implementation = modules.requireOwnedClass(loaded.runtimeId(), className)
                        require(org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration::class.java.isAssignableFrom(implementation)) {
                            "settings migration $className does not implement PluginSettingsMigration"
                        }
                        @Suppress("UNCHECKED_CAST")
                        val constructor = implementation.getDeclaredConstructor()
                        require(java.lang.reflect.Modifier.isPublic(constructor.modifiers)) {
                            "settings migration $className must expose a public no-argument constructor"
                        }
                        constructor.newInstance() as org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration
                    },
                ).also(opened::add)
                val extensions = PluginExtensionRuntime(pluginSet, modules, contexts).also(opened::add)
                contexts.extensions = extensions::view
                val operations = OperationRuntimeAdmission(modules, extensions, contexts)
                return PluginRuntimeSet(
                    pluginSet,
                    modules,
                    extensions,
                    operations,
                    contexts,
                    stateRoot.toAbsolutePath().normalize().resolve("plugin-data"),
                    classLoaders,
                    scopedEnvironment,
                    compatibility,
                    compatibility.hostApiMajor,
                    compatibility.hostApiMinor,
                )
            } catch (error: Throwable) {
                val failures = arrayListOf(error)
                opened.asReversed().forEach { closeInto(it, failures) }
                closeInto(pluginSet, failures)
                failures.drop(1).forEach(error::addSuppressed)
                throw error
            }
        }
    }
}

private enum class RuntimeSetState {
    OPEN,
    CLOSING,
    CLOSED,
}

class PluginRuntimeBuildResult internal constructor(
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
