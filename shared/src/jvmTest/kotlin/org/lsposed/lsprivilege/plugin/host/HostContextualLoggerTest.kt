package org.lsposed.lsprivilege.plugin.host

import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.apache.logging.log4j.ThreadContext
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.appender.AbstractAppender
import org.apache.logging.log4j.core.appender.AsyncAppender
import org.apache.logging.log4j.core.config.AppenderRef
import org.apache.logging.log4j.core.config.Configuration
import org.apache.logging.log4j.core.LoggerContext
import org.junit.After
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import org.lsposed.lsprivilege.logging.runtime.IsolatedLog4jContext

class HostContextualLoggerTest {
    @After
    fun clearThreadContext() = ThreadContext.clearMap()

    @Test
    fun `same logger names retain authenticated plugin and module identity across concurrent runs`() {
        val events = Collections.synchronizedList(mutableListOf<LogEvent>())
        val delivered = CountDownLatch(3)
        val appender = RecordingAppender("contextual-sink") { event -> events += event; delivered.countDown() }
        val runtime = IsolatedLog4jContext.start("contextual-test", listOf(appender))
        val first = HostLoggerScope("run-a" to 3L)
        val second = HostLoggerScope("run-b" to 8L)
        val anotherModule = HostLoggerScope("run-a" to 3L)
        val loggerA = first.logger("dev:plugin.a", 7, "module.main", "app", "same.logger", runtime.logger("same.logger"))
        val loggerB = second.logger("dev:plugin.b", 9, "module.main", "shell", "same.logger", runtime.logger("same.logger"))
        val loggerC = anotherModule.logger("dev:plugin.a", 7, "module.settings", "app", "same.logger", runtime.logger("same.logger"))

        val firstThread = Thread {
            ThreadContext.put(PluginLogIdentity.PLUGIN_ID, "spoof.plugin")
            ThreadContext.put(PluginLogIdentity.MODULE_ID, "spoof.module")
            ThreadContext.put(PluginLogIdentity.RUN_ID, "spoof.run")
            ThreadContext.put("trace", "trace-a")
            loggerA.info("first")
            assertEquals("spoof.plugin", ThreadContext.get(PluginLogIdentity.PLUGIN_ID))
            ThreadContext.clearMap()
        }
        val secondThread = Thread {
            ThreadContext.put("trace", "trace-b")
            loggerB.warn("second")
            ThreadContext.clearMap()
        }
        val thirdThread = Thread {
            loggerC.info("third-module")
        }
        firstThread.start()
        secondThread.start()
        thirdThread.start()
        firstThread.join()
        secondThread.join()
        thirdThread.join()
        assertTrue(delivered.await(2, TimeUnit.SECONDS))

        val byMessage = events.associateBy { it.message.formattedMessage }
        assertEquals("dev:plugin.a", byMessage.getValue("first").contextMap[PluginLogIdentity.PLUGIN_COORDINATE])
        assertEquals("7", byMessage.getValue("first").contextMap[PluginLogIdentity.PLUGIN_VERSION_CODE])
        assertEquals("module.main", byMessage.getValue("first").contextMap[PluginLogIdentity.MODULE_ID])
        assertEquals("app", byMessage.getValue("first").contextMap[PluginLogIdentity.DOMAIN_ID])
        assertEquals("run-a", byMessage.getValue("first").contextMap[PluginLogIdentity.RUN_ID])
        assertEquals("3", byMessage.getValue("first").contextMap[PluginLogIdentity.RUN_GENERATION])
        assertEquals("trace-a", byMessage.getValue("first").contextMap["trace"])
        assertEquals("dev:plugin.b", byMessage.getValue("second").contextMap[PluginLogIdentity.PLUGIN_COORDINATE])
        assertEquals("9", byMessage.getValue("second").contextMap[PluginLogIdentity.PLUGIN_VERSION_CODE])
        assertEquals("shell", byMessage.getValue("second").contextMap[PluginLogIdentity.DOMAIN_ID])
        assertEquals("run-b", byMessage.getValue("second").contextMap[PluginLogIdentity.RUN_ID])
        assertEquals("8", byMessage.getValue("second").contextMap[PluginLogIdentity.RUN_GENERATION])
        assertEquals("dev:plugin.a", byMessage.getValue("third-module").contextMap[PluginLogIdentity.PLUGIN_COORDINATE])
        assertEquals("module.settings", byMessage.getValue("third-module").contextMap[PluginLogIdentity.MODULE_ID])

        first.close()
        second.close()
        anotherModule.close()
        assertTrue(runtime.close(3, TimeUnit.SECONDS))
    }

    @Test
    fun `ui logger scope removes caller supplied run identity`() {
        val events = Collections.synchronizedList(mutableListOf<LogEvent>())
        val delivered = CountDownLatch(1)
        val appender = RecordingAppender("ui-context-sink") { event -> events += event; delivered.countDown() }
        val runtime = IsolatedLog4jContext.start("ui-context-test", listOf(appender))
        val logger = HostLoggerScope().logger("plugin.ui", "module.main", "ui.logger", runtime.logger("ui.logger"))

        ThreadContext.put(PluginLogIdentity.RUN_ID, "forged-run")
        ThreadContext.put(PluginLogIdentity.RUN_GENERATION, "99")
        logger.info("ui-only")
        ThreadContext.clearMap()

        assertTrue(delivered.await(2, TimeUnit.SECONDS))
        val context = events.single().contextMap
        assertEquals("plugin.ui", context[PluginLogIdentity.PLUGIN_ID])
        assertEquals("module.main", context[PluginLogIdentity.MODULE_ID])
        assertFalse(context.containsKey(PluginLogIdentity.RUN_ID))
        assertFalse(context.containsKey(PluginLogIdentity.RUN_GENERATION))
        runtime.close()
    }

    @Test
    fun `ui logger omits run fields and closed scope rejects retained logger`() {
        val events = Collections.synchronizedList(mutableListOf<LogEvent>())
        val appender = RecordingAppender("ui-context-sink") { events += it }
        val runtime = IsolatedLog4jContext.start("ui-context-test", listOf(appender))
        val scope = HostLoggerScope()
        val logger = scope.logger("plugin.ui", "module.ui", "ui.logger", runtime.logger("ui.logger"))
        logger.info("before-close")
        scope.close()
        assertFailsWith<IllegalStateException> { logger.info("after-close") }
        assertTrue(runtime.close(3, TimeUnit.SECONDS))

        assertEquals(listOf("before-close"), events.map { it.message.formattedMessage })
        assertEquals("plugin.ui", events.single().contextMap[PluginLogIdentity.PLUGIN_ID])
        assertEquals("module.ui", events.single().contextMap[PluginLogIdentity.MODULE_ID])
        assertFalse(PluginLogIdentity.RUN_ID in events.single().contextMap)
        assertFalse(PluginLogIdentity.RUN_GENERATION in events.single().contextMap)
    }

    @Test
    fun `async appender keeps event time reserved and caller context after thread context is restored`() {
        val captured = java.util.concurrent.atomic.AtomicReference<LogEvent?>()
        val delivered = CountDownLatch(1)
        val sink = RecordingAppender("async-context-sink") { event -> captured.set(event); delivered.countDown() }
        val context = LoggerContext("async-context-test")
        context.start()
        val configuration: Configuration = context.configuration
        sink.start()
        configuration.addAppender(sink)
        val async = AsyncAppender.newBuilder()
            .setName("async-context-queue")
            .setConfiguration(configuration)
            .setAppenderRefs(arrayOf(AppenderRef.createAppenderRef(sink.name, null, null)))
            .setBlocking(true)
            .build()
        async.start()
        configuration.addAppender(async)
        configuration.rootLogger.addAppender(async, null, null)
        configuration.rootLogger.level = org.apache.logging.log4j.Level.ALL
        context.updateLoggers()

        val scope = HostLoggerScope("async-run" to 12L)
        val logger = scope.logger("plugin.async", "module.async", "async.logger", context.getLogger("async.logger"))
        ThreadContext.put(PluginLogIdentity.PLUGIN_ID, "spoof")
        ThreadContext.put("request", "at-emission")
        logger.info("queued")
        assertEquals("spoof", ThreadContext.get(PluginLogIdentity.PLUGIN_ID))
        assertEquals("at-emission", ThreadContext.get("request"))
        ThreadContext.clearMap()

        assertTrue(delivered.await(2, TimeUnit.SECONDS))
        val event = requireNotNull(captured.get())
        assertEquals("plugin.async", event.contextMap[PluginLogIdentity.PLUGIN_ID])
        assertEquals("module.async", event.contextMap[PluginLogIdentity.MODULE_ID])
        assertEquals("async-run", event.contextMap[PluginLogIdentity.RUN_ID])
        assertEquals("12", event.contextMap[PluginLogIdentity.RUN_GENERATION])
        assertEquals("at-emission", event.contextMap["request"])
        scope.close()
        assertTrue(context.stop(3, TimeUnit.SECONDS))
    }

    private class RecordingAppender(
        name: String,
        private val accept: (LogEvent) -> Unit,
    ) : AbstractAppender(name, null, null, true, emptyArray()) {
        override fun append(event: LogEvent) = accept(event.toImmutable())
    }
}
