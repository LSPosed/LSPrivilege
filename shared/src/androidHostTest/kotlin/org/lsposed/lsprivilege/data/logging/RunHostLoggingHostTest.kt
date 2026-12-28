package org.lsposed.lsprivilege.data.logging

import org.lsposed.lsprivilege.data.runhost.frozenAndroidPluginLocale
import org.lsposed.lsprivilege.data.runhost.StableAndroidRunExecutionEndpoint
import org.lsposed.lsprivilege.plugin.host.rpc.RunExecuteRequest
import org.lsposed.lsprivilege.plugin.host.rpc.RunExecutionRpc
import org.lsposed.lsprivilege.plugin.host.rpc.RunHostCommand
import org.lsposed.lsprivilege.plugin.host.rpc.RunHostKrpcClient
import org.lsposed.lsprivilege.plugin.host.rpc.RunHostKrpcServer
import org.lsposed.lsprivilege.plugin.host.rpc.WorkerEvent
import org.lsposed.lsprivilege.logging.rpc.LogRecord
import org.lsposed.lsprivilege.logging.rpc.ChannelKrpcTransport
import org.lsposed.lsprivilege.logging.rpc.RunHostLoggingSession
import org.lsposed.lsprivilege.logging.rpc.RunLoggingIdentity
import org.lsposed.lsprivilege.logging.rpc.replayRemoteLog
import org.lsposed.lsprivilege.logging.runtime.IsolatedLog4jContext
import java.util.Collections
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.rpc.krpc.KrpcTransportMessage
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.appender.AbstractAppender
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertThrows
import org.junit.Test

class RunHostLoggingHostTest {
    @Test
    fun stableEndpointFailsBeforeAttachThenUsesOneCompositeInvocationWithoutSyntheticReplay() = runBlocking {
        val endpoint = StableAndroidRunExecutionEndpoint()
        val identity = RunLoggingIdentity("a".repeat(32), 1)
        val logging = RunHostLoggingSession(identity)
        val hostToWorker = Channel<KrpcTransportMessage>(Channel.UNLIMITED)
        val workerToHost = Channel<KrpcTransportMessage>(Channel.UNLIMITED)
        val hostTransport = ChannelKrpcTransport(workerToHost, hostToWorker, coroutineContext)
        val workerTransport = ChannelKrpcTransport(hostToWorker, workerToHost, coroutineContext)
        val client = RunHostKrpcClient(hostTransport)
        val server = RunHostKrpcServer(workerTransport, logging.service, endpoint)
        val request = RunExecuteRequest(identity.runId)
        val invocations = AtomicInteger()
        val stops = AtomicInteger()
        val closes = AtomicInteger()
        val closeEntered = CountDownLatch(1)
        val releaseClose = CountDownLatch(1)
        try {
            val beforeAttach = runCatching {
                withTimeout(2_000L) { client.execution.execute(request, emptyFlow()).toList() }
            }.exceptionOrNull()
            assertTrue(beforeAttach != null)

            endpoint.attach(
                rpc = object : RunExecutionRpc {
                    override fun execute(
                        request: RunExecuteRequest,
                        hostCommands: Flow<RunHostCommand>,
                    ): Flow<WorkerEvent> {
                        invocations.incrementAndGet()
                        assertEquals(identity.runId, request.runId)
                        return flowOf(WorkerEvent.Started(request.runId))
                    }
                },
                requestStop = { stops.incrementAndGet() },
                close = {
                    closes.incrementAndGet()
                    closeEntered.countDown()
                    check(releaseClose.await(5, TimeUnit.SECONDS))
                },
            )
            assertEquals(listOf(WorkerEvent.Started(identity.runId)), withTimeout(2_000L) {
                client.execution.execute(request, emptyFlow()).toList()
            })
            endpoint.requestStop()
            endpoint.requestStop()
            val closeThreads = List(2) { thread { endpoint.close() } }
            try {
                assertTrue(closeEntered.await(5, TimeUnit.SECONDS))
                assertEquals(1, closes.get())
            } finally {
                releaseClose.countDown()
                closeThreads.forEach(Thread::join)
            }
            assertEquals(1, invocations.get())
            assertEquals(1, stops.get())
            assertEquals(1, closes.get())
        } finally {
            releaseClose.countDown()
            client.close()
            server.close()
            hostTransport.close()
            workerTransport.close()
            logging.close()
        }
    }

    @Test
    fun androidExecutionLocaleRemainsFrozenForTheDispatchedRun() {
        val prior = Locale.getDefault()
        val locale = frozenAndroidPluginLocale("en-CA")
        Locale.setDefault(Locale.JAPAN)
        try {
            assertEquals("en-CA", locale.value)
        } finally {
            Locale.setDefault(prior)
        }
    }

    @Test
    fun rpcRecordReplaysOriginalIdentityIntoProductContext() = runBlocking {
        val events = Collections.synchronizedList(mutableListOf<LogEvent>())
        val sink = object : AbstractAppender("host-product", null, null, true, emptyArray()) {
            override fun append(event: LogEvent) { events += event.toImmutable() }
        }
        val context = IsolatedLog4jContext.start("host-app-product", listOf(sink))
        replayRemoteLog(
            RunLoggingIdentity("host-stream", 1),
            LogRecord(
                loggerName = "plugin.same-name",
                level = "WARN",
                message = "host-event",
                sourceCategory = "KOTLIN",
                marker = null,
                context = mapOf(
                    "lsprivilege.plugin.id" to "owner.plugin",
                    "lsprivilege.module.id" to "native",
                ),
                throwable = null,
            ),
            context.logger("plugin.same-name"),
        )

        assertTrue(context.close(3, java.util.concurrent.TimeUnit.SECONDS))
        assertEquals(1, events.size)
        assertEquals("owner.plugin", events.single().contextMap["lsprivilege.plugin.id"])
        assertEquals("native", events.single().contextMap["lsprivilege.module.id"])
        assertEquals("host-stream", events.single().contextMap["lsprivilege.run.id"])
    }
}
