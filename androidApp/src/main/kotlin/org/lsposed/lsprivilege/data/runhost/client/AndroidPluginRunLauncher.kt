package org.lsposed.lsprivilege.data.runhost.client

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import org.lsposed.lsprivilege.logging.runtime.Log4jRuntime
import org.lsposed.lsprivilege.data.logging.AndroidLogProducts
import org.lsposed.lsprivilege.data.logging.RunLoggingSession
import org.lsposed.lsprivilege.core.log.RunLoggingRequest
import org.lsposed.lsprivilege.core.log.RunIdentity
import org.lsposed.lsprivilege.domain.run.RunSessionState
import org.lsposed.lsprivilege.domain.settings.OperationalPreferences
import org.lsposed.lsprivilege.core.runhost.RunHostCode
import org.lsposed.lsprivilege.core.runhost.RunHostIdentity
import org.lsposed.lsprivilege.logging.rpc.PluginRunRemoteCommand
import org.lsposed.lsprivilege.logging.rpc.PluginRunRemoteEvent
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.host.PluginRunHandle
import org.lsposed.lsprivilege.plugin.host.PluginRunLauncher
import org.lsposed.lsprivilege.plugin.host.PluginRunTerminal
import org.lsposed.lsprivilege.plugin.host.PreparedPluginRun
import org.lsposed.lsprivilege.plugin.host.FrozenRunSnapshot
import org.lsposed.lsprivilege.run.IRunHost
import org.lsposed.lsprivilege.run.RunExecutionInputParcel
import org.lsposed.lsprivilege.run.RunExecutionPreparation
import org.lsposed.lsprivilege.runhost.appuid.AppUidRunHostService
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.Flow
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.NonCancellable

/** App UID execution and logging share the same transport owner. */
internal interface AppUidRunSessionOwner : RunHostLoggingOwner {
    val failureCause: Throwable?
    fun execute(run: PreparedPluginRun, commands: Flow<PluginRunRemoteCommand>): Flow<PluginRunRemoteEvent>
}

internal fun interface AppUidRunSessionOwnerFactory {
    fun create(
        host: IRunHost,
        identity: RunHostIdentity,
        scope: CoroutineScope,
        onIncomplete: (String) -> Unit,
    ): AppUidRunSessionOwner
}

internal data class BoundAppUidRunHost(val host: IRunHost, val unbind: () -> Unit)

internal fun interface AppUidRunHostBinding {
    suspend fun bind(): BoundAppUidRunHost
}

internal data class QuarantinedRunOwner(
    val binder: IBinder,
    val services: AutoCloseable?,
)

/** Host-owned Android launcher; both execution domains use the same run and transport owner. */
class AndroidPluginRunLauncher internal constructor(
    context: Context,
    private val hostBinding: AppUidRunHostBinding,
    private val sessionOwnerFactory: AppUidRunSessionOwnerFactory,
    private val loggingPreferences: suspend () -> OperationalPreferences = { OperationalPreferences() },
    private val shellHostBinding: AppUidRunHostBinding? = null,
) : PluginRunLauncher, AutoCloseable {
    constructor(context: Context, loggingPreferences: suspend () -> OperationalPreferences = { OperationalPreferences() }) : this(
        context,
        AppUidRunHostBinding { bindAndroidRunHost(context.applicationContext) },
        AppUidRunSessionOwnerFactory { host, identity, scope, onIncomplete ->
            RunHostLoggingClientOwner(host, identity, scope, onIncomplete)
        },
        loggingPreferences,
        AppUidRunHostBinding { bindAndroidRunHost(context.applicationContext, ExecutionDomain.SHIZUKU_SHELL) },
    )

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val singleRun = Mutex()
    private val closed = AtomicBoolean(false)
    private val quarantinedBinder = AtomicReference<QuarantinedRunOwner?>(null)

    override fun start(snapshot: FrozenRunSnapshot): PluginRunHandle {
        check(!closed.get()) { "Android plugin run launcher is closed" }
        val binding = when (snapshot.executionDomain) {
            ExecutionDomain.APP_UID -> hostBinding
            ExecutionDomain.SHIZUKU_SHELL -> requireNotNull(shellHostBinding) { "Shizuku binding is unavailable" }
        }
        val prepared = snapshot.prepareForPhysicalRun()
        return AppUidPluginRunHandle(
            appContext,
            scope,
            singleRun,
            quarantinedBinder,
            binding,
            sessionOwnerFactory,
            prepared,
            loggingPreferences = loggingPreferences,
            executionDomain = snapshot.executionDomain,
        )
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) scope.coroutineContext[Job]?.cancel()
    }
}

internal suspend fun bindAndroidRunHost(
    context: Context,
    domain: ExecutionDomain = ExecutionDomain.APP_UID,
): BoundAppUidRunHost =
    kotlinx.coroutines.suspendCancellableCoroutine { continuation ->
        val shellArgs = if (domain == ExecutionDomain.SHIZUKU_SHELL) {
            check(rikka.shizuku.Shizuku.pingBinder()) { "Shizuku is not running" }
            check(rikka.shizuku.Shizuku.checkSelfPermission() == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                "Shizuku permission is not granted"
            }
            check(rikka.shizuku.Shizuku.getUid() == 2000) { "SHIZUKU_SHELL requires shell UID 2000" }
            rikka.shizuku.Shizuku.UserServiceArgs(ComponentName(context,
                org.lsposed.lsprivilege.runhost.shizukushell.ShizukuShellRunHostService::class.java))
                .daemon(false).processNameSuffix("runhost-shell").tag(java.util.UUID.randomUUID().toString())
        } else null
        val boundOnce = AtomicBoolean(false)
        val unbound = AtomicBoolean(false)
        lateinit var serviceConnection: ServiceConnection
        fun unbindOnce() {
            if (boundOnce.get() && unbound.compareAndSet(false, true)) {
                runCatching {
                    if (shellArgs == null) context.unbindService(serviceConnection)
                    else rikka.shizuku.Shizuku.unbindUserService(shellArgs, serviceConnection, true)
                }
            }
        }
        fun fail(cause: Throwable) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(cause))
            unbindOnce()
        }
        serviceConnection = object : ServiceConnection {
            override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
                boundOnce.set(true)
                val host = service?.let(IRunHost.Stub::asInterface)
                if (host == null) {
                    fail(IllegalStateException("RunHost returned no binder"))
                    return
                }
                if (continuation.isActive) {
                    continuation.resumeWith(Result.success(BoundAppUidRunHost(host, ::unbindOnce)))
                } else {
                    unbindOnce()
                }
            }

            override fun onServiceDisconnected(name: ComponentName?) =
                fail(IllegalStateException("RunHost disconnected"))

            override fun onBindingDied(name: ComponentName?) = onServiceDisconnected(name)

            override fun onNullBinding(name: ComponentName?) = onServiceDisconnected(name)
        }
        continuation.invokeOnCancellation { unbindOnce() }
        val accepted = runCatching {
            if (shellArgs == null) {
                context.bindService(Intent(context, AppUidRunHostService::class.java), serviceConnection, Context.BIND_AUTO_CREATE)
            } else {
                try {
                    rikka.shizuku.Shizuku.bindUserService(shellArgs, serviceConnection)
                } catch (failure: Throwable) {
                    // Shizuku registers the connection before making its remote bind call.
                    // Release that registration without requesting removal of an unconfirmed service.
                    runCatching {
                        rikka.shizuku.Shizuku.unbindUserService(shellArgs, serviceConnection, false)
                    }.onFailure(failure::addSuppressed)
                    throw failure
                }
                true
            }
        }.getOrElse { failure ->
            fail(failure)
            return@suspendCancellableCoroutine
        }
        if (accepted) {
            boundOnce.set(true)
            if (!continuation.isActive) unbindOnce()
        } else fail(IllegalStateException("could not bind Android RunHost"))
    }

internal class AppUidPluginRunHandle(
    private val context: Context,
    parentScope: CoroutineScope,
    private val singleRun: Mutex,
    private val quarantinedBinder: AtomicReference<QuarantinedRunOwner?>,
    private val hostBinding: AppUidRunHostBinding,
    private val sessionOwnerFactory: AppUidRunSessionOwnerFactory,
    private val prepared: PreparedPluginRun,
    private val processDeathTimeoutMillis: Long = PROCESS_DEATH_TIMEOUT_MILLIS,
    private val loggingCloseTimeoutMillis: Long = LOGGING_CLOSE_TIMEOUT_MILLIS,
    private val loggingPreferences: suspend () -> OperationalPreferences = { OperationalPreferences() },
    private val executionDomain: ExecutionDomain = ExecutionDomain.APP_UID,
) : PluginRunHandle {
    private val commands = Channel<PluginRunRemoteCommand>(1)
    private val terminal = CompletableDeferred<PluginRunTerminal>()
    private val stopSent = AtomicBoolean(false)
    private val runScope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    private val job = runScope.launch { execute() }.also { execution ->
        // A cancelled parent can prevent the body (and its cleanup) from starting at all.
        execution.invokeOnCompletion { cause ->
            if (!terminal.isCompleted) {
                val failure = cause ?: IllegalStateException("Container execution ended without a terminal")
                runCatching { prepared.close() }.onFailure(failure::addSuppressed)
                terminal.complete(PluginRunTerminal(prepared.runId, null, failureMessage(failure)))
            }
        }
    }

    override suspend fun await(): PluginRunTerminal = terminal.await()

    private suspend fun discardDeadWorkspace(identity: RunHostIdentity) {
        if (executionDomain == ExecutionDomain.APP_UID) {
            org.lsposed.lsprivilege.plugin.host.LocalRunMaterializer(context.noBackupFilesDir.toPath().resolve("plugin-run"))
                .discardAfterProcessDeath(identity.runId)
            return
        }
        // SIGKILL cannot run worker cleanup. Reuse the existing close endpoint at the same UID.
        val bound = hostBinding.bind()
        val binder = bound.host.asBinder()
        val died = CompletableDeferred<Unit>()
        val death = IBinder.DeathRecipient { died.complete(Unit) }
        var failure: Throwable? = null
        try {
            binder.linkToDeath(death, 0)
            val result = RunHostCode.fromWireValue(bound.host.requestClose(identity.runId, identity.generation))
            check(result == RunHostCode.OK || result == RunHostCode.ALREADY_APPLIED) {
                "RunHost could not remove dead workspace: $result"
            }
        } catch (problem: Throwable) {
            failure = problem
        } finally {
            runCatching { bound.host.destroy() }.onFailure { failure = mergeFailure(failure, it) }
            runCatching { bound.unbind() }.onFailure { failure = mergeFailure(failure, it) }
            if (!binder.isBinderAlive) died.complete(Unit)
            runCatching {
                check(withTimeoutOrNull(processDeathTimeoutMillis) { died.await(); true } == true) {
                    "Workspace cleanup RunHost did not exit"
                }
            }.onFailure { failure = mergeFailure(failure, it) }
            runCatching { binder.unlinkToDeath(death, 0) }
        }
        failure?.let { throw it }
    }

    override fun requestStop() {
        if (!terminal.isCompleted && stopSent.compareAndSet(false, true)) {
            commands.trySend(PluginRunRemoteCommand.Cancel)
        }
    }

    override fun close() {
        requestStop()
        runBlocking { terminal.await() }
        job.cancel()
    }

    private suspend fun execute() {
        try {
            singleRun.withLock { executeLocked() }
        } catch (problem: Throwable) {
            withContext(NonCancellable) {
                runCatching { prepared.close() }.onFailure(problem::addSuppressed)
                terminal.complete(
                    PluginRunTerminal(prepared.runId, null, failureMessage(problem)),
                )
            }
        }
    }

    private suspend fun executeLocked() {
        var host: IRunHost? = null
        var loggingOwner: AppUidRunSessionOwner? = null
        var deathRecipient: IBinder.DeathRecipient? = null
        val deathObserved = CompletableDeferred<Unit>()
        var runTerminal: PluginRunTerminal? = null
        var failure: Throwable? = null
        val products = AndroidLogProducts.forApplication(context)
        var output: RunLoggingSession? = null
        var inputDirectory: File? = null
        var unbindHost: (() -> Unit)? = null
        try {
            quarantinedBinder.get()?.let { quarantined ->
                if (quarantined.binder.isBinderAlive) error("previous App UID RunHost is still alive after an incomplete close")
                if (quarantinedBinder.compareAndSet(quarantined, null)) {
                    quarantined.services?.close()
                }
            }
            val preferences = loggingPreferences()
            kotlinx.coroutines.withTimeout(loggingCloseTimeoutMillis) {
                kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                    output = products.openRun(RunLoggingRequest(
                        RunIdentity(prepared.runId, 1L), "container", preferences.logLevel,
                        preferences.showLogTimestamp, preferences.autoExportLogs, preferences.logExportLocation,
                    ), RunSessionState(backendKey = "container", backendLabel = "Container"))
                }
            }
            val bound = hostBinding.bind()
            host = bound.host
            unbindHost = bound.unbind
            val binder = requireNotNull(host).asBinder()
            val recipient = IBinder.DeathRecipient { deathObserved.complete(Unit) }
            binder.linkToDeath(recipient, 0)
            deathRecipient = recipient

            val identity = RunHostIdentity(prepared.runId, 1L)
            // Keep the carrier alive through this coroutine's cancellation cleanup so kRPC
            // can deliver call cancellation; release it when that cleanup has completed.
            val loggingJob = SupervisorJob()
            requireNotNull(kotlinx.coroutines.currentCoroutineContext()[Job]).invokeOnCompletion { loggingJob.cancel() }
            val logScope = CoroutineScope(runScope.coroutineContext + loggingJob)
            loggingOwner = sessionOwnerFactory.create(
                host = host,
                identity = identity,
                scope = logScope,
                onIncomplete = { reason ->
                    requireNotNull(output).withContext { logger.warn("RunHost logging incomplete runId={}: {}", identity.runId, reason) }
                },
            )

            inputDirectory = File.createTempFile("lsprivilege-run-", ".inputs", context.cacheDir).also {
                check(it.delete() && it.mkdir()) { "could not create physical input staging directory" }
            }
            val request = createPreparation(inputDirectory)
            var prepareFailure: Throwable? = null
            val prepareCode = try {
                withContext(Dispatchers.IO) { RunHostCode.fromWireValue(requireNotNull(host).prepareExecution(request)) }
            } catch (problem: Throwable) {
                prepareFailure = problem
                throw problem
            } finally {
                try {
                    request.closeInputs()
                } catch (closeFailure: Throwable) {
                    val primary = prepareFailure
                    if (primary == null) throw closeFailure else primary.addSuppressed(closeFailure)
                }
            }
            check(prepareCode == RunHostCode.OK || prepareCode == RunHostCode.ALREADY_APPLIED) {
                "RunHost rejected physical preparation: $prepareCode"
            }
            runCatching { prepared.closePhysical() }
                .onFailure { warnWithinDeadline("Could not release prepared run owners after physical preparation runId={}", prepared.runId, it) }
            val stagedInputs = requireNotNull(inputDirectory)
            runCatching {
                check(stagedInputs.deleteRecursively()) { "could not delete staged run inputs" }
                inputDirectory = null
            }.onFailure {
                warnWithinDeadline("Could not remove staged run inputs after physical preparation runId={}", prepared.runId, it)
            }

            loggingOwner.execute(prepared, commands.receiveAsFlow()).collect { event ->
                when (event) {
                    is PluginRunRemoteEvent.Started -> check(event.runId == prepared.runId) {
                        "RunHost started a different run"
                    }
                    is PluginRunRemoteEvent.Terminal -> {
                        check(event.value.runId == prepared.runId) { "RunHost returned a different run" }
                        runTerminal = event.value
                    }
                }
            }
            requireNotNull(runTerminal) { "RunHost execution stream closed without a terminal" }
        } catch (problem: Throwable) {
            if (runTerminal == null) failure = problem
            else warnWithinDeadline("RunHost transport failed after business terminal runId={}", prepared.runId, problem)
        } finally {
            withContext(NonCancellable) {
                suspend fun recordCloseFailure(message: String, problem: Throwable) {
                    if (runTerminal != null) {
                        warnWithinDeadline("{} runId={}", message, prepared.runId, problem)
                    } else {
                        failure = mergeFailure(failure, problem)
                    }
                }
                commands.close()
                inputDirectory?.let { directory ->
                    runCatching { directory.deleteRecursively() }
                        .onFailure { recordCloseFailure("could not remove staged run inputs", it) }
                }
                runCatching { prepared.closePhysical() }.exceptionOrNull()?.let { cleanup ->
                    recordCloseFailure("could not close prepared physical run", cleanup)
                }

                val activeHost = host
                if (activeHost != null) {
                    val identity = RunHostIdentity(prepared.runId, 1L)
                    var workspaceCloseAcknowledged = false
                    if (failure != null ||
                        runTerminal?.result?.kind == org.lsposed.lsprivilege.plugin.host.ContainerExecutionResult.Kind.CANCELLED
                    ) {
                        // A cancelled consumer cannot acknowledge a final log barrier.
                        // Propagate kRPC call cancellation before the synchronous worker close.
                        runCatching { loggingOwner?.cancelLoggingCall() }
                            .onFailure { recordCloseFailure("RunHost logging cancellation failed", it) }
                    }
                    runCatching {
                        withContext(Dispatchers.IO) {
                            val closeCode = RunHostCode.fromWireValue(
                                activeHost.requestClose(identity.runId, identity.generation),
                            )
                            check(closeCode == RunHostCode.OK || closeCode == RunHostCode.ALREADY_APPLIED) {
                                "RunHost rejected requestClose: $closeCode"
                            }
                            // OK may only acknowledge a stop during preparation/binding.
                            val confirmed = if (closeCode == RunHostCode.OK) RunHostCode.fromWireValue(
                                activeHost.requestClose(identity.runId, identity.generation),
                            ) else closeCode
                            check(confirmed == RunHostCode.OK || confirmed == RunHostCode.ALREADY_APPLIED) {
                                "RunHost could not confirm workspace close: $confirmed"
                            }
                            workspaceCloseAcknowledged = confirmed == RunHostCode.ALREADY_APPLIED
                        }
                    }.onFailure { closeFailure -> recordCloseFailure("RunHost requestClose failed", closeFailure) }

                    val loggingClosed = withTimeoutOrNull(loggingCloseTimeoutMillis) {
                        runCatching { loggingOwner?.awaitLoggingCallClosed() }.fold(
                            onSuccess = { true },
                            onFailure = { loggingFailure ->
                                recordCloseFailure("RunHost log drain failed", loggingFailure)
                                false
                            },
                        )
                    } == true
                    if (!loggingClosed) {
                        recordCloseFailure("RunHost logging did not drain", IllegalStateException("logging drain timed out"))
                    }
                    loggingOwner?.failureCause?.let { loggingFailure ->
                        recordCloseFailure("RunHost logging reported an incomplete close", loggingFailure)
                    }
                    runCatching { loggingOwner?.close() }
                        .onFailure { loggingFailure -> recordCloseFailure("RunHost logging transport close failed", loggingFailure) }
                    runCatching { activeHost.destroy() }
                        .onFailure { destroyFailure -> recordCloseFailure("RunHost destroy failed", destroyFailure) }
                    runCatching { unbindHost?.invoke() }
                        .onFailure { unbindFailure -> recordCloseFailure("RunHost unbind failed", unbindFailure) }
                    val died = withTimeoutOrNull(processDeathTimeoutMillis) {
                        deathObserved.await()
                        true
                    } == true
                    if (!died) {
                        val quarantine = quarantinedBinder
                        val held = QuarantinedRunOwner(activeHost.asBinder(), prepared.detachExecutionServiceOwner())
                        quarantine.set(held)
                        val release = IBinder.DeathRecipient {
                            if (quarantine.compareAndSet(held, null)) held.services?.close()
                        }
                        try { held.binder.linkToDeath(release, 0) }
                        catch (_: android.os.RemoteException) {
                            if (quarantine.compareAndSet(held, null)) held.services?.close()
                        }
                        recordCloseFailure("RunHost process did not exit and was quarantined", IllegalStateException("process death timed out"))
                    } else {
                        if (!workspaceCloseAcknowledged) {
                            runCatching { discardDeadWorkspace(identity) }.onFailure {
                                recordCloseFailure("could not remove dead worker workspace", it)
                            }
                        }
                        runCatching { prepared.closeExecutionServices() }.exceptionOrNull()?.let { cleanup ->
                            recordCloseFailure("could not close Container service owners", cleanup)
                        }
                    }
                    deathRecipient?.let { recipient ->
                        runCatching { activeHost.asBinder().unlinkToDeath(recipient, 0) }
                    }
                } else {
                    runCatching { prepared.closeExecutionServices() }.exceptionOrNull()?.let { cleanup ->
                        recordCloseFailure("could not close Container service owners", cleanup)
                    }
                    runCatching { loggingOwner?.close() }
                        .onFailure { recordCloseFailure("RunHost logging transport close failed", it) }
                    runCatching { unbindHost?.invoke() }
                        .onFailure { recordCloseFailure("RunHost unbind failed", it) }
                }

                output?.let { session ->
                    runCatching {
                        check(withTimeoutOrNull(loggingCloseTimeoutMillis) {
                            kotlinx.coroutines.runInterruptible(Dispatchers.IO) { session.close() }
                            products.privatePrefix(session) != null
                        } == true) { "Container private log did not finish" }
                    }.onFailure { failure ->
                        withTimeoutOrNull(loggingCloseTimeoutMillis) {
                            kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                                logger.warn("Container log output failed runId={}", prepared.runId, failure)
                            }
                        }
                    }
                }
                terminal.complete(
                    runTerminal ?: PluginRunTerminal(
                        prepared.runId,
                        null,
                        failure?.let(::failureMessage) ?: "RunHost did not return a terminal",
                    ),
                )
            }
        }
    }

    private suspend fun createPreparation(inputDirectory: File): RunExecutionPreparation {
        val parcelInputs = ArrayList<RunExecutionInputParcel>(prepared.inputs.size)
        var descriptorInput: RunExecutionInputParcel? = null
        try {
            prepared.inputs.forEachIndexed { index, input ->
                val file = inputDirectory.resolve(index.toString())
                val digest = MessageDigest.getInstance("SHA-256")
                var size = 0L
                input.payload.open().use { reader ->
                    file.outputStream().buffered().use { output ->
                        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                        while (true) {
                            val count = reader.read(buffer, 0, buffer.size)
                            if (count < 0) break
                            output.write(buffer, 0, count)
                            digest.update(buffer, 0, count)
                            size += count
                        }
                    }
                }
                val hash = digest.digest().joinToString("") { byte -> "%02x".format(byte) }
                check(size == input.size && hash == input.sha256) { "prepared run input changed: ${input.id}" }
                check(file.setReadOnly()) { "could not make prepared run input read-only" }
                val descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
                parcelInputs += RunExecutionInputParcel().also { parcel ->
                    parcel.fileId = input.id
                    parcel.byteCount = input.size
                    parcel.sha256 = input.sha256
                    parcel.fd = descriptor
                }
            }
            val bytes = prepared.descriptorBytes
            val descriptorFile = inputDirectory.resolve("descriptor")
            descriptorFile.writeBytes(bytes)
            check(descriptorFile.setReadOnly()) { "could not make physical descriptor read-only" }
            descriptorInput = RunExecutionInputParcel().also { parcel ->
                parcel.fileId = "descriptor"
                parcel.byteCount = bytes.size.toLong()
                parcel.sha256 = MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString("") { "%02x".format(it) }
                parcel.fd = ParcelFileDescriptor.open(descriptorFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            return RunExecutionPreparation().also { request ->
                request.runId = prepared.runId
                request.generation = 1L
                request.descriptor = descriptorInput
                request.inputs = parcelInputs
            }
        } catch (failure: Throwable) {
            runCatching { descriptorInput?.fd?.close() }
            parcelInputs.asReversed().forEach { runCatching { it.fd?.close() } }
            throw failure
        }
    }

    private fun RunExecutionPreparation.closeInputs() {
        var failure: Throwable? = null
        (inputs.orEmpty() + listOfNotNull(descriptor)).asReversed().forEach { input ->
            try {
                input.fd?.close()
            } catch (problem: Throwable) {
                failure = mergeFailure(failure, problem)
            }
            input.fd = null
        }
        failure?.let { throw it }
    }

    private suspend fun warnWithinDeadline(message: String, vararg arguments: Any?) {
        withTimeoutOrNull(4_000L) {
            kotlinx.coroutines.runInterruptible(Dispatchers.IO) { logger.warn(message, *arguments) }
        }
    }

    private companion object {
        const val PROCESS_DEATH_TIMEOUT_MILLIS = 10_000L
        const val LOGGING_CLOSE_TIMEOUT_MILLIS = 10_000L
        val logger = Log4jRuntime.getLogger("lsprivilege.plugin.host.appuid")

        fun mergeFailure(existing: Throwable?, next: Throwable): Throwable = existing?.also { it.addSuppressed(next) } ?: next
        fun failureMessage(failure: Throwable): String = failure.message ?: failure::class.java.simpleName
    }
}
