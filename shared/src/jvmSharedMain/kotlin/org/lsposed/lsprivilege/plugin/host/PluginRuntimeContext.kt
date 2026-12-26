package org.lsposed.lsprivilege.plugin.host

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import org.lsposed.lsprivilege.plugin.api.ExtensionArea
import org.lsposed.lsprivilege.plugin.api.ModuleIdentity
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.PluginFailure
import org.lsposed.lsprivilege.plugin.api.PluginFailurePhase
import org.lsposed.lsprivilege.plugin.api.PluginIdentity
import org.lsposed.lsprivilege.plugin.api.PluginFiles
import org.lsposed.lsprivilege.plugin.api.PluginLocalization
import org.lsposed.lsprivilege.plugin.api.PluginStorage
import org.lsposed.lsprivilege.plugin.api.PluginSettingsMigration
import org.lsposed.lsprivilege.plugin.core.SettingsMigrationModel
import org.lsposed.lsprivilege.plugin.api.PluginArchitecture
import org.lsposed.lsprivilege.plugin.api.PluginPlatform
import org.lsposed.lsprivilege.plugin.api.PluginRuntimeTarget
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.GeneratedOperationContract
import org.lsposed.lsprivilege.plugin.api.GeneratedOperationRoute
import org.lsposed.lsprivilege.plugin.api.Operations
import org.lsposed.lsprivilege.plugin.api.ResourceLibrary
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import org.lsposed.lsprivilege.plugin.api.ResourceRevision
import org.lsposed.lsprivilege.plugin.api.ResourceType
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import org.apache.logging.log4j.Logger

data class PluginRuntimeEnvironment(
    val locale: StateFlow<String>,
    val loggerProvider: (String) -> Logger,
    val contextRoot: Path? = null,
    val runIdentity: Pair<String, Long>? = null,
    val preferencesStoreFactory: (Path, CoroutineScope) -> DataStore<Preferences> = { path, scope ->
        androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = scope) { path.toFile() }
    },
    val settingsMigrationTimeoutMillis: Long = 60_000,
    val resourceLibraryFactory: (PluginIdentity, ModuleIdentity) -> ResourceLibrary = { _, _ ->
        throw IllegalStateException("ResourceLibrary factory is unavailable")
    },
)

internal class PluginRuntimeContextFactory(
    private val modules: Map<RuntimeModuleId, LoadedPluginModule>,
    private val environment: PluginRuntimeEnvironment,
    private val compatibility: HostCompatibility,
    contextRoot: Path,
    runIdentity: Pair<String, Long>? = null,
    settingsMigrationFactory: (LoadedPluginModule, SettingsMigrationModel) -> PluginSettingsMigration = { _, migration ->
        error("settings migration implementation is unavailable: ${migration.implementationPoint}/${migration.implementationId}")
    },
) : AutoCloseable {
    private val authorityRoot = contextRoot.toAbsolutePath().normalize().also { root ->
        createNoFollowDirectories(requireNotNull(root.parent), Path.of(root.fileName.toString()))
    }
    private val settings = PluginSettingsOwner(
        authorityRoot.resolve("settings"),
        environment.preferencesStoreFactory,
        settingsMigrationFactory,
        environment.settingsMigrationTimeoutMillis,
    )
    private val contextRoot = authorityRoot.resolve("storage")
    private val contexts = java.util.concurrent.ConcurrentHashMap.newKeySet<ScopedPluginContext>()
    private val runIdentity = runIdentity
    private var closed = false
    lateinit var extensions: (RuntimeModuleId, OperationActivationScope) -> ExtensionArea

    @Synchronized
    fun context(
        moduleId: RuntimeModuleId,
        activation: OperationActivationScope,
    ): ScopedPluginContext {
        check(!closed) { "plugin context factory is closed" }
        val loaded = requireNotNull(modules[moduleId]) { "unknown runtime module $moduleId" }
        val plugin = loaded.plugin.toApiIdentity()
        val scope = PluginContextScope()
        val operations = ScopedOperations(
            activation.contracts.associate { contract ->
                contract.contractClass to { contract.createProxy(activation.route) }
            },
        )
        val loggerScope = HostLoggerScope(runIdentity)
        return try {
            ScopedPluginContext(
                plugin = plugin,
                module = ModuleIdentity(plugin, loaded.module.id),
                operations = operations,
                extensionDelegate = extensions(moduleId, activation),
                localization = PluginLocalizationImpl(environment.locale, loaded.plugin.directory,
                    loaded.plugin.admitted.manifest.files, loaded.module.i18n, compatibility, scope),
                storage = scope.own(PluginStorageImpl(loaded.plugin.identity.coordinate, loaded.module.id,
                    loaded.plugin.identity.directoryName, contextRoot, scope)),
                files = PluginFilesImpl(loaded.plugin.directory, loaded.plugin.admitted.manifest.files,
                    loaded.module.resources, compatibility, scope),
                settings = settings.scoped(loaded, scope),
                resourceLibraryProvider = {
                    environment.resourceLibraryFactory(plugin, ModuleIdentity(plugin, loaded.module.id))
                },
                loggerProvider = { name ->
                    loggerScope.logger(
                        pluginCoordinate = "${plugin.coordinate.groupId}:${plugin.coordinate.pluginId}",
                        pluginVersionCode = plugin.versionCode,
                        moduleId = loaded.module.id,
                        domainId = activation.domain.hostDomainId,
                        name = name,
                        delegate = environment.loggerProvider(name),
                    )
                },
                scope = scope,
                loggerScope = loggerScope,
                onClose = contexts::remove,
            ).also(contexts::add)
        } catch (error: Throwable) {
            try {
                scope.close()
            } catch (cleanup: Throwable) {
                error.addSuppressed(cleanup)
            }
            try {
                loggerScope.close()
            } catch (cleanup: Throwable) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        val failures = ArrayList<Throwable>()
        contexts.toList().asReversed().forEach { context ->
            closeContext(context, "context-factory/residual-context", failures)
        }
        closeInto(settings, failures)
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("one or more plugin contexts failed to close", failures)
        }
    }

    internal fun logCleanupFailure(owner: String, error: Throwable) {
        try {
            environment.loggerProvider("lsprivilege.plugin.host.runtime").warn(
                "runtime cleanup failed for $owner: ${error.message ?: error::class.java.name}",
            )
        } catch (_: Throwable) {
            // Cleanup reporting must not replace the original close failure.
        }
    }

    internal fun closeFailure(context: ScopedPluginContext, subject: String, error: Throwable): PluginFailure =
        failure(
            RuntimeModuleId(context.plugin.toPackageIdentity(), context.module.id),
            subject,
            PluginFailurePhase.CLOSE,
            error,
        )

    internal fun suppressCloseFailure(
        primary: Throwable,
        context: ScopedPluginContext,
        subject: String,
        error: Throwable,
    ) {
        val failure = closeFailure(context, subject, error)
        primary.addSuppressed(failure)
        logCleanupFailure(subject, failure)
    }

    internal fun closeContext(
        context: ScopedPluginContext,
        subject: String,
        failures: MutableList<Throwable>,
    ) {
        try {
            context.close()
        } catch (error: Throwable) {
            failures += closeFailure(context, subject, error)
        }
    }

    fun failure(
        moduleId: RuntimeModuleId,
        subject: String,
        phase: PluginFailurePhase,
        error: Throwable,
    ): PluginFailure {
        val loaded = requireNotNull(modules[moduleId])
        val plugin = loaded.plugin.toApiIdentity()
        return PluginFailure(
            plugin = plugin,
            module = ModuleIdentity(plugin, loaded.module.id),
            subject = subject,
            phase = phase,
            detail = error.message ?: error::class.java.name,
            cause = error,
        )
    }
}

internal class ScopedPluginContext(
    override val plugin: PluginIdentity,
    override val module: ModuleIdentity,
    override val operations: Operations,
    private val extensionDelegate: ExtensionArea,
    override val localization: PluginLocalization,
    override val storage: PluginStorage,
    override val files: PluginFiles,
    override val settings: DataStore<Preferences>,
    private val resourceLibraryProvider: () -> ResourceLibrary,
    private val loggerProvider: (String) -> Logger,
    private val scope: PluginContextScope,
    private val loggerScope: HostLoggerScope,
    private val onClose: (ScopedPluginContext) -> Unit,
    configuration: kotlinx.serialization.json.JsonObject = kotlinx.serialization.json.JsonObject(emptyMap()),
) : PluginContext, AutoCloseable {
    private val configurationText = configuration.toString()
    override val configuration: kotlinx.serialization.json.JsonObject
        get() = kotlinx.serialization.json.Json.parseToJsonElement(configurationText) as kotlinx.serialization.json.JsonObject
    private var closed = false
    override val extensions: ExtensionArea = object : ExtensionArea {
        override fun <T : Any> extensions(point: org.lsposed.lsprivilege.plugin.api.ExtensionPointName<T>): List<T> {
            scope.requireOpen()
            return extensionDelegate.extensions(point)
        }
    }
    private val resourceLibraryDelegate: ResourceLibrary by lazy(resourceLibraryProvider)
    override val resourceLibrary: ResourceLibrary
        get() {
            scope.requireOpen()
            return ScopedResourceLibrary(resourceLibraryDelegate, scope)
        }

    override fun logger(name: String): Logger {
        scope.requireOpen()
        require(name.isNotBlank()) { "logger name must not be blank" }
        return loggerProvider(name)
    }

    fun stopAccepting() = scope.stopAccepting()

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        scope.stopAccepting()
        val failures = ArrayList<Throwable>()
        closeInto(scope, failures)
        closeInto(loggerScope, failures)
        onClose(this)
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("plugin context failed to close", failures)
        }
    }
}

private class ScopedResourceLibrary(
    private val delegate: ResourceLibrary,
    private val scope: PluginContextScope,
) : ResourceLibrary {
    override suspend fun <T : Any> commit(type: ResourceType<T>, value: T): ResourceRevision<T> {
        scope.requireOpen()
        return delegate.commit(type, value).also { scope.requireOpen() }
    }

    override suspend fun <T : Any> read(
        type: ResourceType<T>,
        ref: ResourceRef<T>,
        expectedRevision: Long,
    ): T {
        scope.requireOpen()
        return delegate.read(type, ref, expectedRevision).also { scope.requireOpen() }
    }

    override suspend fun freeze(ref: ResourceRef<*>): org.lsposed.lsprivilege.plugin.api.FrozenResourceSnapshot {
        scope.requireOpen()
        return delegate.freeze(ref).also { scope.requireOpen() }
    }
}

internal data class OperationActivationScope(
    val caller: ExactExtensionRef,
    val domain: OperationActivationDomain,
    val contracts: Collection<GeneratedOperationContract<*>>,
    val route: GeneratedOperationRoute,
    val bindingPlan: OperationBindingPlan = OperationBindingPlan.EMPTY,
)

internal fun InstalledPluginPackage.toApiIdentity(): PluginIdentity = identity.toApiIdentity()

internal fun PluginPackageIdentity.toApiIdentity(): PluginIdentity = PluginIdentity(
    coordinate = coordinate,
    versionCode = versionCode,
    target = PluginRuntimeTarget(
        platform = PluginPlatform.valueOf(target.platform.name),
        architecture = PluginArchitecture.valueOf(target.architecture.name),
        minimumPlatformVersion = target.minimumPlatformVersion,
    ),
)
