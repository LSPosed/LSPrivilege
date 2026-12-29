package org.lsposed.lsprivilege.logging.runtime

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import org.apache.logging.log4j.Level
import org.apache.logging.log4j.Logger
import org.apache.logging.log4j.core.LoggerContext
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.Appender
import org.apache.logging.log4j.core.appender.AsyncAppender
import org.apache.logging.log4j.core.appender.ConsoleAppender
import org.apache.logging.log4j.core.config.AppenderRef
import org.apache.logging.log4j.core.config.Configuration
import org.apache.logging.log4j.core.layout.PatternLayout
import org.apache.logging.log4j.message.Message
import org.apache.logging.log4j.ThreadContext

/** Process-local Log4j2 entry point with finite admission and drain semantics. */
public object Log4jRuntime {
    private val lock = Object()
    @Volatile private var context: LoggerContext? = null
    private var accepting = false
    private var stopInProgress = false
    private var lastStopResult: Boolean? = null

    /** Starts the fixed Log4j2 pipeline. */
    @JvmStatic
    public fun start() {
        startPipeline(null)
    }

    /** Starts the configured Host product outputs before any component Logger is obtained. */
    @JvmStatic
    public fun start(appenders: List<Appender>) {
        require(appenders.isNotEmpty()) { "at least one product appender is required" }
        require(appenders.map(Appender::getName).distinct().size == appenders.size) {
            "product appender names must be unique"
        }
        startPipeline(appenders.toList())
    }

    /** Returns a native Logger bound to the currently configured Host context. */
    @JvmStatic
    public fun getLogger(name: String): Logger {
        require(name.isNotBlank()) { "logger name must not be blank" }
        return synchronized(lock) {
            check(accepting && context?.isStarted == true) { "logging runtime has not been configured by Host" }
            requireNotNull(context) { "logging runtime context is unavailable" }.getLogger(name)
        }
    }

    /** Inserts a FIFO marker through every configured output and waits for its acknowledgement. */
    internal suspend fun awaitOutputBarrier(timeout: Long, unit: TimeUnit): Pair<Boolean, List<String>> {
        require(timeout > 0)
        return withContext(Dispatchers.IO) {
            val pending = requestOutputBarrier()
            withTimeoutOrNull(unit.toMillis(timeout).coerceAtLeast(1)) { pending.await() }
                ?: (false to emptyList())
        }
    }

    public fun requestOutputBarrier(contextData: Map<String, String> = emptyMap()): Deferred<Pair<Boolean, List<String>>> {
        val active = synchronized(lock) {
            check(accepting) { "logging runtime is not accepting output barriers" }
            requireNotNull(context)
        }
        val expected = active.configuration.appenders.values
            .filterIsInstance<DrainAwareAppender>()
            .map { it.name }
            .toSet()
        val token = DrainToken(expected)
        if (!enqueueBarrier(active, token, contextData, 4_000L)) expected.forEach(token::fail)
        return token.result
    }

    private fun enqueueBarrier(active: LoggerContext, token: DrainToken,
        contextData: Map<String, String>, timeoutMillis: Long): Boolean = kotlinx.coroutines.runBlocking {
        withTimeoutOrNull(timeoutMillis.coerceAtLeast(1)) {
            kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
                val previous = ThreadContext.getImmutableContext()
                try {
                    ThreadContext.clearMap()
                    ThreadContext.putAll(contextData)
                    val logger = active.getLogger("lsprivilege.logging.remote-barrier") as org.apache.logging.log4j.core.Logger
                    logger.logMessage("org.lsposed.lsprivilege.logging.runtime.Log4jRuntime", Level.INFO, null, token, null)
                } finally {
                    ThreadContext.clearMap()
                    ThreadContext.putAll(previous)
                }
            }
            true
        } == true
    }

    private fun startPipeline(testSinks: List<Appender>?) {
        synchronized(lock) {
            require(testSinks == null || (testSinks.isNotEmpty() && testSinks.map { it.name }.distinct().size == testSinks.size))
            if (context?.isStarted == true) {
                check(accepting) { "logging runtime is stopping" }
                return
            }
            check(!stopInProgress) { "logging runtime stop is in progress" }
            val loggerContext = LoggerContext("LSPrivilege")
            loggerContext.start()
            val runtimeConfiguration = createConfiguration(loggerContext.configuration, testSinks)
            loggerContext.configuration.appenders.values.toList().forEach { appender ->
                loggerContext.configuration.rootLogger.removeAppender(appender.name)
                appender.stop()
            }
            runtimeConfiguration.appenders.forEach(loggerContext.configuration::addAppender)
            runtimeConfiguration.sinks.forEach { it.startIfNeeded() }
            runtimeConfiguration.outputs.forEach { it.startIfNeeded() }
            runtimeConfiguration.sinkQueues.forEach { it.startIfNeeded() }
            // Severity filtering belongs to each product output; lifecycle markers must cross
            // the same ordered chain even when the user selected Warn or Error.
            loggerContext.configuration.rootLogger.level = Level.ALL
            runtimeConfiguration.sinkQueues.forEach {
                loggerContext.configuration.rootLogger.addAppender(it, null, null)
            }
            loggerContext.updateLoggers()
            context = loggerContext
            accepting = true
            lastStopResult = null
        }
    }

    internal fun startPipelineForTest(sinks: List<Appender>) {
        startPipeline(sinks)
    }

    internal fun resetForTest() {
        val previous = synchronized(lock) { context }
        previous?.stop(1, TimeUnit.SECONDS)
        synchronized(lock) {
            context = null
            accepting = false
            stopInProgress = false
            lastStopResult = null
            lock.notifyAll()
        }
    }

    /**
     * Closes Logger acquisition, waits for a FIFO marker at every output appender, requests
     * context shutdown, and reports the context's stopped state. This does not claim that every
     * underlying dispatcher thread was joined.
     */
    @JvmStatic
    public fun stop(timeout: Long, unit: TimeUnit): Boolean {
        require(timeout > 0) { "timeout must be finite and positive" }
        val budgetNanos = unit.toNanos(timeout)
        val startedAt = System.nanoTime()
        fun remainingNanos(): Long = (budgetNanos - (System.nanoTime() - startedAt)).coerceAtLeast(0L)
        fun awaitChange(): Boolean {
            val remaining = remainingNanos()
            if (remaining <= 0L) return false
            val millis = remaining / 1_000_000L
            val nanos = (remaining % 1_000_000L).toInt()
            return try {
                lock.wait(millis, nanos)
                remainingNanos() > 0L
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                false
            }
        }

        val active = synchronized(lock) {
            while (stopInProgress) if (!awaitChange()) return false
            val current = context ?: return lastStopResult ?: true
            accepting = false
            stopInProgress = true
            current
        }

        var markerCompleted = false
        var shutdownObserved = false
        var result = false
        try {
            val expected = active.configuration.appenders.values
                .filterIsInstance<DrainAwareAppender>()
                .map { it.name }
                .toSet()
            val token = DrainToken(expected)
            if (!enqueueBarrier(active, token, emptyMap(), TimeUnit.NANOSECONDS.toMillis(remainingNanos()))) return false
            markerCompleted = token.await(remainingNanos())
            if (!markerCompleted) return false

            try {
                active.stop(remainingNanos(), TimeUnit.NANOSECONDS)
            } catch (_: Throwable) {
                // The observable lifecycle state below decides whether the runtime can be released.
            }
            shutdownObserved = active.isStopped && active.configuration.appenders.values.all { it.isStopped }
            val withinDeadline = remainingNanos() > 0L
            result = token.succeeded && shutdownObserved && withinDeadline
            return result
        } finally {
            synchronized(lock) {
                if (shutdownObserved) {
                    context = null
                    lastStopResult = result
                }
                stopInProgress = false
                lock.notifyAll()
            }
        }
    }

    private fun createConfiguration(configuration: Configuration, testSinks: List<Appender>?): RuntimeConfiguration {
        val layout = PatternLayout.newBuilder()
            .withPattern("%d{ISO8601} %-5level %logger - %message %X%n")
            .withConfiguration(configuration)
            .build()
        val sinks = testSinks ?: listOf(ConsoleAppender.newBuilder()
            .setName("HOST_CONSOLE")
            .setTarget(ConsoleAppender.Target.SYSTEM_OUT)
            .setFollow(true)
            .setLayout(layout)
            .build())
        val outputs = sinks.mapIndexed { index, sink ->
            val name = if (testSinks == null) "HOST_CONSOLE_DRAIN" else "${sink.name}_DRAIN_$index"
            DrainAwareAppender(name, sink)
        }
        val sinkQueues = outputs.mapIndexed { index, output ->
            val name = if (testSinks == null) "HOST_CONSOLE_QUEUE" else "${sinks[index].name}_QUEUE_$index"
            asyncAppender(configuration, name, listOf(output.name))
        }
        return RuntimeConfiguration(sinks, outputs, sinkQueues)
    }

    private fun asyncAppender(configuration: Configuration, name: String, downstream: List<String>): AsyncAppender =
        AsyncAppender.newBuilder()
            .setName(name)
            .setConfiguration(configuration)
            .setAppenderRefs(downstream.map { AppenderRef.createAppenderRef(it, null, null) }.toTypedArray())
            .setBlocking(true)
            .setShutdownTimeout(10)
            .setBufferSize(256)
            .build()
}

private data class RuntimeConfiguration(
    val sinks: List<Appender>,
    val outputs: List<DrainAwareAppender>,
    val sinkQueues: List<AsyncAppender>,
) {
    val appenders: List<Appender> = sinks + outputs + sinkQueues
}

internal object Log4jRuntimeTestSupport {
    fun startWithSinks(sinks: List<Appender>) {
        Log4jRuntime.startPipelineForTest(sinks)
    }

    fun reset() {
        Log4jRuntime.resetForTest()
    }
}

private fun <T : org.apache.logging.log4j.core.Appender> T.startIfNeeded(): T {
    if (!isStarted) start()
    return this
}

internal class DrainToken(private val expected: Set<String>) : Message {
    private val completed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val failed = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    private val remaining = CountDownLatch(expected.size)
    val result = CompletableDeferred<Pair<Boolean, List<String>>>()

    fun acknowledge(appenderName: String) {
        if (appenderName in expected && completed.add(appenderName)) {
            remaining.countDown()
            completeIfReady()
        }
    }

    fun fail(appenderName: String) {
        if (appenderName in expected && completed.add(appenderName)) {
            failed.add(appenderName)
            remaining.countDown()
            completeIfReady()
        }
    }

    val succeeded: Boolean get() = failed.isEmpty() && completed.containsAll(expected)

    fun failedSinks(): List<String> = failed.toList().sorted()

    private fun completeIfReady() {
        if (completed.containsAll(expected)) result.complete(succeeded to failedSinks())
    }

    fun await(timeoutNanos: Long): Boolean {
        if (timeoutNanos <= 0L) return false
        return try {
            remaining.await(timeoutNanos, TimeUnit.NANOSECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
    }

    override fun getFormattedMessage(): String = ""
    override fun getFormat(): String = ""
    override fun getParameters(): Array<Any> = emptyArray()
    override fun getThrowable(): Throwable? = null
}

internal class DrainAwareAppender(
    name: String,
    private val delegate: Appender,
) : org.apache.logging.log4j.core.appender.AbstractAppender(name, null, null, true, emptyArray()) {
    private val failed = AtomicBoolean(false)

    override fun append(event: LogEvent) {
        val token = event.message as? DrainToken
        if (token != null) {
            if (failed.get()) {
                token.fail(name)
            } else {
                try {
                    (delegate as? DrainBarrierAwareAppender)?.onDrainBarrier(event)
                    token.acknowledge(name)
                } catch (_: Throwable) {
                    token.fail(name)
                }
            }
            return
        }
        // Lifecycle markers must still reach an output after a failed write so it can close resources.
        try {
            delegate.append(event)
        } catch (_: Throwable) {
            failed.set(true)
        }
    }

    override fun start() {
        super.start()
    }

}

/** Optional sink-specific flush action performed after its ordered queue reaches a barrier. */
internal fun interface DrainBarrierAwareAppender {
    fun onDrainBarrier(event: LogEvent)
}
