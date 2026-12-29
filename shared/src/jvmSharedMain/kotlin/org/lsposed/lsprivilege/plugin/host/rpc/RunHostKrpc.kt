package org.lsposed.lsprivilege.plugin.host.rpc

import org.lsposed.lsprivilege.logging.rpc.RunHostLoggingRpc
import kotlinx.rpc.krpc.KrpcTransport
import kotlinx.rpc.krpc.client.InitializedKrpcClient
import kotlinx.rpc.krpc.rpcClientConfig
import kotlinx.rpc.krpc.rpcServerConfig
import kotlinx.rpc.krpc.serialization.json.json
import kotlinx.rpc.krpc.server.KrpcServer
import kotlinx.rpc.registerService
import kotlinx.rpc.withService

/** One run-host connector carrying independent logging and execution services. */
internal class RunHostKrpcClient(transport: KrpcTransport) : InitializedKrpcClient(
    rpcClientConfig { serialization { json() }; connector { perCallBufferSize = 32 } },
    transport,
) {
    val logging: RunHostLoggingRpc by lazy { withService<RunHostLoggingRpc>() }
    val execution: RunExecutionRpc by lazy { withService<RunExecutionRpc>() }
}

internal class RunHostKrpcServer(
    transport: KrpcTransport,
    loggingService: RunHostLoggingRpc,
    executionService: RunExecutionRpc,
) : KrpcServer(rpcServerConfig { serialization { json() }; connector { perCallBufferSize = 32 } }, transport) {
    init {
        registerService<RunHostLoggingRpc> { loggingService }
        registerService<RunExecutionRpc> { executionService }
    }
}
