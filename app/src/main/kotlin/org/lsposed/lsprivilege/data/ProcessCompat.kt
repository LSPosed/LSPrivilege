package org.lsposed.lsprivilege.data

import android.os.Build
import android.os.SystemClock
import java.util.concurrent.TimeUnit

/** Process operations that remain available on the app's API 24 minimum. */
internal object ProcessCompat {
    private const val PollIntervalMillis = 25L

    fun waitFor(process: Process, timeout: Long, unit: TimeUnit): Boolean {
        val timeoutMillis = unit.toMillis(timeout).coerceAtLeast(0L)
        val startedAt = SystemClock.elapsedRealtime()
        while (true) {
            if (!isAlive(process)) return true

            val elapsed = SystemClock.elapsedRealtime() - startedAt
            val remaining = timeoutMillis - elapsed
            if (remaining <= 0L) return !isAlive(process)

            Thread.sleep(minOf(remaining, PollIntervalMillis))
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
