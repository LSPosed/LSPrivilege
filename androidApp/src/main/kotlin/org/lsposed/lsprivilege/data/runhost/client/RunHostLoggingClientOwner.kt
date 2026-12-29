package org.lsposed.lsprivilege.data.runhost.client

import android.os.IBinder
import org.lsposed.lsprivilege.core.runhost.RunHostIdentity
import org.lsposed.lsprivilege.core.log.RunLoggingContext
import org.lsposed.lsprivilege.data.runhost.wire.RunHostKrpcBinderEndpoint
import org.lsposed.lsprivilege.run.IRunHost
import org.lsposed.lsprivilege.logging.rpc.AndroidKrpcTransport
import org.lsposed.lsprivilege.logging.rpc.AndroidRunHostLoggingClient
import org.lsposed.lsprivilege.logging.rpc.BarrierDrainResult
import org.lsposed.lsprivilege.logging.rpc.BarrierResult
import org.lsposed.lsprivilege.logging.rpc.RunHostLoggingReader
import org.lsposed.lsprivilege.logging.rpc.RunLoggingIdentity
import org.lsposed.lsprivilege.logging.rpc.WorkerLogItem
import org.lsposed.lsprivilege.logging.rpc.replayRemoteLog
import org.lsposed.lsprivilege.logging.runtime.Log4jRuntime
import org.lsposed.lsprivilege.plugin.host.PreparedPluginRun
import org.lsposed.lsprivilege.logging.rpc.PluginRunRemoteCommand
import org.lsposed.lsprivilege.logging.rpc.PluginRunRemoteEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicReference

internal interface RunHostLoggingOwner : AutoCloseable {
    suspend fun awaitLoggingCallClosed()
    suspend fun cancelLoggingCall()
}

/** Owns the session logging call from bootstrap until worker normal close or peer death. */
internal class RunHostLoggingClientOwner(
    host: IRunHost,
    identity: RunHostIdentity,
    scope: CoroutineScope,
    private val onIncomplete: (String) -> Unit = {},
    private val loggingFlow: (
        AndroidKrpcTransport,
        AndroidRunHostLoggingClient,
        RunLoggingIdentity,
        Flow<BarrierResult>,
    ) -> Flow<WorkerLogItem> =
        { _, rpcClient, identity, barrierReplies -> rpcClient.connect(identity, barrierReplies) },
) : AppUidRunSessionOwner {
    private val peer = RunHostKrpcBinderEndpoint()
    private val transport: AndroidKrpcTransport
    private val client: AndroidRunHostLoggingClient
    private val replies = Channel<BarrierResult>(Channel.RENDEZVOUS)
    private val runIdentity = RunLoggingIdentity(identity.runId, identity.generation)
    private val terminalFailure = AtomicReference<Throwable?>()
    val completion: Job

    override val failureCause: Throwable?
        get() = terminalFailure.get()

    override fun execute(
        run: PreparedPluginRun,
        commands: Flow<PluginRunRemoteCommand>,
    ): Flow<PluginRunRemoteEvent> = client.execute(run, commands)

    init {
        val workerEndpoint = requireNotNull(
            host.openKrpcEndpoint(identity.runId, identity.generation, peer.binder),
        ) { "RunHost rejected its session logging endpoint" }
        peer.connect(workerEndpoint)
        transport = AndroidKrpcTransport(
            peer = peer,
            parentContext = scope.coroutineContext,
            maximumParcelBytes = IBinder.getSuggestedMaxIpcSizeBytes(),
        )
        client = AndroidRunHostLoggingClient(transport)
        completion = scope.launch {
            try {
                coroutineScope {
                    val reader = RunHostLoggingReader(
                        identity = runIdentity,
                        replies = replies,
                        readRecord = { run, record ->
                            kotlinx.coroutines.withTimeout(4_000L) {
                                kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) {
                                    replayRemoteLog(run, record, Log4jRuntime.getLogger(record.loggerName))
                                }
                            }
                        },
                        enqueueProductBarrier = { run ->
                            val queued = Log4jRuntime.requestOutputBarrier(
                                mapOf(
                                    RunLoggingContext.RUN_ID to run.runId,
                                    RunLoggingContext.GENERATION to run.generation.toString(),
                                ),
                            )
                            CompletableDeferred<BarrierDrainResult>().also { result ->
                                scope.launch {
                                    val drained = withTimeoutOrNull(4_000L) { queued.await() }
                                    result.complete(
                                        if (drained == null) BarrierDrainResult(false, listOf("app-sink-deadline"))
                                        else BarrierDrainResult(drained.first, drained.second),
                                    )
                                }
                            }
                        },
                        onIncomplete = { reason ->
                            kotlinx.coroutines.withTimeoutOrNull(4_000L) {
                                kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) { onIncomplete(reason) }
                            }
                        },
                    )
                    val readerJob = launch {
                        reader.collect(loggingFlow(transport, client, runIdentity, replies.receiveAsFlow()))
                    }
                    val transportCloseJob = launch {
                        val failure = transport.awaitCloseCause()
                        if (failure != null) throw failure
                        transport.awaitInboundDrained()
                        client.close()
                        readerJob.cancelAndJoin()
                    }
                    try {
                        readerJob.join()
                    } finally {
                        transportCloseJob.cancel()
                    }
                }
            } catch (cancelled: CancellationException) {
                if (!currentCoroutineContext().isActive) throw cancelled
                recordFailure(cancelled)
            } catch (failure: Throwable) {
                recordFailure(failure)
            }
        }
    }

    private suspend fun recordFailure(failure: Throwable) {
        terminalFailure.compareAndSet(null, failure)
        kotlinx.coroutines.withTimeoutOrNull(4_000L) {
            kotlinx.coroutines.runInterruptible(kotlinx.coroutines.Dispatchers.IO) {
                onIncomplete("runhost-logging-rpc-${failure::class.java.simpleName}")
            }
        }
    }

    override suspend fun awaitLoggingCallClosed() = completion.join()

    override suspend fun cancelLoggingCall() {
        // Cancel only the logging RPC; execution has its own cancellation/result path.
        completion.cancelAndJoin()
        recordFailure(CancellationException("RunHost logging cancelled with its run"))
    }

    override fun close() {
        replies.close()
        client.close()
    }

}
