package org.lsposed.lsprivilege.logging.rpc

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.rpc.krpc.KrpcTransport
import kotlinx.rpc.krpc.KrpcTransportMessage
import kotlin.coroutines.CoroutineContext

/** Android Binder adapter boundary; the app module supplies the one-way AIDL endpoint wrapper. */
interface AndroidKrpcPeer {
    fun send(message: AndroidKrpcPeerMessage)
    fun receiveWith(receiver: (AndroidKrpcPeerMessage) -> Unit)
    fun onDeath(handler: (Throwable?) -> Unit)
    fun onFailure(handler: (Throwable) -> Unit)
    fun onClose(handler: () -> Unit)
    fun close(cause: Throwable?, failureCode: Int = AndroidKrpcFailureCode.TRANSPORT_FAILURE)
    fun closeRemote()
    fun parcelSize(message: AndroidKrpcPeerMessage): Int
}

/** Stable platform transport failures; no business data or Throwable crosses Binder. */
object AndroidKrpcFailureCode {
    const val OVERSIZE = 1
    const val INVALID_MESSAGE = 2
    const val RECEIVER_FAILURE = 3
    const val TRANSPORT_FAILURE = 4
    const val ORDERLY_EOS = 0

    fun isKnown(code: Int): Boolean = code in ORDERLY_EOS..TRANSPORT_FAILURE
}

sealed interface AndroidKrpcPeerMessage {
    data class Text(val value: String) : AndroidKrpcPeerMessage
    data class Bytes(val value: ByteArray) : AndroidKrpcPeerMessage
}

/** Symmetric, per-client/server Binder carrier with one ordered sender; kRPC owns per-call backpressure. */
class AndroidKrpcTransport(
    private val peer: AndroidKrpcPeer,
    parentContext: CoroutineContext,
    private val maximumParcelBytes: Int,
    private val onAbnormalClose: (Throwable) -> Unit = {},
) : KrpcTransport, AutoCloseable {
    private val parentJob = parentContext[Job]
    private val rpcJob = Job(parentJob)
    private val carrierJob = Job(parentJob)
    override val coroutineContext: CoroutineContext = parentContext + rpcJob
    // Binder callbacks must return promptly so cancellation and EOS can still arrive.
    // This mailbox only hands messages to kRPC, whose negotiated windows suspend producers.
    private val inbound = Channel<KrpcTransportMessage>(Channel.UNLIMITED)
    private val outbound = Channel<KrpcTransportMessage>(Channel.RENDEZVOUS)
    private val terminal = AtomicBoolean(false)
    private val aborted = AtomicBoolean(false)
    private val remoteEos = AtomicBoolean(false)
    private val normalCloseRequested = AtomicBoolean(false)
    private val terminalCause = CompletableDeferred<Throwable?>()
    private val inboundDrained = CompletableDeferred<Unit>()
    private val carrierCompletion = CompletableDeferred<Unit>()

    /** Completes with the transport failure, or null for an orderly peer close. */
    suspend fun awaitCloseCause(): Throwable? = terminalCause.await()

    /** Completes after every carrier message queued before remote EOS was received. */
    suspend fun awaitInboundDrained() = inboundDrained.await()

    /** Completes after the local carrier queue has drained and its EOS has been sent. */
    suspend fun awaitCarrierClosed() = carrierCompletion.await()

    init {
        require(maximumParcelBytes > 0)
        peer.receiveWith { carrierMessage ->
            val message = runCatching { carrierMessage.toKrpcTransportMessage() }
                .getOrElse { failure ->
                    failAndClose(failure, AndroidKrpcFailureCode.INVALID_MESSAGE)
                    return@receiveWith
                }
            if (peer.parcelSize(carrierMessage) > maximumParcelBytes) {
                failAndClose(
                    IllegalArgumentException("Binder kRPC parcel exceeds suggested transaction size"),
                    AndroidKrpcFailureCode.OVERSIZE,
                )
            } else if (inbound.trySend(message).isFailure) {
                failAndClose(
                    IllegalStateException("Binder kRPC inbound stream is closed"),
                    AndroidKrpcFailureCode.RECEIVER_FAILURE,
                )
            }
        }
        peer.onDeath {
            failAndClose(
                it ?: IllegalStateException("Android kRPC Binder peer died"),
                AndroidKrpcFailureCode.TRANSPORT_FAILURE,
            )
        }
        peer.onFailure { failAndClose(it, AndroidKrpcFailureCode.TRANSPORT_FAILURE) }
        peer.onClose(::closeNormallyFromPeer)
        rpcJob.invokeOnCompletion(::onRpcScopeCompleted)

        CoroutineScope(parentContext + carrierJob).launch {
            try {
                for (message in outbound) {
                    val carrier = message.toPeerMessage()
                    if (peer.parcelSize(carrier) > maximumParcelBytes) {
                        failAndClose(
                            IllegalArgumentException("Binder kRPC parcel exceeds suggested transaction size"),
                            AndroidKrpcFailureCode.OVERSIZE,
                        )
                        return@launch
                    }
                    peer.send(carrier)
                }
                if (normalCloseRequested.get() && !remoteEos.get() && !aborted.get()) {
                    peer.close(null)
                    terminal.compareAndSet(false, true)
                    terminalCause.complete(null)
                    inbound.close()
                }
                carrierCompletion.complete(Unit)
                carrierJob.complete()
            } catch (cancelled: CancellationException) {
                carrierCompletion.completeExceptionally(cancelled)
                throw cancelled
            } catch (failure: Throwable) {
                failAndClose(failure, AndroidKrpcFailureCode.TRANSPORT_FAILURE)
                carrierCompletion.completeExceptionally(failure)
            }
        }
    }

    override suspend fun send(message: KrpcTransportMessage) {
        if (remoteEos.get()) return
        outbound.send(message)
    }

    override suspend fun receive(): KrpcTransportMessage = try {
        inbound.receive()
    } catch (closed: ClosedReceiveChannelException) {
        inboundDrained.complete(Unit)
        throw closed
    }

    /** Records intent; the KRPC connector drains its own queue before its scope completes. */
    override fun close() {
        normalCloseRequested.compareAndSet(false, true)
    }

    /** Closes locally after cancellation or owner failure without advertising orderly completion. */
    fun abort(cause: Throwable = CancellationException("Android kRPC transport aborted")) {
        if (remoteEos.get()) {
            rpcJob.cancel(
                CancellationException(cause.message ?: "Android kRPC transport aborted").apply {
                    initCause(cause)
                },
            )
            return
        }
        failAndClose(cause, AndroidKrpcFailureCode.TRANSPORT_FAILURE)
    }

    private fun onRpcScopeCompleted(cause: Throwable?) {
        if (remoteEos.get()) {
            outbound.close()
            return
        }

        val parentStillActive = parentJob?.isActive != false
        if (normalCloseRequested.get() && !aborted.get() && parentStillActive &&
            (cause == null || cause is CancellationException)
        ) {
            // KrpcConnector cancels its transport scope only after its send queue is drained.
            outbound.close()
        } else if (cause != null && cause !is CancellationException) {
            failAndClose(cause, AndroidKrpcFailureCode.TRANSPORT_FAILURE)
        } else if (!aborted.get()) {
            val cancelled = (cause as? CancellationException)
                ?: CancellationException("Android kRPC scope completed")
            outbound.cancel(cancelled)
            carrierJob.cancel(cancelled)
            carrierCompletion.completeExceptionally(cancelled)
        }
    }

    private fun failAndClose(
        cause: Throwable,
        failureCode: Int = AndroidKrpcFailureCode.TRANSPORT_FAILURE,
    ) {
        if (remoteEos.get() || !terminal.compareAndSet(false, true)) return
        aborted.set(true)
        runCatching { onAbnormalClose(cause) }
        terminalCause.complete(cause)
        val cancellation = CancellationException("Android kRPC peer closed").also { it.initCause(cause) }
        outbound.close(cancellation)
        inbound.close(cancellation)
        rpcJob.cancel(cancellation)
        carrierJob.cancel(cancellation)
        carrierCompletion.completeExceptionally(cause)
        runCatching { peer.close(cause, failureCode) }
    }

    private fun closeNormallyFromPeer() {
        if (!remoteEos.compareAndSet(false, true)) return
        terminalCause.complete(null)
        outbound.close()
        inbound.close()
        peer.closeRemote()
        rpcJob.complete()
    }
}

private fun AndroidKrpcPeerMessage.toKrpcTransportMessage(): KrpcTransportMessage = when (this) {
    is AndroidKrpcPeerMessage.Text -> KrpcTransportMessage.StringMessage(value)
    is AndroidKrpcPeerMessage.Bytes -> KrpcTransportMessage.BinaryMessage(value)
}

private fun KrpcTransportMessage.toPeerMessage(): AndroidKrpcPeerMessage = when (this) {
    is KrpcTransportMessage.StringMessage -> AndroidKrpcPeerMessage.Text(value)
    is KrpcTransportMessage.BinaryMessage -> AndroidKrpcPeerMessage.Bytes(value)
}
