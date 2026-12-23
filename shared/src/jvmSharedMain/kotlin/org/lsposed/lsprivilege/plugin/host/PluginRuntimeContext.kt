package org.lsposed.lsprivilege.plugin.host

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import java.nio.file.Path
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import org.apache.logging.log4j.Logger
import org.lsposed.lsprivilege.plugin.api.*

internal data class PluginRuntimeEnvironment(
    val locale: StateFlow<String>, val loggerProvider: (String) -> Logger,
    val contextRoot: Path? = null, val runIdentity: Pair<String, Long>? = null,
    val preferencesStoreFactory: (Path, CoroutineScope) -> DataStore<Preferences> = { path, scope ->
        androidx.datastore.preferences.core.PreferenceDataStoreFactory.create(scope = scope) { path.toFile() }
    },
    val settingsMigrationTimeoutMillis: Long = 60_000,
)

/** Physical-session contract retained by the unfinished Data/worker bridge; no package Context implementation exists. */
internal interface ExecutionContext : PluginContext, AutoCloseable { fun stopAccepting() }

/** Supplied identities must come from actual standard inputs. This interface does not derive them from package manifests. */
internal interface ProviderContexts : AutoCloseable {
    fun moduleIdentity(module: RuntimeModuleId): ModuleIdentity
    fun moduleForIdentity(module: ModuleIdentity): RuntimeModuleId?
    fun resourceLibrary(module: RuntimeModuleId): ResourceLibrary
    fun context(module: RuntimeModuleId, activation: OperationActivationScope): ExecutionContext
    fun logCleanupFailure(owner: String, error: Throwable)
    fun failure(moduleId: RuntimeModuleId, subject: String, phase: PluginFailurePhase, error: Throwable): PluginFailure {
        val module = moduleIdentity(moduleId)
        return PluginFailure(module.plugin, module, subject, phase, error.message ?: error.javaClass.name, error)
    }
    fun closeFailure(context: ExecutionContext, subject: String, error: Throwable) =
        PluginFailure(context.plugin, context.module, subject, PluginFailurePhase.CLOSE, error.message ?: error.javaClass.name, error)
    fun suppressCloseFailure(primary: Throwable, context: ExecutionContext, subject: String, error: Throwable) {
        val failure = closeFailure(context, subject, error)
        primary.addSuppressed(failure)
        logCleanupFailure(subject, failure)
    }
    fun closeContext(context: ExecutionContext, subject: String, failures: MutableList<Throwable>) {
        try { context.close() } catch (error: Throwable) { failures += closeFailure(context, subject, error) }
    }
}

internal data class OperationActivationScope(
    val caller: PackageExtensionRef, val domain: OperationActivationDomain,
    val contracts: Collection<GeneratedOperationContract<*>>, val route: GeneratedOperationRoute,
    val bindingPlan: OperationBindingPlan = OperationBindingPlan.EMPTY,
)
