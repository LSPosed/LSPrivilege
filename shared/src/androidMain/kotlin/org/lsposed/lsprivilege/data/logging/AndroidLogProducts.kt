package org.lsposed.lsprivilege.data.logging

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import org.lsposed.lsprivilege.core.log.RunIdentity
import org.lsposed.lsprivilege.core.log.RunLoggingRequest
import org.lsposed.lsprivilege.core.log.RunLoggingSessionFactory
import org.lsposed.lsprivilege.core.log.RunLoggingSessionHandle
import org.lsposed.lsprivilege.core.log.RunLoggingContext
import org.lsposed.lsprivilege.core.log.RunSessionProjection
import org.lsposed.lsprivilege.domain.settings.TerminalLogLevel
import org.lsposed.lsprivilege.logging.runtime.DrainToken
import org.lsposed.lsprivilege.logging.runtime.DrainBarrierAwareAppender
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CompletableDeferred
import org.apache.logging.log4j.Level
import org.apache.logging.log4j.ThreadContext
import org.apache.logging.log4j.core.Appender
import org.apache.logging.log4j.core.LogEvent
import org.apache.logging.log4j.core.appender.AbstractAppender
import org.apache.logging.log4j.message.Message

/** Frozen output settings captured only after an execution lease has been accepted. */
internal data class RunLogOutputConfig(
    val identity: RunIdentity,
    val backendKey: String,
    val minimumLevel: TerminalLogLevel,
    val showTimestamp: Boolean,
    val automaticExport: Boolean,
    val exportLocation: String,
)

internal sealed interface MediaStoreOutputCompletion {
    data class Completed(val uri: android.net.Uri, val byteLength: Long) : MediaStoreOutputCompletion
    data class Failed(val reason: String) : MediaStoreOutputCompletion
}

internal interface MediaStoreGateway {
    fun insert(displayName: String, relativePath: String): android.net.Uri?
    fun openOutput(uri: android.net.Uri): OutputStream?
    fun publish(uri: android.net.Uri): Int
    fun delete(uri: android.net.Uri): Int
}

private class AndroidMediaStoreGateway(context: Context) : MediaStoreGateway {
    private val resolver = context.contentResolver

    override fun insert(displayName: String, relativePath: String): android.net.Uri? {
        check(Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) { "automatic log export requires MediaStore RELATIVE_PATH" }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
            put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
    }

    override fun openOutput(uri: android.net.Uri): OutputStream? = resolver.openOutputStream(uri, "w")

    override fun publish(uri: android.net.Uri): Int {
        val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        return resolver.update(uri, values, null, null)
    }

    override fun delete(uri: android.net.Uri): Int = resolver.delete(uri, null, null)
}

/** Stable prefix copied by share and diagnostic consumers after the run-file appender flushes. */
data class RunPrivatePrefix(val file: File, val byteLength: Long)

/** Marker events pass through the same Log4j2 chain but never become product rows. */
internal sealed interface RunLogLifecycle : Message {
    data object Start : RunLogLifecycle
    data object ClearUi : RunLogLifecycle
    data class PrefixBarrier(val result: CompletableDeferred<RunPrivatePrefix?>) : RunLogLifecycle
    data object End : RunLogLifecycle

    @Suppress("OVERRIDE_DEPRECATION")
    override fun getFormattedMessage(): String = ""
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getFormat(): String = ""
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getParameters(): Array<Any> = emptyArray()
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getThrowable(): Throwable? = null
}

/** Per-output session table; it contains no event queue or event transformation. */
internal class RunLogOutputRegistry {
    private val configurations = ConcurrentHashMap<RunIdentity, RunLogOutputConfig>()
    private val pendingEnds = ConcurrentHashMap<RunIdentity, MutableSet<String>>()
    private val closing = ConcurrentHashMap.newKeySet<RunIdentity>()
    private val mediaCompletions = ConcurrentHashMap<RunIdentity, CompletableDeferred<MediaStoreOutputCompletion>>()

    fun register(config: RunLogOutputConfig): CompletableDeferred<MediaStoreOutputCompletion>? {
        check(configurations.putIfAbsent(config.identity, config) == null) { "run logging identity is already open" }
        pendingEnds[config.identity] = ConcurrentHashMap.newKeySet<String>()
        val completion = if (config.automaticExport) CompletableDeferred<MediaStoreOutputCompletion>() else null
        completion?.let { mediaCompletions[config.identity] = it }
        return completion
    }

    fun completeMedia(identity: RunIdentity, completion: MediaStoreOutputCompletion) {
        mediaCompletions.remove(identity)?.complete(completion)
    }

    fun config(event: LogEvent): RunLogOutputConfig? = identity(event)?.let(configurations::get)

    fun configFor(identity: RunIdentity): RunLogOutputConfig? = configurations[identity]

    fun requestEnd(identity: RunIdentity) { closing.add(identity) }

    fun endingIdentities(): List<RunIdentity> = closing.toList()

    fun outputEnded(identity: RunIdentity, output: String) {
        val ended = pendingEnds[identity] ?: return
        if (ended.add(output) && ended.size == 3) {
            closing.remove(identity)
            pendingEnds.remove(identity)
            configurations.remove(identity)
        }
    }

    fun identity(event: LogEvent): RunIdentity? {
        val data = event.contextData.toMap()
        return RunIdentity(
            runId = data[RunLoggingContext.RUN_ID] ?: return null,
            generation = data[RunLoggingContext.GENERATION]?.toLongOrNull() ?: return null,
        )
    }
}

/** Creates output-specific appenders, each of which receives its own Log4j2 worker queue. */
class AndroidLogProducts internal constructor(
    private val applicationContext: Context,
    val projection: RunSessionProjection,
    private val mediaStoreGateway: MediaStoreGateway,
) : RunLoggingSessionFactory {
    constructor(context: Context, projection: RunSessionProjection = RunSessionProjection()) : this(
        context.applicationContext,
        projection,
        AndroidMediaStoreGateway(context.applicationContext),
    )

    private val registry = RunLogOutputRegistry()
    private val privateRunAppender = PrivateRunFileAppender(applicationContext, registry)
    private val mediaStoreAppender = AutomaticMediaStoreAppender(mediaStoreGateway, registry)
    private val projectionAppender = RunUiProjectionAppender(projection, registry)
    @Volatile private var latestSession: RunLoggingSession? = null

    /** Product appender topology, configured once before any Host or SDK logger is acquired. */
    fun appenders(): List<Appender> = listOf(
        ApplicationPrivateFileAppender(applicationContext, registry),
        privateRunAppender,
        mediaStoreAppender,
        projectionAppender,
        AndroidLogcatAppender(registry),
    )

    /** Registers one accepted run and posts its start marker before any producer can log. */
    override fun openRun(request: RunLoggingRequest, context: org.lsposed.lsprivilege.domain.run.RunSessionState): RunLoggingSession {
        val mediaCompletion = registry.register(request.toOutputConfig())
        val session = RunLoggingSession(
            request.identity,
            request.backendKey,
            request.minimumLevel,
            SystemClock.elapsedRealtime(),
            mediaCompletion,
            { registry.requestEnd(request.identity) },
        )
        latestSession = session
        projection.beginRun(context, request.identity)
        try { session.post(RunLogLifecycle.Start) }
        catch (failure: Throwable) {
            runCatching(session::close).exceptionOrNull()?.let(failure::addSuppressed)
            throw failure
        }
        return session
    }

    /** Requests the private run appender's ordered, flushed stable prefix. */
    suspend fun privatePrefix(session: RunLoggingSession): RunPrivatePrefix? =
        session.awaitPrefix()

    /** Awaits only the independent MediaStore worker after the session End marker. */
    internal suspend fun awaitMediaStoreCompletion(session: RunLoggingSession): MediaStoreOutputCompletion? =
        session.awaitMediaStoreCompletion()

    /** Current run's stable private prefix, if its private-file output completed successfully. */
    suspend fun latestPrivatePrefix(): RunPrivatePrefix? = latestSession?.awaitPrefix()

    /** Clear the visible run through the same ordered Log4j2 chain. */
    override fun clearVisibleRun() {
        latestSession?.clearUi() ?: projection.clear()
    }

    /** Queues end after all earlier accepted run events; output workers close independently. */
    fun closeRun(session: RunLoggingSession) {
        session.close()
    }

    companion object {
        @Volatile private var processProducts: AndroidLogProducts? = null

        /** One configured output topology is shared by the sole App composition root. */
        fun forApplication(context: Context): AndroidLogProducts = processProducts ?: synchronized(this) {
            processProducts ?: AndroidLogProducts(context.applicationContext).also { processProducts = it }
        }
    }
}

/** Context-bearing run handle. It queues lifecycle markers without waiting on output I/O. */
class RunLoggingSession internal constructor(
    override val identity: RunIdentity,
    private val backendKey: String,
    private val minimumLevel: TerminalLogLevel,
    private val startedAtElapsedMs: Long,
    private val mediaStoreCompletion: CompletableDeferred<MediaStoreOutputCompletion>?,
    private val requestEnd: () -> Unit,
) : RunLoggingSessionHandle {
    private val closed = AtomicBoolean(false)
    private val logger = org.lsposed.lsprivilege.logging.runtime.Log4jRuntime.getLogger("lsprivilege.run.lifecycle")

    /** Executes logger calls with this accepted run identity and restores prior thread context. */
    override fun <T> withContext(origin: Int?, sourceElapsedMs: Long?, action: () -> T): T {
        check(!closed.get()) { "run logging session is closed" }
        val keys = listOf(
            RunLoggingContext.RUN_ID,
            RunLoggingContext.GENERATION,
            RunLoggingContext.ORIGIN,
            RunLoggingContext.ELAPSED_MS,
            RunLoggingContext.SOURCE_ELAPSED_MS,
            RunLoggingContext.BACKEND,
            RunLoggingContext.MINIMUM_LEVEL,
        )
        val previous = keys.associateWith(ThreadContext::get)
        ThreadContext.put(RunLoggingContext.RUN_ID, identity.runId)
        ThreadContext.put(RunLoggingContext.GENERATION, identity.generation.toString())
        ThreadContext.put(RunLoggingContext.BACKEND, backendKey)
        ThreadContext.put(RunLoggingContext.MINIMUM_LEVEL, minimumLevel.name)
        ThreadContext.put(
            RunLoggingContext.ELAPSED_MS,
            (SystemClock.elapsedRealtime() - startedAtElapsedMs).coerceAtLeast(0L).toString(),
        )
        if (origin == null) ThreadContext.remove(RunLoggingContext.ORIGIN)
        else ThreadContext.put(RunLoggingContext.ORIGIN, origin.toString())
        if (sourceElapsedMs == null) ThreadContext.remove(RunLoggingContext.SOURCE_ELAPSED_MS)
        else ThreadContext.put(RunLoggingContext.SOURCE_ELAPSED_MS, sourceElapsedMs.toString())
        return try {
            action()
        } finally {
            keys.forEach { key ->
                val value = previous.getValue(key)
                if (value == null) ThreadContext.remove(key) else ThreadContext.put(key, value)
            }
        }
    }

    internal fun post(message: Message) {
        withContext { logger.log(Level.INFO, message) }
    }

    internal fun clearUi() {
        withLifecycleContext { logger.log(Level.INFO, RunLogLifecycle.ClearUi) }
    }

    internal suspend fun awaitPrefix(): RunPrivatePrefix? {
        val result = CompletableDeferred<RunPrivatePrefix?>()
        kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
            withLifecycleContext { logger.log(Level.INFO, RunLogLifecycle.PrefixBarrier(result)) }
        }
        return result.await()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) {
            requestEnd()
            withLifecycleContext { logger.log(Level.INFO, RunLogLifecycle.End) }
        }
    }

    internal suspend fun awaitMediaStoreCompletion(): MediaStoreOutputCompletion? = mediaStoreCompletion?.await()

    private fun withLifecycleContext(action: () -> Unit) {
        val keys = listOf(
            RunLoggingContext.RUN_ID,
            RunLoggingContext.GENERATION,
            RunLoggingContext.BACKEND,
            RunLoggingContext.ELAPSED_MS,
            RunLoggingContext.MINIMUM_LEVEL,
        )
        val previous = keys.associateWith(ThreadContext::get)
        ThreadContext.put(RunLoggingContext.RUN_ID, identity.runId)
        ThreadContext.put(RunLoggingContext.GENERATION, identity.generation.toString())
        ThreadContext.put(RunLoggingContext.BACKEND, backendKey)
        ThreadContext.put(RunLoggingContext.ELAPSED_MS, (SystemClock.elapsedRealtime() - startedAtElapsedMs).coerceAtLeast(0L).toString())
        ThreadContext.put(RunLoggingContext.MINIMUM_LEVEL, minimumLevel.name)
        try {
            action()
        } finally {
            keys.forEach { key ->
                val value = previous.getValue(key)
                if (value == null) ThreadContext.remove(key) else ThreadContext.put(key, value)
            }
        }
    }
}

private fun RunLoggingRequest.toOutputConfig() = RunLogOutputConfig(
    identity, backendKey, minimumLevel, showTimestamp, automaticExport, exportLocation,
)

private fun TerminalLogLevel.toLogLevel(): org.lsposed.lsprivilege.domain.run.LogLevel = when (this) {
    TerminalLogLevel.Verbose -> org.lsposed.lsprivilege.domain.run.LogLevel.Verbose
    TerminalLogLevel.Debug -> org.lsposed.lsprivilege.domain.run.LogLevel.Debug
    TerminalLogLevel.Info -> org.lsposed.lsprivilege.domain.run.LogLevel.Info
    TerminalLogLevel.Warn -> org.lsposed.lsprivilege.domain.run.LogLevel.Warn
    TerminalLogLevel.Error -> org.lsposed.lsprivilege.domain.run.LogLevel.Error
}

private class RunUiProjectionAppender(
    private val projection: RunSessionProjection,
    private val registry: RunLogOutputRegistry,
) : AbstractAppender("RUN_UI", null, null, true, emptyArray()), DrainBarrierAwareAppender {
    override fun append(event: LogEvent) {
        if (event.message is DrainToken) return
        try {
            when (event.message) {
                RunLogLifecycle.ClearUi -> projection.clear()
                RunLogLifecycle.End -> registry.outputEnded(registry.identity(event) ?: return, name)
                is RunLogLifecycle -> Unit
                else -> if (registry.config(event)?.let { event.isEnabled(it.minimumLevel) } == true) projection.accept(event)
            }
        } finally {
            finishClosing(event)
        }
    }
    override fun onDrainBarrier(event: LogEvent) = finishClosing(event)
    private fun finishClosing(event: LogEvent) {
        if (event.isEndOfBatch) registry.endingIdentities().forEach { registry.outputEnded(it, name) }
    }
}

private class ApplicationPrivateFileAppender(
    context: Context,
    private val registry: RunLogOutputRegistry,
) : AbstractAppender("APP_PRIVATE_FILE", null, null, true, emptyArray()) {
    private val file = File(context.filesDir, "logs/lsprivilege-app.log")
    private var output: OutputStream? = null

    override fun append(event: LogEvent) {
        if (event.message is RunLogLifecycle || !event.isEnabled(registry.config(event)?.minimumLevel)) return
        runCatching {
            val stream = output ?: FileOutputStream(file.also {
                val directory = it.parentFile
                check(directory != null && (directory.isDirectory || directory.mkdirs()))
            }, true)
                .buffered().also { output = it }
            stream.write(encode(event, registry.config(event)?.showTimestamp ?: true))
            stream.flush()
        }.onFailure { error -> reportOutputFailure("application private log write failed", error) }
    }

    override fun stop() {
        runCatching { output?.flush(); output?.close() }
        output = null
        super.stop()
    }
}

private class PrivateRunFileAppender(
    context: Context,
    private val registry: RunLogOutputRegistry,
) : AbstractAppender("RUN_PRIVATE_FILE", null, null, true, emptyArray()), DrainBarrierAwareAppender {
    private val root = File(context.filesDir, "logs/runs")
    private val opened = ConcurrentHashMap<RunIdentity, RunFile>()
    private val failed = ConcurrentHashMap.newKeySet<RunIdentity>()
    @Volatile private var completed: Pair<RunIdentity, RunPrivatePrefix>? = null

    override fun append(event: LogEvent) {
        if (event.message is DrainToken) return
        try {
            val identity = registry.identity(event) ?: return
            when (val message = event.message) {
                RunLogLifecycle.Start -> open(identity)
                RunLogLifecycle.ClearUi -> Unit
                RunLogLifecycle.End -> close(identity)
                is RunLogLifecycle.PrefixBarrier -> message.result.complete(prefix(identity))
                else -> {
                    val config = registry.config(event) ?: return
                    if (!event.isEnabled(config.minimumLevel) || identity in failed) return
                    runCatching { opened[identity]?.write(encode(event, config.showTimestamp)) }
                        .onFailure { error -> failed.add(identity); reportOutputFailure("run private log write failed", error) }
                }
            }
        } finally {
            finishClosing(event)
        }
    }

    override fun onDrainBarrier(event: LogEvent) {
        try {
            val identity = registry.identity(event) ?: return
            check(identity !in failed) { "run private log is incomplete" }
            opened[identity]?.force()
        } finally { finishClosing(event) }
    }

    private fun finishClosing(event: LogEvent) {
        if (event.isEndOfBatch) registry.endingIdentities().forEach(::close)
    }

    private fun open(identity: RunIdentity) {
        val config = registry.configFor(identity) ?: return
        runCatching {
            completed = null
            check(root.isDirectory || root.mkdirs())
            val file = File(root, "g${identity.generation}-${safeName(identity.runId)}.log")
            opened[identity] = RunFile(file, FileOutputStream(file, false))
        }.onFailure { error -> failed.add(identity); reportOutputFailure("run private log open failed", error) }
    }

    private fun prefix(identity: RunIdentity): RunPrivatePrefix? = runCatching {
        check(identity !in failed) { "run private log is incomplete" }
        val output = opened[identity]
        if (output == null) completed?.takeIf { it.first == identity }?.second
        else {
            output.flush()
            RunPrivatePrefix(output.file, output.file.length())
        }
    }.getOrNull()

    private fun close(identity: RunIdentity) {
        runCatching {
            opened.remove(identity)?.also(RunFile::close)?.let { file ->
                if (identity !in failed) completed = identity to RunPrivatePrefix(file.file, file.file.length())
            }
        }
            .onFailure { error -> reportOutputFailure("run private log close failed", error) }
        failed.remove(identity)
        registry.outputEnded(identity, name)
    }
}

private class AutomaticMediaStoreAppender(
    private val gateway: MediaStoreGateway,
    private val registry: RunLogOutputRegistry,
) : AbstractAppender("RUN_MEDIA_STORE", null, null, true, emptyArray()), DrainBarrierAwareAppender {
    private val outputs = ConcurrentHashMap<RunIdentity, MediaOutput>()

    override fun append(event: LogEvent) {
        if (event.message is DrainToken) return
        try {
            val identity = registry.identity(event) ?: return
            when (val message = event.message) {
                RunLogLifecycle.Start -> open(identity)
                RunLogLifecycle.End -> {
                    close(identity)
                    registry.outputEnded(identity, name)
                }
                else -> {
                    if (message is RunLogLifecycle) return
                    val config = registry.config(event) ?: return
                    if (!config.automaticExport || !event.isEnabled(config.minimumLevel)) return
                    runCatching { outputs[identity]?.write(encode(event, config.showTimestamp)) }
                        .onFailure { error -> fail(identity, error, "MediaStore log write failed") }
                }
            }
        } finally {
            finishClosing(event)
        }
    }

    override fun onDrainBarrier(event: LogEvent) {
        try { registry.identity(event)?.let { outputs[it]?.flush() } } finally { finishClosing(event) }
    }

    private fun finishClosing(event: LogEvent) {
        if (event.isEndOfBatch) registry.endingIdentities().forEach {
            close(it)
            registry.outputEnded(it, name)
        }
    }

    private fun open(identity: RunIdentity) {
        val config = registry.configFor(identity) ?: return
        if (!config.automaticExport) return
        var inserted: android.net.Uri? = null
        runCatching {
            val uri = checkNotNull(gateway.insert(
                "lsprivilege-run-${safeName(identity.runId)}-g${identity.generation}.log",
                exportPath(config.exportLocation),
            )) { "MediaStore insert returned no URI" }
            inserted = uri
            val stream = checkNotNull(gateway.openOutput(uri)) { "MediaStore output stream could not be opened" }
            outputs[identity] = MediaOutput(uri, stream)
        }.onFailure { error ->
            inserted?.let { uri -> runCatching { gateway.delete(uri) } }
            registry.completeMedia(identity, MediaStoreOutputCompletion.Failed(error.message ?: error.javaClass.simpleName))
            reportOutputFailure("MediaStore log open failed", error)
        }
    }

    private fun close(identity: RunIdentity) {
        val output = outputs.remove(identity)
        if (output == null) {
            registry.completeMedia(identity, MediaStoreOutputCompletion.Failed("MediaStore output was not opened"))
            return
        }
        runCatching {
            output.close()
            check(gateway.publish(output.uri) == 1) { "MediaStore row did not transition out of pending state" }
            registry.completeMedia(identity, MediaStoreOutputCompletion.Completed(output.uri, output.byteLength))
        }.onFailure { error ->
            fail(output.uri, identity, error, "MediaStore log close failed")
        }
    }

    private fun fail(identity: RunIdentity, error: Throwable, detail: String) {
        val output = outputs.remove(identity)
        runCatching { output?.close() }
        fail(output?.uri, identity, error, detail)
    }

    private fun fail(uri: android.net.Uri?, identity: RunIdentity, error: Throwable, detail: String) {
        uri?.let { runCatching { gateway.delete(it) } }
        registry.completeMedia(identity, MediaStoreOutputCompletion.Failed(error.message ?: error.javaClass.simpleName))
        reportOutputFailure(detail, error)
    }
}

private class AndroidLogcatAppender(private val registry: RunLogOutputRegistry) :
    AbstractAppender("ANDROID_LOGCAT", null, null, true, emptyArray()) {
    override fun append(event: LogEvent) {
        if (event.message is DrainToken) return
        if (event.message is RunLogLifecycle || !event.isEnabled(registry.config(event)?.minimumLevel)) return
        val priority = when (event.level) {
            Level.TRACE -> Log.VERBOSE
            Level.DEBUG -> Log.DEBUG
            Level.INFO -> Log.INFO
            Level.WARN -> Log.WARN
            else -> Log.ERROR
        }
        Log.println(priority, event.loggerName?.takeLast(23) ?: "LSPrivilege", event.message.formattedMessage)
    }
}

private class RunFile(val file: File, private val fileOutput: FileOutputStream) : AutoCloseable {
    private val output = BufferedOutputStream(fileOutput)
    fun write(bytes: ByteArray) = output.write(bytes)
    fun flush() = output.flush()
    fun force() {
        output.flush()
        fileOutput.fd.sync()
    }
    override fun close() { force(); output.close() }
}

private class MediaOutput(val uri: android.net.Uri, private val output: OutputStream) : AutoCloseable {
    var byteLength: Long = 0L
        private set

    fun write(bytes: ByteArray) {
        output.write(bytes)
        byteLength += bytes.size
    }
    fun flush() = output.flush()
    override fun close() { output.flush(); output.close() }
}

private fun LogEvent.isEnabled(minimum: TerminalLogLevel?): Boolean {
    val threshold = when (minimum) {
        TerminalLogLevel.Verbose -> Level.TRACE
        TerminalLogLevel.Debug -> Level.DEBUG
        TerminalLogLevel.Info, null -> Level.INFO
        TerminalLogLevel.Warn -> Level.WARN
        TerminalLogLevel.Error -> Level.ERROR
    }
    return level.isMoreSpecificThan(threshold)
}

private fun encode(event: LogEvent, showTimestamp: Boolean): ByteArray {
    val timestamp = if (showTimestamp) {
        TIMESTAMP.format(Instant.ofEpochMilli(event.timeMillis).atZone(ZoneId.systemDefault())) + " "
    } else ""
    val line = "$timestamp${event.level.name()} ${event.loggerName.orEmpty()} - ${event.message.formattedMessage}\n"
    return line.toByteArray(Charsets.UTF_8)
}

private fun exportPath(relative: String): String {
    val clean = relative.split('/').filter(String::isNotBlank).also { segments ->
        require(segments.all { it != "." && it != ".." && it.none(Char::isISOControl) })
    }.joinToString("/")
    return clean.ifBlank { "Download/LSPrivilegeLogs" }
}

private fun safeName(value: String): String = value.map { char ->
    if (char.isLetterOrDigit() || char == '-' || char == '_') char else '_'
}.joinToString("").take(80).ifBlank { "run" }

private val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX")

private fun reportOutputFailure(message: String, problem: Throwable) {
    Log.e("LSPrivilegeLogging", message, problem)
}

/** Copies exactly the prefix length frozen by the private run-file worker. */
internal fun copyRunPrivatePrefix(prefix: RunPrivatePrefix, target: File) {
    prefix.file.inputStream().use { input ->
        target.outputStream().buffered().use { output ->
            var remaining = prefix.byteLength
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (remaining > 0L) {
                val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                if (read <= 0) break
                output.write(buffer, 0, read)
                remaining -= read
            }
            check(remaining == 0L) { "run private-log prefix changed before copy completed" }
        }
    }
}
