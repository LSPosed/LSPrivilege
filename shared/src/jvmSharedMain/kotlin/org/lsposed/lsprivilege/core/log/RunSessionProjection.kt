package org.lsposed.lsprivilege.core.log

import org.lsposed.lsprivilege.domain.run.LogLevel
import org.lsposed.lsprivilege.domain.run.LogOrigin
import org.lsposed.lsprivilege.domain.run.RunLogRow
import org.lsposed.lsprivilege.domain.run.LogRowsSnapshot
import org.lsposed.lsprivilege.domain.run.RunReport
import org.lsposed.lsprivilege.domain.run.RunSessionPhase
import org.lsposed.lsprivilege.domain.run.RunSessionState
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.apache.logging.log4j.core.LogEvent

/** UI-only projection of accepted Log4j events carrying the currently visible run identity. */
class RunSessionProjection {
    private val lock = Any()
    private val nextIdentity = AtomicLong()
    private val mutableState = MutableStateFlow(RunSessionState())
    private var rows = ArrayList<RunLogRow>()
    private var revision = 0L
    private var visibleRun: RunIdentity? = null
    private var nextRowIdentity = 0L

    /** Current immutable execution and UI-log projection. */
    val state: StateFlow<RunSessionState> = mutableState.asStateFlow()

    /** Updates backend/admission facts while preserving the last completed run until selection changes. */
    fun updateContext(context: RunSessionState) {
        synchronized(lock) {
            if (mutableState.value.phase in ACTIVE_PHASES) return
            val current = mutableState.value
            val changed = current.backendKey != context.backendKey
            if (changed) {
                visibleRun = null
                rows = ArrayList()
                revision = 0L
            }
            mutableState.value = context.copy(
                phase = if (changed) RunSessionPhase.Idle else current.phase,
                entries = if (changed) snapshot() else current.entries,
                report = if (changed) null else current.report,
            )
        }
    }

    /** Selects the run whose Log4j events may extend the visible terminal. */
    fun beginRun(context: RunSessionState, identity: RunIdentity): Long = synchronized(lock) {
        check(nextIdentity.get() < Long.MAX_VALUE) { "run projection identity exhausted" }
        val token = nextIdentity.incrementAndGet()
        visibleRun = identity
        rows = ArrayList()
        revision = 0L
        nextRowIdentity = 0L
        mutableState.value = context.copy(
            phase = RunSessionPhase.Running,
            entries = snapshot(token),
            report = null,
        )
        token
    }

    /** Accepts one already-filtered event from the Log4j UI appender. */
    fun accept(event: LogEvent) {
        synchronized(lock) {
            val context = event.contextData.toMap()
            val identity = RunIdentity(
                runId = context[RunLoggingContext.RUN_ID] ?: return,
                generation = context[RunLoggingContext.GENERATION]?.toLongOrNull() ?: return,
            )
            if (identity != visibleRun) return
            val level = event.level.toUiLevel() ?: return
            val origin = context[RunLoggingContext.ORIGIN]?.toIntOrNull()
                ?.let(LogOrigin::fromWireValue)
                ?: LogOrigin.Kotlin
            val elapsed = context[RunLoggingContext.ELAPSED_MS]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            check(nextRowIdentity < Long.MAX_VALUE) { "run log UI identity exhausted" }
            nextRowIdentity++
            rows += RunLogRow(
                origin = origin,
                level = level,
                message = event.message.formattedMessage,
                elapsedMs = elapsed,
                rowId = nextRowIdentity,
            )
            revision++
            mutableState.value = mutableState.value.copy(entries = snapshot())
        }
    }

    /** Projects execution state without allowing an output failure to replace typed facts. */
    fun projectExecution(phase: RunSessionPhase, report: RunReport?) = synchronized(lock) {
        mutableState.value = mutableState.value.copy(phase = phase, report = report)
    }

    /** Updates only the running/aborting presentation phase. */
    fun projectPhase(phase: RunSessionPhase) = synchronized(lock) {
        mutableState.value = mutableState.value.copy(phase = phase)
    }

    /** Clear affects the currently visible UI prefix only. */
    fun clear() = synchronized(lock) {
        rows = ArrayList()
        revision++
        mutableState.value = mutableState.value.copy(entries = snapshot())
    }

    private fun snapshot(token: Long = mutableState.value.entries.token): LogRowsSnapshot =
        LogRowsSnapshot.fromBacking(rows, lock, token, revision)

    private fun org.apache.logging.log4j.Level.toUiLevel(): LogLevel? = when (this) {
        org.apache.logging.log4j.Level.TRACE -> LogLevel.Verbose
        org.apache.logging.log4j.Level.DEBUG -> LogLevel.Debug
        org.apache.logging.log4j.Level.INFO -> LogLevel.Info
        org.apache.logging.log4j.Level.WARN -> LogLevel.Warn
        org.apache.logging.log4j.Level.ERROR, org.apache.logging.log4j.Level.FATAL -> LogLevel.Error
        else -> null
    }

    private companion object {
        val ACTIVE_PHASES = setOf(RunSessionPhase.Running, RunSessionPhase.Aborting)
    }
}

/** Run identity is transport/product metadata; it is not a typed execution result. */
data class RunIdentity(val runId: String, val generation: Long)

/** Context keys shared by the run handle and output-specific appenders. */
object RunLoggingContext {
    const val RUN_ID = "lsprivilege.run.id"
    const val GENERATION = "lsprivilege.run.generation"
    const val ORIGIN = "lsprivilege.run.origin"
    const val ELAPSED_MS = "lsprivilege.run.elapsed-ms"
    const val SOURCE_ELAPSED_MS = "lsprivilege.run.source-elapsed-ms"
    const val BACKEND = "lsprivilege.run.backend"
    const val MINIMUM_LEVEL = "lsprivilege.run.minimum-level"
    const val SHOW_TIMESTAMP = "lsprivilege.run.show-timestamp"
}
