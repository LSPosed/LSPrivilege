package org.lsposed.lsprivilege.data

import android.os.Build
import java.util.concurrent.TimeUnit

/** Process operations that remain available on the app's API 24 minimum. */
internal object ProcessCompat {
    private const val PollIntervalNanos = 25_000_000L

    fun waitFor(process: Process, timeout: Long, unit: TimeUnit): Boolean {
        val timeoutNanos = unit.toNanos(timeout).coerceAtLeast(0L)
        val startedAt = System.nanoTime()
        while (true) {
            if (!isAlive(process)) return true

            val elapsed = System.nanoTime() - startedAt
            val remaining = timeoutNanos - elapsed
            if (remaining <= 0L) return !isAlive(process)

            val sleepNanos = minOf(remaining, PollIntervalNanos)
            val sleepMillis = TimeUnit.NANOSECONDS.toMillis(sleepNanos)
            val sleepRemainder = (sleepNanos - TimeUnit.MILLISECONDS.toNanos(sleepMillis)).toInt()
            Thread.sleep(sleepMillis, sleepRemainder)
        }
    }

    fun isAlive(process: Process): Boolean =
        try {
            process.exitValue()
            false
        } catch (_: IllegalThreadStateException) {
            true
        }

    fun destroyForcibly(process: Process) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            process.destroyForcibly()
        } else {
            // Android 7's Process.destroy() already sends SIGKILL.
            process.destroy()
        }
    }
}
