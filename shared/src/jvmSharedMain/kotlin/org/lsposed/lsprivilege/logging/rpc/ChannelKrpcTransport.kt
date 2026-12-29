package org.lsposed.lsprivilege.logging.rpc

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.rpc.krpc.KrpcTransport
import kotlinx.rpc.krpc.KrpcTransportMessage
import kotlinx.rpc.krpc.client.InitializedKrpcClient
import kotlinx.rpc.krpc.rpcClientConfig
import kotlinx.rpc.krpc.server.KrpcServer
import kotlinx.rpc.withService
import kotlinx.rpc.registerService
import kotlinx.rpc.krpc.rpcServerConfig
import kotlinx.rpc.krpc.serialization.json.json
import kotlin.coroutines.CoroutineContext

/** One exclusive kRPC endpoint over platform-owned channels. */
internal class ChannelKrpcTransport(
    private val incoming: Channel<KrpcTransportMessage>,
    private val outgoing: Channel<KrpcTransportMessage>,
    parentContext: CoroutineContext,
) : KrpcTransport {
    private val job = Job(parentContext[Job])
    override val coroutineContext: CoroutineContext = parentContext + job
    private val sends = Channel<KrpcTransportMessage>(Channel.RENDEZVOUS)

    init {
        CoroutineScope(coroutineContext).launch {
            try {
                for (message in sends) outgoing.send(message)
                outgoing.close()
            } finally {
                incoming.cancel()
            }
        }
    }

    override suspend fun send(message: KrpcTransportMessage) {
        sends.send(message)
    }

    override suspend fun receive(): KrpcTransportMessage = incoming.receive()

    fun close(cause: Throwable? = null) {
        val cancellation = CancellationException("kRPC transport closed").also { it.initCause(cause) }
        sends.close(cancellation)
        job.cancel(cancellation)
        incoming.cancel(cancellation)
        outgoing.cancel(cancellation)
    }
}

internal class RunLoggingKrpcClient(transport: KrpcTransport) : InitializedKrpcClient(
    rpcClientConfig { serialization { json() }; connector { perCallBufferSize = 32 } },
    transport,
) {
    val logging: RunHostLoggingRpc by lazy { withService<RunHostLoggingRpc>() }
}

internal class RunLoggingKrpcServer(
    transport: KrpcTransport,
    service: RunHostLoggingRpc,
) : KrpcServer(rpcServerConfig { serialization { json() }; connector { perCallBufferSize = 32 } }, transport) {
    init {
        registerService<RunHostLoggingRpc> { service }
    }
}
