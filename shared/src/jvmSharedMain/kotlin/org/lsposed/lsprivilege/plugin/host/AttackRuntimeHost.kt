package org.lsposed.lsprivilege.plugin.host

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackDefinition
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackScripts
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackInputException
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackPhase
import org.lsposed.lsprivilege.plugin.api.host.extensionpoint.attack.AttackStatus
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.locks.ReentrantLock
import kotlin.coroutines.EmptyCoroutineContext

data class AttackRuntimeEntry(val id: String, val exactRef: ExactExtensionRef, val name: String = id, val description: String = "")

internal fun requireBackgroundAttackClose() {
    check(Dispatchers.Main.immediate.isDispatchNeeded(EmptyCoroutineContext)) {
        "Synchronous Attack close cannot block the UI thread; use closeAndJoin()"
    }
}

/** Discovers and owns Attack contributions from the already loaded package set. */
class AttackRuntimeHost internal constructor(
    private val runtime: PluginRuntimeSet,
    private val coordinator: PluginRunCoordinator,
    private val hostDomainId: String,
    private val executionDomain: ExecutionDomain,
) : AutoCloseable {
    init {
        require(hostDomainId == runtime.plan.hostDomainId && executionDomain == runtime.input.domain.record.executionDomain) {
            "Attack Host must use the captured execution domain"
        }
    }
    private val discovered = discover()
    private val openHandles = LinkedHashSet<AttackRuntimeHandle<*>>()

    fun entries(): List<AttackRuntimeEntry> = discovered.map { it.entry }

    fun open(exactRef: ExactExtensionRef): AttackRuntimeHandle<*> {
        val contribution = discovered.singleOrNull { it.entry.exactRef == exactRef }
            ?: error("Attack contribution is not active: $exactRef")
        val context = runtime.contextForAttack(exactRef)
        var openedContainer: org.lsposed.lsprivilege.plugin.api.Container? = null
        try {
            @Suppress("UNCHECKED_CAST")
            val definition = runtime.contribution(exactRef, AttackDefinition::class.java) as AttackDefinition<Any?, Any?>
            val status = checkNotNull(definition.status) { "Attack definition returned no status: $exactRef" }
            checkNotNull(status.value) { "Attack definition returned an empty status: $exactRef" }
            val container = coordinator.attackContainer(runtime).also { openedContainer = it }
            val handle = AttackRuntimeHandle(
                contribution.entry,
                definition,
                status,
                container,
                context,
                { _, subject, error -> runtime.closeFailure(exactRef, subject, error) },
            ) { closed -> synchronized(openHandles) { openHandles.remove(closed) } }
            openedContainer = null
            return handle.also { opened -> synchronized(openHandles) { openHandles += opened } }
        } catch (error: Throwable) {
            context.stopAccepting()
            (openedContainer as? AutoCloseable)?.let { closeable ->
                try {
                    closeable.close()
                } catch (cleanup: Throwable) {
                    error.addSuppressed(
                        runtime.closeFailure(exactRef, "${exactRef.extensionPointId}/${exactRef.extensionId}/rollback-container", cleanup),
                    )
                }
            }
            try {
                context.close()
            } catch (cleanup: Throwable) {
                error.addSuppressed(
                    runtime.closeFailure(exactRef, "${exactRef.extensionPointId}/${exactRef.extensionId}/rollback-context", cleanup),
                )
            }
            throw error
        }
    }

    /** Builds the first-install bindings for this Attack and all matching exact UI profiles. */
    internal fun defaultActivationRecord(
        exactRef: ExactExtensionRef,
        hostDomainId: String,
        executionDomain: ExecutionDomain,
    ): PluginActivationRecord {
        require(discovered.any { it.entry.exactRef == exactRef }) { "selected Attack is not active: $exactRef" }
        require(hostDomainId == runtime.plan.hostDomainId && executionDomain == runtime.input.domain.record.executionDomain) {
            "Activation domain differs from the captured caller domain"
        }
        val enabled = runtime.input.eligibleFeatures
        val operationSelections = runtime.plan.providers.flatMap { routes ->
            routes.operations.values.map { key ->
                val selected = runtime.plan.providers.single { it.exactKey == key }
                OperationBindingSelection(routes.exactReference, selected.metadata.contractId ?: selected.publication.declarationId, selected.exactReference)
            }
        }.distinct()
        val extensionSelections = runtime.plan.providers.flatMap { routes ->
            routes.extensions.map { (point, keys) -> ExtensionBindingSelection(routes.exactReference, point,
                keys.map { key -> runtime.plan.providers.single { it.exactKey == key }.exactReference }) }
        }
        return PluginActivationRecord(
            hostDomainId = hostDomainId,
            executionDomain = executionDomain,
            domainEnabledInstallations = enabled,
            attack = exactRef,
            operationSelections = operationSelections,
            extensionSelections = extensionSelections,
        )
    }

    suspend fun closeAndJoin() = withContext(NonCancellable + Dispatchers.IO) { close() }

    /** Blocking owner cleanup. UI callers use closeAndJoin(). */
    override fun close() {
        requireBackgroundAttackClose()
        val handles = synchronized(openHandles) { openHandles.toList().asReversed() }
        val failures = ArrayList<Throwable>()
        handles.forEach { closeInto(it, failures) }
        if (failures.isNotEmpty()) {
            throw PluginRuntimeCloseException("Attack runtime cleanup failed", failures)
        }
    }

    private fun discover(): List<LoadedAttack> = runtime.plan.providers
        .filter { it.metadata.extensionPointId == ATTACK_POINT }
        .map { routes ->
            require(AttackDefinition::class.java.isAssignableFrom(routes.metadata.serviceType)) {
                "Attack publication has a different API Class: ${routes.exactReference}"
            }
            val publication = routes.publication
            val declaration = staticDeclaration(publication)
            LoadedAttack(AttackRuntimeEntry(publication.declarationId, routes.exactReference,
                declaration.name.ifBlank { declaration.id }, declaration.description), routes)
        }

    private fun staticDeclaration(publication: StandardPublicationRef): org.lsposed.lsprivilege.plugin.host.distribution.StaticPluginDeclaration {
        val bundle = runtime.input.features.single { it.installation == publication.installation }.bundles
            .single { it.id == publication.bundleId }
        return (bundle.declarationState as org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available)
            .declarations.single { it.kind == publication.kind && it.id == publication.declarationId &&
                it.publication?.publicationId == publication.publicationId }
    }

    companion object {
        private const val ATTACK_POINT = "lsprivilege.attack"
    }

    private data class LoadedAttack(val entry: AttackRuntimeEntry, val routes: StandardProviderRoutes)

}

class AttackRuntimeHandle<R> internal constructor(
    val entry: AttackRuntimeEntry,
    val definition: AttackDefinition<*, R>,
    val status: StateFlow<AttackStatus>,
    private val container: org.lsposed.lsprivilege.plugin.api.Container,
    private val pluginContext: ScopedPluginContext,
    private val closeFailure: (ScopedPluginContext, String, Throwable) -> org.lsposed.lsprivilege.plugin.api.PluginFailure,
    private val onClose: (AttackRuntimeHandle<R>) -> Unit,
) : AutoCloseable {
    val manifest: org.lsposed.lsprivilege.plugin.api.PluginManifestView get() = pluginContext.manifest
    val module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity get() = entry.exactRef.module
    val domainId: String get() = pluginContext.domainId
    val outcomeState = mutableStateOf<R?>(null)
    val infrastructureFailureState = mutableStateOf<RunInfrastructureFailure?>(null)
    val inputFailureState = mutableStateOf<AttackInputException?>(null)
    val cancelledState = mutableStateOf(false)
    val outcome: R? get() = outcomeState.value
    val infrastructureFailure: RunInfrastructureFailure? get() = infrastructureFailureState.value
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val lifecycleLock = ReentrantLock()
    private val lifecycleChanged = lifecycleLock.newCondition()
    private var running = false
    private var runRequested = false
    private var executed = false
    private var closed = false
    private var closeComplete = false
    private var job: Job? = null
    private var executionJob: Job? = null
    private var requestRunOwner: ((() -> Unit) -> Unit)? = null
    private var scriptInput: (suspend () -> AttackScripts)? = null
    private val mutablePhase = MutableStateFlow(AttackPhase.Idle)
    val phase = mutablePhase.asStateFlow()
    internal val phaseState get() = phase

    internal fun bindRunOwner(owner: ((() -> Unit) -> Unit)) {
        withLifecycleLock {
            check(requestRunOwner == null && !closed && !executed && !runRequested) { "Attack run owner is already bound or active" }
            requestRunOwner = owner
        }
    }

    internal fun bindScripts(source: suspend () -> AttackScripts) = withLifecycleLock {
        check(scriptInput == null && !running && !executed) { "Attack script input is already bound or active" }
        scriptInput = source
    }

    suspend fun execute() = withContext(Dispatchers.Main.immediate) {
        val active = requireNotNull(currentCoroutineContext()[Job])
        withLifecycleLock {
            check(!closed) { "Attack handle is closed" }
            check(!executed) { "Attack definition already executed" }
            check(!running) { "Attack definition already owns a run" }
            running = true
            runRequested = false
            executed = true
            executionJob = active
            inputFailureState.value = null
            infrastructureFailureState.value = null
            mutablePhase.value = AttackPhase.Running
        }
        var captured = false
        var scripts: AttackScripts? = null
        var completedPhase = AttackPhase.Outcome
        try {
            val parameter = executionParameter(definition)
            scripts = requireNotNull(scriptInput) { "Attack script input is not bound" }.invoke()
            val invocation = parameter(scripts)
            captured = true
            outcomeState.value = container.execute(invocation)
        } catch (failure: RunInfrastructureFailure) {
            infrastructureFailureState.value = failure
            completedPhase = if (captured) AttackPhase.InfrastructureFailure else AttackPhase.Idle
        } catch (failure: AttackInputException) {
            inputFailureState.value = failure
            completedPhase = if (captured) AttackPhase.InfrastructureFailure else AttackPhase.Idle
        } catch (cancelled: CancellationException) {
            cancelledState.value = captured
            completedPhase = if (captured) AttackPhase.InfrastructureFailure else AttackPhase.Idle
            throw cancelled
        } catch (failure: Throwable) {
            infrastructureFailureState.value = RunInfrastructureFailure("Attack definition failed before Host could publish its outcome", failure)
            completedPhase = if (captured) AttackPhase.InfrastructureFailure else AttackPhase.Idle
        } finally {
            (scripts as? AutoCloseable)?.let { source ->
                runCatching(source::close).onFailure { failure ->
                    infrastructureFailureState.value = RunInfrastructureFailure("Attack script materials failed to close", failure)
                    completedPhase = AttackPhase.InfrastructureFailure
                }
            }
            withLifecycleLock {
                running = false
                if (!captured) executed = false
                mutablePhase.value = completedPhase
            }
        }
    }

    private fun <T> executionParameter(selected: AttackDefinition<T, R>): (AttackScripts) -> (suspend () -> R) {
        val param = selected.executeParam
        return { scripts -> { selected.execute(param, scripts) } }
    }

    fun requestRun() {
        val owner = withLifecycleLock { requestRunOwner }
        if (owner == null) requestRunNow() else owner(::requestRunNow)
    }

    private fun requestRunNow() {
        withLifecycleLock {
            check(!closed) { "Attack handle is closed" }
            check(!executed && !running && !runRequested) { "Attack definition already owns a run" }
            check(job == null || job?.isCompleted == true) { "Attack run is already requested" }
            runRequested = true
            mutablePhase.value = AttackPhase.Running
            job = scope.launch(start = CoroutineStart.LAZY) { execute() }.also { it.start() }
        }
    }

    @Composable
    fun name(): String = definition.name.ifBlank { entry.name }

    @Composable
    fun description(): String = definition.description.ifBlank { entry.description }

    @Composable
    fun ConfigurationContent() = definition.ConfigurationContent()

    @Composable
    fun Content() = definition.Content()

    /** Request the existing coroutine cancellation without releasing the displayed instance. */
    fun requestStop() {
        val active = withLifecycleLock { if (running || runRequested) listOfNotNull(job, executionJob) else emptyList() }
        active.forEach { it.cancel() }
    }

    suspend fun closeAndJoin() = withContext(NonCancellable + Dispatchers.IO) { close() }

    /** Blocking cancellation and cleanup. UI callers use closeAndJoin(). */
    override fun close() {
        requireBackgroundAttackClose()
        var closeOwner = false
        var active = emptyList<Job>()
        lifecycleLock.lock()
        try {
            if (closeComplete) return
            if (!closed) {
                closed = true
                active = listOfNotNull(job, executionJob).distinct()
                closeOwner = true
            }
            if (!closeOwner) {
                while (!closeComplete) lifecycleChanged.awaitUninterruptibly()
                return
            }
        } finally {
            lifecycleLock.unlock()
        }
        val failures = ArrayList<Throwable>()
        fun capture(action: () -> Unit) {
            try { action() } catch (error: Throwable) { failures += error }
        }
        try {
            active.forEach { it.cancel() }
            capture { runBlocking { active.joinAll() } }
            capture { scope.coroutineContext[Job]?.cancel() }
            pluginContext.stopAccepting()
            val attackSubject = "${entry.exactRef.extensionPointId}/${entry.exactRef.extensionId}"
            fun closeOwned(subject: String, close: () -> Unit) {
                try { close() } catch (error: Throwable) { failures += closeFailure(pluginContext, subject, error) }
            }
            (container as? AutoCloseable)?.let { closeOwned("$attackSubject/container", it::close) }
            closeOwned("$attackSubject/context", pluginContext::close)
            capture { onClose(this) }
            if (failures.isNotEmpty()) throw PluginRuntimeCloseException("Attack handle cleanup failed", failures)
        } finally {
            withLifecycleLock {
                closeComplete = true
                lifecycleChanged.signalAll()
            }
        }
    }

    private inline fun <T> withLifecycleLock(action: () -> T): T {
        lifecycleLock.lock()
        return try { action() } finally { lifecycleLock.unlock() }
    }
}
