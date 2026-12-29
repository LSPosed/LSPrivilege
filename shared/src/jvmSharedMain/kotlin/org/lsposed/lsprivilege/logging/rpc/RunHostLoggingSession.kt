package org.lsposed.lsprivilege.logging.rpc

import java.io.PrintWriter
import java.io.StringWriter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.apache.logging.log4j.Level
import org.apache.logging.log4j.MarkerManager
import org.apache.logging.log4j.ThreadContext
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.appender.AbstractAppender
import org.apache.logging.log4j.message.ParameterizedMessageFactory
import org.lsposed.lsprivilege.logging.runtime.IsolatedLog4jContext

/** Flushes worker logs before orderly EOS, or reports the existing worker-log-loss barrier. */
internal suspend fun awaitFinalLogBarrier(
    timeoutMillis: Long,
    awaitBarrier: suspend () -> BarrierResult,
    markIncomplete: () -> Unit,
): Boolean {
    require(timeoutMillis > 0)

    suspend fun attempt(): BarrierResult? = try {
        withTimeoutOrNull(timeoutMillis) { awaitBarrier() }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    if (attempt()?.complete == true) return true

    markIncomplete()
    val notice = attempt() ?: return false
    return !notice.complete && "worker-log-loss" in notice.failedSinks
}
/** Worker side of one run-local logging call; excess records mark the final barrier incomplete. */
internal class RunHostLoggingSession(
    private val identity: RunLoggingIdentity,
) : AutoCloseable {
    // Records are capped at 8 KiB by LogRecord; the queue retains at most 2 MiB of record text.
    private val outbound = Channel<WorkerLogItem>(256)
    private val barrierLock = Mutex()
    private val barrierIds = AtomicLong()
    private val waiters = ConcurrentHashMap<Long, CompletableDeferred<BarrierResult>>()
    private val closed = java.util.concurrent.atomic.AtomicBoolean(false)
    private val localLoss = AtomicBoolean(false)

    val appender: RunHostLogAppender = RunHostLogAppender(identity, outbound, ::recordLocalLoss)
    private val loggerContext = IsolatedLog4jContext.start("run-host-${identity.runId}", listOf(appender))

    fun logger(name: String): org.apache.logging.log4j.Logger = loggerContext.logger(name)

    val service: RunHostLoggingRpc = object : RunHostLoggingRpc {
        override fun connect(
            identity: RunLoggingIdentity,
            hostReplies: Flow<BarrierResult>,
        ): Flow<WorkerLogItem> = channelFlow {
            require(identity == this@RunHostLoggingSession.identity) { "logging RPC identity mismatch" }
            val replyJob = launch {
                hostReplies.collect { result ->
                    waiters.remove(result.id)?.complete(result)
                }
            }
            try {
                for (item in outbound) send(item)
            } finally {
                replyJob.cancel()
                this@RunHostLoggingSession.close()
            }
        }
    }

    suspend fun awaitFlushed(): BarrierResult = barrierLock.withLock {
        val id = barrierIds.incrementAndGet()
        val waiter = CompletableDeferred<BarrierResult>()
        waiters[id] = waiter
        try {
            check(!closed.get()) { "logging session is closed" }
            outbound.send(WorkerLogItem.Barrier(BarrierRequest(id, workerLogIncomplete = localLoss.get())))
            val host = waiter.await()
            if (localLoss.get()) host.copy(complete = false, failedSinks = (host.failedSinks + "worker-log-loss").distinct())
            else host
        } finally {
            // Cancelling this waiter never withdraws the already queued barrier.
            waiters.remove(id, waiter)
        }
    }

    override fun close() {
        if (!closed.compareAndSet(false, true)) return
        loggerContext.close(10, java.util.concurrent.TimeUnit.SECONDS)
        outbound.close()
        waiters.values.forEach { it.completeExceptionally(IllegalStateException("logging session closed")) }
        waiters.clear()
    }

    internal fun recordLocalLoss() { localLoss.set(true) }

    internal val isClosed: Boolean get() = closed.get()

    internal val hasLocalLoss: Boolean get() = localLoss.get()
}

internal class RunHostLogAppender(
    private val identity: RunLoggingIdentity,
    private val output: SendChannel<WorkerLogItem>,
    private val onLoss: () -> Unit,
) : AbstractAppender("RUN_HOST_LOG_RPC", null, null, true, emptyArray()) {
    override fun append(event: LogEvent) {
        if (!isStarted) return
        val capture = runCatching { LogRecordCapture.capture(event, identity) }
            .getOrElse {
                onLoss()
                return
            }
        if (capture.truncated) onLoss()
        if (output.trySend(WorkerLogItem.Record(capture.record)).isFailure) onLoss()
    }
}

/** App side reader: record delivery is quick; a barrier drains every App product sink. */
class RunHostLoggingReader(
    private val identity: RunLoggingIdentity,
    private val replies: SendChannel<BarrierResult>,
    private val readRecord: suspend (RunLoggingIdentity, LogRecord) -> Unit,
    private val enqueueProductBarrier: (RunLoggingIdentity) -> Deferred<BarrierDrainResult>,
    private val onIncomplete: suspend (String) -> Unit = {},
) {
    suspend fun collect(items: Flow<WorkerLogItem>) {
        try {
            coroutineScope {
            items.collect { item ->
                when (item) {
                    is WorkerLogItem.Record -> try {
                        readRecord(identity, item.value)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Throwable) {
                        onIncomplete("app-record-replay-${failure::class.java.simpleName}")
                    }
                    is WorkerLogItem.Barrier -> {
                        val drain = enqueueProductBarrier(identity)
                        run {
                            val drained = drain.await()
                            val failures = buildList {
                                addAll(drained.failedSinks)
                                if (item.value.workerLogIncomplete) add("worker-log-loss")
                            }.distinct()
                            if (failures.isNotEmpty() || !drained.complete) onIncomplete(failures.joinToString().ifEmpty { "app-sink-incomplete" })
                            replies.send(BarrierResult(item.value.id, drained.complete && failures.isEmpty(), failures))
                        }
                    }
                }
            }
            }
        } finally {
            replies.close()
        }
    }
}

data class BarrierDrainResult(val complete: Boolean, val failedSinks: List<String> = emptyList())

private object LogRecordCapture {
    private const val ORIGIN_CONTEXT_KEY = "lsprivilege.run.origin"

    data class Captured(val record: LogRecord, val truncated: Boolean)

    fun capture(event: LogEvent, identity: RunLoggingIdentity): Captured {
        var truncated = false
        fun bounded(value: String?, maxBytes: Int): String? {
            if (value == null) return null
            val result = value.takeUtf8Bytes(maxBytes)
            if (result.length != value.length) truncated = true
            return result
        }

        val rawContext = event.contextData.toMap().entries.associate { it.key.toString() to it.value.toString() }
        val rawCategory = rawContext[ORIGIN_CONTEXT_KEY]
        val category = rawCategory?.let(::sourceCategory)
        if (rawCategory != null && category == null) truncated = true
        val sourceCategory = category ?: "KOTLIN"
        val context = linkedMapOf(
            "lsprivilege.run.id" to identity.runId.takeUtf8Bytes(128),
            "lsprivilege.run.generation" to identity.generation.toString(),
            ORIGIN_CONTEXT_KEY to sourceCategory,
        )
        var contextBudget = 1_024 - context.entries.sumOf { it.key.encodeToByteArray().size + it.value.encodeToByteArray().size }
        rawContext.entries.asSequence()
            .filter { it.key !in context }
            .take(21)
            .forEach { (rawKey, rawValue) ->
                if (contextBudget <= 0) {
                    truncated = true
                    return@forEach
                }
                val key = rawKey.takeUtf8Bytes(minOf(96, contextBudget))
                val value = rawValue.takeUtf8Bytes(minOf(256, contextBudget - key.encodeToByteArray().size))
                if (key.isBlank() || value.isEmpty()) {
                    truncated = true
                    return@forEach
                }
                if (key.length != rawKey.length || value.length != rawValue.length) truncated = true
                val used = key.encodeToByteArray().size + value.encodeToByteArray().size
                context[key] = value
                contextBudget -= used
            }
        if (rawContext.size > context.size) truncated = true
        val throwable = event.thrown?.let { value ->
            StringWriter().also { value.printStackTrace(PrintWriter(it)) }.toString()
        }
        val record = LogRecord(
            loggerName = bounded(requireNotNull(event.loggerName), 256).orEmpty().ifBlank { "unknown" },
            level = event.level.name().takeIf { it in setOf("TRACE", "DEBUG", "INFO", "WARN", "ERROR", "FATAL") } ?: "INFO",
            sourceCategory = sourceCategory,
            message = bounded(event.message.formattedMessage, 4_096).orEmpty(),
            marker = bounded(event.marker?.name, 128),
            context = context,
            throwable = bounded(throwable, 2_048),
            truncated = truncated,
        )
        return Captured(record, truncated)
    }

    private fun sourceCategory(value: String): String? = when (value) {
        "1", "KOTLIN" -> "KOTLIN"
        "2", "NATIVE" -> "NATIVE"
        "3", "SHELL" -> "SHELL"
        else -> null
    }

    private fun String.takeUtf8Bytes(maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        var index = 0
        var bytes = 0
        while (index < length) {
            val codePoint = codePointAt(index)
            val width = when {
                codePoint <= 0x7f -> 1
                codePoint <= 0x7ff -> 2
                codePoint <= 0xffff -> 3
                else -> 4
            }
            if (bytes + width > maxBytes) break
            bytes += width
            index += Character.charCount(codePoint)
        }
        return substring(0, index)
    }
}

/** Replays a remote event without changing shared MarkerManager parent graphs. */
 fun replayRemoteLog(
    identity: RunLoggingIdentity,
    record: LogRecord,
    logger: org.apache.logging.log4j.Logger,
) {
    val previous = ThreadContext.getImmutableContext()
    try {
        ThreadContext.clearMap()
        ThreadContext.putAll(record.context)
        ThreadContext.put("lsprivilege.run.id", identity.runId)
        ThreadContext.put("lsprivilege.run.generation", identity.generation.toString())
        ThreadContext.put("lsprivilege.run.origin", when (record.sourceCategory) {
            "NATIVE" -> "2"
            "SHELL" -> "3"
            else -> "1"
        })
        val marker = record.marker?.let(MarkerManager::getMarker)
        val core = logger as? org.apache.logging.log4j.core.Logger
            ?: error("App logger must be a Log4j2 core logger")
        core.logMessage(
            "org.lsposed.lsprivilege.logging.rpc.RunHostLoggingReader",
            Level.getLevel(record.level) ?: Level.INFO,
            marker,
            ParameterizedMessageFactory.INSTANCE.newMessage(
                record.throwable?.let { "${record.message}\n$it" } ?: record.message,
            ),
            null,
        )
    } finally {
        ThreadContext.clearMap()
        ThreadContext.putAll(previous)
    }
}

internal fun CoroutineScope.launchRunHostLoggingReader(
    identity: RunLoggingIdentity,
    items: Flow<WorkerLogItem>,
    replies: SendChannel<BarrierResult>,
    loggerProvider: (String) -> org.apache.logging.log4j.Logger,
    enqueueProductBarrier: (RunLoggingIdentity) -> Deferred<BarrierDrainResult>,
): Job = launch {
    RunHostLoggingReader(
        identity = identity,
        replies = replies,
        readRecord = { run, record -> replayRemoteLog(run, record, loggerProvider(record.loggerName)) },
        enqueueProductBarrier = enqueueProductBarrier,
    ).collect(items)
}
