package org.lsposed.lsprivilege.plugin.host

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import org.lsposed.lsprivilege.plugin.api.AttackDefinition
import org.lsposed.lsprivilege.plugin.api.AttackInputException
import org.lsposed.lsprivilege.plugin.api.AttackSession
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.PackageExtensionRef as ExactExtensionRef
import org.lsposed.lsprivilege.plugin.api.OperationOutcome
import org.lsposed.lsprivilege.plugin.api.RunInfrastructureFailure
import org.lsposed.lsprivilege.plugin.api.ProviderDefinition
import org.lsposed.lsprivilege.plugin.api.ResourceProvider
import org.lsposed.lsprivilege.plugin.api.ResourceLibrary
import org.lsposed.lsprivilege.plugin.api.ResourceRef
import org.lsposed.lsprivilege.plugin.api.ExtensionPointName
import org.lsposed.lsprivilege.plugin.core.OperationSurfaceBeanModel
import org.lsposed.lsprivilege.plugin.core.ExtensionPointCardinalityModel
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
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.locks.ReentrantLock

internal data class AttackRuntimeEntry(val id: String, val exactRef: ExactExtensionRef)

/** Discovers and owns Attack contributions from the already loaded package set. */
internal class AttackRuntimeHost internal constructor(
    private val runtime: PluginRuntimeSet,
    private val dataRuntime: PluginDataRuntime,
    private val coordinator: PluginRunCoordinator,
    private val hostDomainId: String,
    private val executionDomain: ExecutionDomain,
    private val bindings: OperationBindingPlan,
) : AutoCloseable {
    private val discovered = discover()
    private val openHandles = LinkedHashSet<AttackRuntimeHandle<*, *>>()

    fun entries(): List<AttackRuntimeEntry> = discovered.map { it.entry }

    fun open(exactRef: ExactExtensionRef): AttackRuntimeHandle<*, *> {
        val contribution = discovered.singleOrNull { it.entry.exactRef == exactRef }
            ?: error("Attack contribution is not active: $exactRef")
        val activationDomain = OperationActivationDomain(contribution.entry.exactRef, hostDomainId)
        val caller = contribution.operationCaller
        val activation = OperationActivationScope(
            caller,
            activationDomain,
            runtime.operations.contracts,
            dataRuntime.operationRoute(caller, activationDomain, executionDomain),
            bindings,
        )
        dataRuntime.activate(activation)
        val context = runtime.contextForAttack(contribution.module, activation)
        var openedSession: AttackSession<Any, Any>? = null
        var openedContainer: org.lsposed.lsprivilege.plugin.api.Container? = null
        try {
            @Suppress("UNCHECKED_CAST")
            val attackPoint = ExtensionPointName(
                ATTACK_POINT,
                AttackDefinition::class.java as Class<AttackDefinition<Any, Any>>,
            )
            val definition = context.extensions.extensions(attackPoint).singleOrNull { it.id == contribution.entry.id }
                ?: error("exact Attack contribution is not active in this domain: $exactRef")
            require(
                definition.operation.contractId == contribution.operationContractId &&
                    definition.operation.dispatchKey in contribution.operationDispatchKeys,
            ) { "Attack operation reference is not declared by its manifest operation surface" }
            @Suppress("UNCHECKED_CAST")
            val uiPoint = ExtensionPointName(
                contribution.uiPointId,
                AttackUiProfile::class.java as Class<AttackUiProfile<Any, Any>>,
            )
            val selectedProfiles = bindings.selectedExtensions(caller, contribution.uiPointId)
                ?: error("Attack UI profiles must be selected by the activation record: $exactRef")
            require(selectedProfiles.isNotEmpty()) { "Attack activation has no selected UI profile: $exactRef" }
            val loadedProfiles = context.extensions.extensions(uiPoint)
            require(loadedProfiles.size == selectedProfiles.size) {
                "selected Attack UI profile count differs from activation bindings: $exactRef"
            }
            val profiles = selectedProfiles.zip(loadedProfiles).map { (profileRef, profile) ->
                require(profile.attackId == contribution.entry.id) {
                    "Attack UI profile ${profileRef.extensionId} declares attackId=${profile.attackId}, expected ${contribution.entry.id}"
                }
                AttackUiProfileEntry(profileRef, profile)
            }
            val session = definition.open(context).also { openedSession = it }
            val container = coordinator.attackContainer(caller, activationDomain, executionDomain, bindings)
                .also { openedContainer = it }
            val handle = AttackRuntimeHandle(
                contribution.entry,
                session,
                profiles,
                container,
                context,
                definition.providerPoints,
                context.resourceLibrary,
                runtime.extensions::openSiblingContext,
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
        val attack = discovered.singleOrNull { it.entry.exactRef == exactRef }
            ?: error("selected Attack is not active: $exactRef")
        val enabled = runtime.pluginSet.plugins.mapTo(linkedSetOf()) { it.installed.identity }
        val operationSelection = OperationBindingSelection(
            caller = attack.operationCaller,
            contractId = attack.operationContractId,
            implementation = attack.operationCaller,
        )
        val attackAndUi = extensionSelectionsForAttack(
            attack,
            enabled,
            hostDomainId,
            executionDomain,
        )
        val bindings = OperationBindingPlan(
            selections = listOf(operationSelection),
            domainEnabledInstallations = enabled,
            extensionSelections = attackAndUi,
        )
        return PluginActivationRecord(
            hostDomainId = hostDomainId,
            executionDomain = executionDomain,
            domainEnabledInstallations = enabled,
            attack = exactRef,
            operationSelections = bindings.selections,
            extensionSelections = bindings.extensionSelections,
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

    private fun discover(): List<LoadedAttack> = runtime.modules.loaders.entries.flatMap { (module, loader) ->
        if (module.plugin !in bindings.domainEnabledInstallations) return@flatMap emptyList()
        val loadedModule = runtime.pluginSet.moduleOrder.single { it.runtimeId() == module }
        val attackPointModel = loadedModule.module.extensionPoints.singleOrNull { it.id == ATTACK_POINT }
            ?: return@flatMap emptyList()
        require(attackPointModel.interfaceClass == AttackDefinition::class.java.name) {
            "Attack point must declare the API AttackDefinition interface"
        }
        loadedModule.module.extensions.filter { it.point == ATTACK_POINT }.map { extension ->
            requireNotNull(extension.implementationClass) { "Attack contribution requires an implementation class" }
            val attackClass = loader.loadClass(extension.implementationClass)
            require(AttackDefinition::class.java.isAssignableFrom(attackClass)) {
                "Attack contribution class does not implement AttackDefinition"
            }
            val operationContractId = extension.properties["operationContractId"]?.jsonPrimitive?.content
                ?: error("Attack manifest contribution has no operationContractId")
            val declaredSurface = loadedModule.plugin.admitted.operationSurfaces.singleOrNull {
                it.contractId == operationContractId
            } ?: error("Attack manifest operation contract $operationContractId has no admitted manifest surface")
            val operation = runtime.operations.contracts.singleOrNull {
                it.contractId == operationContractId && loader.loadClass(it.contractClass.name) === it.contractClass
            } ?: error(
                "Attack manifest operation contract $operationContractId is not owned by $module; " +
                    "available=${runtime.operations.contracts.map { it.contractId to it.contractClass.name }}",
            )
            val uiPoints = loadedModule.module.extensionPoints.filter {
                it.interfaceClass == AttackUiProfile::class.java.name
            }
            require(uiPoints.size == 1) {
                "Attack module must declare exactly one AttackUiProfile extension point: $module"
            }
            val operationCaller = runtime.extensions.coreContributions("lsprivilege.operationSurface")
                .singleOrNull { contribution ->
                    contribution.owner.runtimeId() == module &&
                        (contribution.properties as? OperationSurfaceBeanModel)?.contractId == operation.contractId
                }?.exactRef() ?: error(
                    "Attack root has no exact generated operation contribution; operation surfaces=" +
                        runtime.extensions.coreContributions("lsprivilege.operationSurface").map {
                            it.owner.runtimeId() to it.properties
                        },
                )
            val root = ExactExtensionRef(
                module.plugin.toPackageReferenceIdentity(),
                module.moduleId,
                ATTACK_POINT,
                extension.id,
            )
            LoadedAttack(
                AttackRuntimeEntry(extension.id, root),
                module,
                operationCaller,
                operationContractId,
                declaredSurface.operations.mapTo(linkedSetOf()) { it.dispatchKey },
                uiPoints.single().id,
            )
        }
    }

    private fun extensionSelectionsForAttack(
        attack: LoadedAttack,
        enabled: Set<PluginPackageIdentity>,
        hostDomainId: String,
        executionDomain: ExecutionDomain,
    ): List<ExtensionBindingSelection> {
        val caller = attack.operationCaller
        val attackRef = attack.entry.exactRef
        val selected = mutableListOf(
            ExtensionBindingSelection(caller, ATTACK_POINT, listOf(attackRef)),
        )

        val operationSelection = OperationBindingSelection(caller, attack.operationContractId, caller)
        val discoveryPlan = OperationBindingPlan(
            selections = listOf(operationSelection),
            domainEnabledInstallations = enabled,
            extensionSelections = selected,
        )
        // Discovery constructs profiles to read attackId; use a distinct scope because
        // extension instances capture their activation context and the final binding differs.
        val discoveryDomain = OperationActivationDomain(
            attack.entry.exactRef,
            "ui-profile-discovery-${java.util.UUID.randomUUID()}",
        )
        val discoveryActivation = OperationActivationScope(
            caller = caller,
            domain = discoveryDomain,
            contracts = runtime.operations.contracts,
            route = dataRuntime.operationRoute(caller, discoveryDomain, executionDomain),
            bindingPlan = discoveryPlan,
        )
        @Suppress("UNCHECKED_CAST")
        val uiPoint = ExtensionPointName(
            attack.uiPointId,
            AttackUiProfile::class.java as Class<AttackUiProfile<Any, Any>>,
        )
        val uiMatches = runtime.extensions.resolveWithRefs(attack.module, discoveryActivation, uiPoint)
            .filter { (_, profile) -> profile.attackId == attack.entry.id }
            .map { (ref, _) -> ref }
        require(uiMatches.isNotEmpty()) {
            "first-install Attack binding has no UI profile declaring attackId=${attack.entry.id}"
        }
        selected += ExtensionBindingSelection(caller, attack.uiPointId, uiMatches)

        val attackModule = runtime.pluginSet.moduleOrder.single { it.runtimeId() == attack.module }
        attackModule.module.extensionPoints
            .filter { it.cardinality == ExtensionPointCardinalityModel.ONE }
            .forEach { point ->
                val matches = runtime.pluginSet.moduleOrder.flatMap { loaded ->
                    loaded.module.extensions.filter { it.point == point.id }.map { extension ->
                        ExactExtensionRef(
                            loaded.plugin.toPackageReferenceIdentity(), loaded.module.id, point.id, extension.id,
                        )
                    }
                }
                if (matches.isNotEmpty()) {
                    require(matches.size == 1) {
                        "first-install Attack binding is ambiguous for SINGLE point ${point.id}"
                    }
                    selected += ExtensionBindingSelection(caller, point.id, matches)
                }
            }
        return selected
    }

    companion object {
        private const val ATTACK_POINT = "lsprivilege.attack"
    }

    private data class LoadedAttack(
        val entry: AttackRuntimeEntry,
        val module: RuntimeModuleId,
        val operationCaller: ExactExtensionRef,
        val operationContractId: String,
        val operationDispatchKeys: Set<String>,
        val uiPointId: String,
    )
}

internal class AttackRuntimeHandle<Q : Any, R : Any> internal constructor(
    val entry: AttackRuntimeEntry,
    override val session: AttackSession<Q, R>,
    profiles: List<AttackUiProfileEntry<Q, R>>,
    private val container: org.lsposed.lsprivilege.plugin.api.Container,
    private val pluginContext: ExecutionContext,
    private val providerPoints: List<ExtensionPointName<ProviderDefinition<*>>>,
    private val resourceLibrary: ResourceLibrary,
    private val openProviderContext: (Any) -> ExecutionContext,
    private val closeFailure: (ExecutionContext, String, Throwable) -> org.lsposed.lsprivilege.plugin.api.PluginFailure,
    private val onClose: (AttackRuntimeHandle<Q, R>) -> Unit,
) : AttackUiScope<Q, R>, AutoCloseable {
    val uiProfiles: List<AttackUiProfileEntry<Q, R>> = profiles.toList().also { available ->
        require(available.isNotEmpty()) { "Attack handle requires at least one selected UI profile" }
        require(available.map { it.exactRef }.distinct().size == available.size) {
            "Attack handle contains duplicate UI profile references"
        }
    }
    private val selectedProfileRef = mutableStateOf(uiProfiles.singleOrNull()?.exactRef)
    val selectedProfileState: State<ExactExtensionRef?> get() = selectedProfileRef
    val selectedProfile: AttackUiProfileEntry<Q, R>? get() = selectedProfileRef.value?.let { ref ->
        uiProfiles.singleOrNull { it.exactRef == ref }
    }
    /** Compatibility accessor for existing callers when the selection is unambiguous. */
    val profile: AttackUiProfile<Q, R> get() = requireNotNull(selectedProfile) {
        "select an Attack UI profile before accessing it"
    }.profile
    override val outcomeState = mutableStateOf<OperationOutcome<R>?>(null)
    override val infrastructureFailureState = mutableStateOf<RunInfrastructureFailure?>(null)
    override val inputFailureState = mutableStateOf<AttackInputException?>(null)
    override val outcome: OperationOutcome<R>? get() = outcomeState.value
    override val infrastructureFailure: RunInfrastructureFailure? get() = infrastructureFailureState.value
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val providerScope = CoroutineScope(SupervisorJob())
    private val lifecycleLock = ReentrantLock()
    private val lifecycleChanged = lifecycleLock.newCondition()
    private var running = false
    private var executed = false
    private var closed = false
    private var closeComplete = false
    private var job: Job? = null
    private val providerLocks = java.util.concurrent.ConcurrentHashMap<String, Mutex>()
    private val openedProviders = mutableMapOf<String, OpenedProvider>()
    private val providerPreparations = LinkedHashSet<Deferred<Unit>>()

    fun selectProfile(exactRef: ExactExtensionRef) {
        withLifecycleLock {
            check(!closed) { "Attack session is closed" }
            check(!running) { "Attack UI profile cannot change while a run is active" }
            require(uiProfiles.any { it.exactRef == exactRef }) {
                "UI profile is not selected for this Attack: $exactRef"
            }
            selectedProfileRef.value = exactRef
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
            executed = true
        }
        try {
            val result = session.execute(container)
            session.onResult(result)
            outcomeState.value = result
        } catch (failure: RunInfrastructureFailure) {
            infrastructureFailureState.value = failure
        } catch (failure: AttackInputException) {
            inputFailureState.value = failure
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            infrastructureFailureState.value = RunInfrastructureFailure(
                "Attack session failed before Host could publish its outcome",
                failure,
            )
        } finally {
            withLifecycleLock { running = false }
        }
    }

    override fun requestRun() {
        withLifecycleLock {
            check(!closed) { "Attack session is closed" }
            check(providerPreparations.isEmpty()) { "provider preparation is still active" }
            check(selectedProfileRef.value != null) { "select an Attack UI profile before running" }
            check(job == null || job?.isCompleted == true) { "Attack run is already requested" }
            job = scope.launch { execute() }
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
                check(!closed && !running) { "provider preparation requires an idle Attack" }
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
            val definition = pluginContext.extensions.extensions(point).singleOrNull()
                ?: throw IllegalStateException("provider point is not active or is ambiguous: $pointId")
            val opened = withLifecycleLock { openedProviders[pointId] } ?: run {
                val providerContext = openProviderContext(definition)
                val created = try {
                    OpenedProvider(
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
                check(!closed && !running) { "Attack closed or started during provider preparation" }
            }
            val value = requireNotNull(publisher.value) { "provider completed without publishing a resource" }
            val ref = commitErased(resourceLibrary, opened.resourceType, value)
            withLifecycleLock {
                check(!closed && !running) { "Attack closed or started during provider publication" }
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
            fun closeOwned(context: ExecutionContext, subject: String, close: () -> Unit) {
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
    val resourceType: org.lsposed.lsprivilege.plugin.api.ResourceType<*>,
    val provider: ResourceProvider<*>,
    val context: ExecutionContext,
)

internal data class AttackUiProfileEntry<Q : Any, R : Any>(
    val exactRef: ExactExtensionRef,
    val profile: AttackUiProfile<Q, R>,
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
private suspend fun commitErased(library: ResourceLibrary, type: org.lsposed.lsprivilege.plugin.api.ResourceType<*>, value: Any): ResourceRef<*> =
    library.commit(type as org.lsposed.lsprivilege.plugin.api.ResourceType<Any>, value).ref
