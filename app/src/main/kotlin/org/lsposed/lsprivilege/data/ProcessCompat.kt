package org.lsposed.lsprivilege.data

import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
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
            Api26Process.destroyForcibly(process)
        } else {
            // Android 7's Process.destroy() already sends SIGKILL.
            process.destroy()
        }
    }

    /** Keep API-26 method references out of the class loaded on API 24–25. */
    @RequiresApi(Build.VERSION_CODES.O)
    private object Api26Process {
        @DoNotInline
        fun destroyForcibly(process: Process) {
            process.destroyForcibly()
        }
    }
}
