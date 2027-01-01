package org.lsposed.lsprivilege.plugin.host

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import org.lsposed.lsprivilege.plugin.api.AttackDefinition
import org.lsposed.lsprivilege.plugin.api.AttackInputException
import org.lsposed.lsprivilege.plugin.api.AttackSession
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure
import org.lsposed.lsprivilege.plugin.api.ProviderDefinition
import org.lsposed.lsprivilege.plugin.api.ResourceProvider
import org.lsposed.lsprivilege.plugin.api.ResourceLibrary
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName
import org.lsposed.lsprivilege.plugin.ui.AttackUiProfile
import org.lsposed.lsprivilege.plugin.ui.AttackUiScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.locks.ReentrantLock

data class AttackRuntimeEntry(val id: String, val exactRef: ExactExtensionRef, val name: String = id, val description: String = "")

internal enum class AttackRuntimePhase { Idle, Running, Outcome, InfrastructureFailure }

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
        var openedSession: AttackSession<Any?>? = null
        var openedContainer: org.lsposed.lsprivilege.plugin.api.Container? = null
        try {
            @Suppress("UNCHECKED_CAST")
            val definition = runtime.contribution(exactRef, AttackDefinition::class.java) as AttackDefinition<Any?>
            @Suppress("UNCHECKED_CAST")
            val uiPoint = ExtensionPointName(
                UI_POINT, AttackUiProfile::class.java as Class<AttackUiProfile<Any?>>,
            )
            val profiles = runtime.contributions(contribution.routes.publication, uiPoint)
                .filter { (_, profile) -> profile.attackId == definition.id }
                .map { (reference, profile) ->
                    val publication = runtime.plan.providers.single { it.exactReference == reference }.publication
                    val declaration = staticDeclaration(publication)
                    AttackUiProfileEntry(reference, profile, declaration.name, declaration.description)
                }
            require(profiles.isNotEmpty()) { "Attack has no matching selected UI profile: $exactRef" }
            val session = definition.open(context).also { openedSession = it }
            val container = coordinator.attackContainer(runtime)
                .also { openedContainer = it }
            val handle = AttackRuntimeHandle(
                contribution.entry,
                definition,
                session,
                profiles,
                container,
                context,
                definition.providerPoints,
                context.resourceLibrary,
                runtime::contextForAttack,
                { point -> runtime.contributions(contribution.routes.publication, point).singleOrNull()
                    ?: error("Provider point is absent or ambiguous: ${point.name}") },
                runtime::closeFailure,
            ) { closed -> synchronized(openHandles) { openHandles.remove(closed) } }
            openedSession = null
            openedContainer = null
            return handle.also { opened -> synchronized(openHandles) { openHandles += opened } }
        } catch (error: Throwable) {
            context.stopAccepting()
            (openedSession as? AutoCloseable)?.let { closeable ->
                try {
                    closeable.close()
                } catch (cleanup: Throwable) {
                    error.addSuppressed(
                        runtime.closeFailure(context, "${exactRef.extensionPointId}/${exactRef.extensionId}/rollback-session", cleanup),
                    )
                }
            }
            (openedContainer as? AutoCloseable)?.let { closeable ->
                try {
                    closeable.close()
                } catch (cleanup: Throwable) {
                    error.addSuppressed(
                        runtime.closeFailure(context, "${exactRef.extensionPointId}/${exactRef.extensionId}/rollback-container", cleanup),
                    )
                }
            }
            try {
                context.close()
            } catch (cleanup: Throwable) {
                error.addSuppressed(
                    runtime.closeFailure(context, "${exactRef.extensionPointId}/${exactRef.extensionId}/rollback-context", cleanup),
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

    override fun close() {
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
            .single { it.id == publication.bundleId && it.sha256 == publication.bundleSha256 }
        return (bundle.declarationState as org.lsposed.lsprivilege.plugin.host.distribution.DeclarationCatalogState.Available)
            .declarations.single { it.kind == publication.kind && it.id == publication.declarationId &&
                it.publication?.publicationId == publication.publicationId }
    }

    companion object {
        private const val ATTACK_POINT = "lsprivilege.attack"
        private const val UI_POINT = "lsprivilege.attackUiProfile"
    }

    private data class LoadedAttack(val entry: AttackRuntimeEntry, val routes: StandardProviderRoutes)

}

class AttackRuntimeHandle<R> internal constructor(
    val entry: AttackRuntimeEntry,
    private val definition: AttackDefinition<R>,
    override val session: AttackSession<R>,
    profiles: List<AttackUiProfileEntry<R>>,
    private val container: org.lsposed.lsprivilege.plugin.api.Container,
    private val pluginContext: ScopedPluginContext,
    private val providerPoints: List<ExtensionPointName<ProviderDefinition<*>>>,
    private val resourceLibrary: ResourceLibrary,
    private val openProviderContext: (ExactExtensionRef) -> ScopedPluginContext,
    private val resolveProvider: (ExtensionPointName<ProviderDefinition<*>>) -> Pair<ExactExtensionRef, ProviderDefinition<*>>,
    private val closeFailure: (ScopedPluginContext, String, Throwable) -> org.lsposed.lsprivilege.plugin.api.PluginFailure,
    private val onClose: (AttackRuntimeHandle<R>) -> Unit,
) : AttackUiScope<R>, AutoCloseable {
    val manifest: org.lsposed.lsprivilege.plugin.api.PluginManifestView get() = pluginContext.manifest
    val module: org.lsposed.lsprivilege.plugin.api.ModuleIdentity get() = pluginContext.module
    val domainId: String get() = pluginContext.domainId
    val uiProfiles: List<AttackUiProfileEntry<R>> = profiles.toList().also { available ->
        require(available.isNotEmpty()) { "Attack handle requires at least one selected UI profile" }
        require(available.map { it.exactRef }.distinct().size == available.size) {
            "Attack handle contains duplicate UI profile references"
        }
    }
    private val selectedProfileRef = mutableStateOf(uiProfiles.singleOrNull()?.exactRef)
    val selectedProfileState: State<ExactExtensionRef?> get() = selectedProfileRef
    val selectedProfile: AttackUiProfileEntry<R>? get() = selectedProfileRef.value?.let { ref ->
        uiProfiles.singleOrNull { it.exactRef == ref }
    }
    /** Compatibility accessor for existing callers when the selection is unambiguous. */
    val profile: AttackUiProfile<R> get() = requireNotNull(selectedProfile) {
        "select an Attack UI profile before accessing it"
    }.profile
    override val outcomeState = mutableStateOf<R?>(null)
    override val infrastructureFailureState = mutableStateOf<RunInfrastructureFailure?>(null)
    override val inputFailureState = mutableStateOf<AttackInputException?>(null)
    override val outcome: R? get() = outcomeState.value
    override val infrastructureFailure: RunInfrastructureFailure? get() = infrastructureFailureState.value
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val providerScope = CoroutineScope(SupervisorJob())
    private val staticPresentation = AttackRuntimePresentation(entry, uiProfiles)
    private val mutablePresentation = MutableStateFlow(staticPresentation)
    internal val presentation = mutablePresentation.asStateFlow()

    init {
        scope.launch {
            pluginContext.localization.locale.collectLatest { locale ->
                mutablePresentation.value = staticPresentation
                val localized = withContext(Dispatchers.IO) {
                    fun text(fallback: String, read: () -> String): String = try {
                        read().ifBlank { fallback }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        pluginContext.logger("backend.presentation").warn("Backend display text failed for {}", entry.exactRef, failure)
                        fallback
                    } catch (failure: LinkageError) {
                        pluginContext.logger("backend.presentation").warn("Backend display text is unavailable for {}", entry.exactRef, failure)
                        fallback
                    }
                    AttackRuntimePresentation(
                        entry.copy(name = text(entry.name) { definition.name },
                            description = text(entry.description) { definition.description }),
                        uiProfiles.map { item -> item.copy(
                            name = text(item.name) { item.profile.name },
                            description = text(item.description) { item.profile.description },
                        ) },
                    )
                }
                currentCoroutineContext().ensureActive()
                if (pluginContext.localization.locale.value == locale) mutablePresentation.value = localized
            }
        }
    }

    private val lifecycleLock = ReentrantLock()
    private val lifecycleChanged = lifecycleLock.newCondition()
    private var running = false
    private var runRequested = false
    private var executed = false
    private var closed = false
    private var closeComplete = false
    private var job: Job? = null
    private var requestRunOwner: ((() -> Unit) -> Unit)? = null
    private val phase = MutableStateFlow(AttackRuntimePhase.Idle)
    internal val phaseState = phase.asStateFlow()
    private val providerLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val openedProviders = mutableMapOf<String, OpenedProvider>()
    private val providerPreparations = LinkedHashSet<Deferred<Unit>>()

    fun selectProfile(exactRef: ExactExtensionRef) {
        withLifecycleLock {
            check(!closed) { "Attack session is closed" }
            check(!running && !runRequested) { "Attack UI profile cannot change while a run is active" }
            require(uiProfiles.any { it.exactRef == exactRef }) {
                "UI profile is not selected for this Attack: $exactRef"
            }
            selectedProfileRef.value = exactRef
        }
    }

    internal fun bindRunOwner(owner: ((() -> Unit) -> Unit)) {
        withLifecycleLock {
            check(requestRunOwner == null && !closed && !executed && !runRequested) { "Attack run owner is already bound or active" }
            requestRunOwner = owner
        }
    }

    suspend fun execute() {
        withLifecycleLock {
            check(!closed) { "Attack session is closed" }
            check(providerPreparations.isEmpty()) { "provider preparation is still active" }
            check(selectedProfileRef.value != null) { "select an Attack UI profile before running" }
            check(!executed) { "Attack session already executed" }
            check(!running) { "Attack session already owns a run" }
            running = true
            runRequested = false
            executed = true
            phase.value = AttackRuntimePhase.Running
        }
        var completedPhase = AttackRuntimePhase.Outcome
        try {
            val result = session.execute(container)
            session.onResult(result)
            outcomeState.value = result
        } catch (failure: RunInfrastructureFailure) {
            infrastructureFailureState.value = failure
            completedPhase = AttackRuntimePhase.InfrastructureFailure
        } catch (failure: AttackInputException) {
            inputFailureState.value = failure
            completedPhase = AttackRuntimePhase.InfrastructureFailure
        } catch (cancelled: CancellationException) {
            completedPhase = AttackRuntimePhase.InfrastructureFailure
            throw cancelled
        } catch (failure: Throwable) {
            infrastructureFailureState.value = RunInfrastructureFailure(
                "Attack session failed before Host could publish its outcome",
                failure,
            )
            completedPhase = AttackRuntimePhase.InfrastructureFailure
        } finally {
            withLifecycleLock {
                running = false
                phase.value = completedPhase
            }
        }
    }

    override fun requestRun() {
        val owner = withLifecycleLock { requestRunOwner }
        if (owner == null) requestRunNow() else owner(::requestRunNow)
    }

    private fun requestRunNow() {
        withLifecycleLock {
            check(!closed) { "Attack session is closed" }
            check(providerPreparations.isEmpty()) { "provider preparation is still active" }
            check(selectedProfileRef.value != null) { "select an Attack UI profile before running" }
            check(!executed && !running && !runRequested) { "Attack session already owns a run" }
            check(job == null || job?.isCompleted == true) { "Attack run is already requested" }
            runRequested = true
            phase.value = AttackRuntimePhase.Running
            job = scope.launch(start = CoroutineStart.LAZY) { execute() }.also { it.start() }
        }
    }

    override suspend fun prepareProvider(pointId: String) {
        val callerContext = currentCoroutineContext().minusKey(Job)
        val preparationParent = requireNotNull(providerScope.coroutineContext[Job])
        val preparation = CoroutineScope(callerContext + preparationParent).async(start = CoroutineStart.LAZY) {
            prepareProviderNow(pointId)
        }
        try {
            withLifecycleLock {
                check(!closed && !running && !runRequested) { "provider preparation requires an idle Attack" }
                providerPreparations += preparation
            }
        } catch (failure: Throwable) {
            preparation.cancel()
            throw failure
        }
        preparation.invokeOnCompletion {
            withLifecycleLock {
                providerPreparations.remove(preparation)
                lifecycleChanged.signalAll()
            }
        }
        preparation.start()
        try {
            preparation.await()
        } catch (cancelled: CancellationException) {
            preparation.cancel(cancelled)
            throw cancelled
        }
    }

    private suspend fun prepareProviderNow(pointId: String) {
        val lock = providerLocks.computeIfAbsent(pointId) { Mutex() }
        lock.withLock {
            withLifecycleLock {
                check(!closed && !running) { "provider preparation requires an idle Attack" }
            }
            val point = providerPoints.singleOrNull { it.name == pointId }
                ?: throw IllegalStateException("provider point is not active: $pointId")
            val opened = withLifecycleLock { openedProviders[pointId] } ?: run {
                val (reference, definition) = resolveProvider(point)
                val providerContext = openProviderContext(reference)
                val created = try {
                    OpenedProvider(
                        reference,
                        definition.resourceType,
                        definition.open(providerContext),
                        providerContext,
                    )
                } catch (error: Throwable) {
                    try {
                        providerContext.close()
                    } catch (cleanup: Throwable) {
                        error.addSuppressed(
                            closeFailure(providerContext, "$pointId/rollback-open-context", cleanup),
                        )
                    }
                    throw error
                }
                try {
                    withLifecycleLock {
                        check(!closed && !running) { "provider preparation requires an idle Attack" }
                        check(openedProviders.putIfAbsent(pointId, created) == null) {
                            "provider point was opened concurrently: $pointId"
                        }
                        created
                    }
                } catch (error: Throwable) {
                    created.context.stopAccepting()
                    (created.provider as? AutoCloseable)?.let { closeable ->
                        try {
                            closeable.close()
                        } catch (cleanup: Throwable) {
                            error.addSuppressed(
                                closeFailure(created.context, "$pointId/rollback-provider", cleanup),
                            )
                        }
                    }
                    try {
                        created.context.close()
                    } catch (cleanup: Throwable) {
                        error.addSuppressed(
                            closeFailure(created.context, "$pointId/rollback-context", cleanup),
                        )
                    }
                    throw error
                }
            }
            val publisher = PendingResourcePublisher<Any>()
            @Suppress("UNCHECKED_CAST")
            (opened.provider as ResourceProvider<Any>).prepare(publisher)
            withLifecycleLock {
                check(!closed && !running && !runRequested) { "Attack closed or started during provider preparation" }
            }
            val value = requireNotNull(publisher.value) { "provider completed without publishing a resource" }
            val providerRef = opened.reference
            val ref = commitErased(resourceLibrary, opened.resourceType, value, providerRef)
            withLifecycleLock {
                check(!closed && !running && !runRequested) { "Attack closed or started during provider publication" }
                session.onResourceSelected(ref)
            }
        }
    }

    @Composable
    fun Preparation() = profile.Preparation(this)

    @Composable
    fun Runtime() = profile.Runtime(this)

    override fun close() {
        var closeOwner = false
        var active: Job? = null
        var providersToCancel: List<Deferred<Unit>> = emptyList()
        var providersToClose: List<Pair<String, OpenedProvider>> = emptyList()
        lifecycleLock.lock()
        try {
            if (closeComplete) return
            if (!closed) {
                closed = true
                providersToClose = openedProviders.entries.map { it.key to it.value }.asReversed()
                openedProviders.clear()
                active = job
                providersToCancel = providerPreparations.toList()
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
            try {
                action()
            } catch (error: Throwable) {
                failures += error
            }
        }
        try {
            providersToCancel.forEach { deferred -> capture { deferred.cancel() } }
            capture { runBlocking { providersToCancel.joinAll() } }
            capture {
                lifecycleLock.lock()
                try {
                    while (providerPreparations.isNotEmpty()) lifecycleChanged.awaitUninterruptibly()
                } finally {
                    lifecycleLock.unlock()
                }
            }
            capture { providerScope.coroutineContext[Job]?.cancel() }
            capture { runBlocking { active?.cancelAndJoin() } }
            capture { scope.coroutineContext[Job]?.cancel() }
            fun closeOwned(context: ScopedPluginContext, subject: String, close: () -> Unit) {
                try {
                    close()
                } catch (error: Throwable) {
                    failures += closeFailure(context, subject, error)
                }
            }
            providersToClose.forEach { (pointId, opened) ->
                opened.context.stopAccepting()
                (opened.provider as? AutoCloseable)?.let { provider ->
                    closeOwned(opened.context, "provider/$pointId/instance", provider::close)
                }
                closeOwned(opened.context, "provider/$pointId/context", opened.context::close)
            }
            pluginContext.stopAccepting()
            val attackSubject = "${entry.exactRef.extensionPointId}/${entry.exactRef.extensionId}"
            (session as? AutoCloseable)?.let { closeOwned(pluginContext, "$attackSubject/session", it::close) }
            (container as? AutoCloseable)?.let { closeOwned(pluginContext, "$attackSubject/container", it::close) }
            closeOwned(pluginContext, "$attackSubject/context", pluginContext::close)
            capture { onClose(this) }
            if (failures.isNotEmpty()) {
                throw PluginRuntimeCloseException("Attack session cleanup failed", failures)
            }
        } finally {
            withLifecycleLock {
                closeComplete = true
                lifecycleChanged.signalAll()
            }
        }
    }

    private inline fun <T> withLifecycleLock(action: () -> T): T {
        lifecycleLock.lock()
        return try {
            action()
        } finally {
            lifecycleLock.unlock()
        }
    }

}

private data class OpenedProvider(
    val reference: ExactExtensionRef,
    val resourceType: org.lsposed.lsprivilege.plugin.api.ResourceType<*>,
    val provider: ResourceProvider<*>,
    val context: ScopedPluginContext,
)

data class AttackUiProfileEntry<R>(
    val exactRef: ExactExtensionRef,
    val profile: AttackUiProfile<R>,
    val name: String = "",
    val description: String = "",
)

/** One locale snapshot for the backend and its already constructed UI configurations. */
internal data class AttackRuntimePresentation(
    val backend: AttackRuntimeEntry,
    val profiles: List<AttackUiProfileEntry<*>>,
)

private class PendingResourcePublisher<T : Any> : org.lsposed.lsprivilege.plugin.api.ResourceProviderScope<T> {
    var value: T? = null
        private set
    override fun publish(value: T) {
        check(this.value == null) { "provider published more than one resource" }
        this.value = value
    }
}

@Suppress("UNCHECKED_CAST")
private suspend fun commitErased(
    library: ResourceLibrary,
    type: org.lsposed.lsprivilege.plugin.api.ResourceType<*>,
    value: Any,
    provider: ExactExtensionRef,
): ResourceRef<*> = when (
    val result = (library as? HostManagedResourceLibrary
        ?: error("Provider ResourceLibrary is not Host-owned")).createFromHost(
        type as org.lsposed.lsprivilege.plugin.api.ResourceType<Any>,
        value,
        type.defaultContract,
        org.lsposed.lsprivilege.plugin.api.ResourceOrigin.Provider(provider),
        "application/octet-stream",
        org.lsposed.lsprivilege.plugin.api.ResourceDisplayMetadata(),
    )
) {
    is org.lsposed.lsprivilege.plugin.api.ResourceMutationResult.Committed -> result.record.ref
    is org.lsposed.lsprivilege.plugin.api.ResourceMutationResult.Conflict ->
        error("Provider resource commit conflicted at revision ${result.currentRevision}")
    is org.lsposed.lsprivilege.plugin.api.ResourceMutationResult.Missing ->
        error("Provider resource commit dependency is missing: ${result.resourceId}")
    is org.lsposed.lsprivilege.plugin.api.ResourceMutationResult.UnsupportedContract ->
        error("Provider resource contract is unsupported: ${result.contract}")
    is org.lsposed.lsprivilege.plugin.api.ResourceMutationResult.DecodeFailed ->
        error("Provider resource commit decode failed: ${result.code}")
    is org.lsposed.lsprivilege.plugin.api.ResourceMutationResult.ValidationFailed ->
        error("Provider resource commit validation failed: ${result.code}")
}
