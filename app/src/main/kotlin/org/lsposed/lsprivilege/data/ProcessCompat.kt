package org.lsposed.lsprivilege.data

import android.os.Build
import androidx.annotation.DoNotInline
import androidx.annotation.RequiresApi
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/** Process operations that remain available on the app's API 24 minimum. */
internal object ProcessCompat {
    private const val PollIntervalNanos = 25_000_000L
    private const val OutputDrainGraceMillis = 5_000L

    /**
     * Starts a process with merged output written to [outputFile].
     *
     * Android 8+ keeps ProcessBuilder's native file redirection. Android 7 uses
     * a pipe-draining thread because redirectOutput(File) is unavailable there.
     */
    fun start(builder: ProcessBuilder, outputFile: File): ProcessOutput =
        start(builder, outputFile) { builder.start() }

    /** Injectable process starter keeps the version-specific redirect testable. */
    internal fun start(
        builder: ProcessBuilder,
        outputFile: File,
        startProcess: () -> Process,
    ): ProcessOutput {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Api26ProcessBuilder.redirectOutput(builder, outputFile)
            return ProcessOutput(startProcess(), null, null, outputFile)
        }

        // Open the destination before starting the child, matching direct
        // redirection's truncate-on-start behavior and failing early if needed.
        val output = FileOutputStream(outputFile, false)
        val process = try {
            startProcess()
        } catch (error: Throwable) {
            runCatching { output.close() }
            throw error
        }
        val failure = AtomicReference<IOException?>()
        val writer = Thread({
            var canWrite = true
            try {
                process.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (canWrite) {
                            try {
                                output.write(buffer, 0, count)
                            } catch (error: IOException) {
                                failure.compareAndSet(null, error)
                                canWrite = false
                            }
                        }
                    }
                }
            } catch (error: IOException) {
                failure.compareAndSet(null, error)
            } finally {
                runCatching { output.close() }
            }
        }, "process-output-writer").apply {
            isDaemon = true
        }
        try {
            // Start draining before callers write to the child's stdin. Otherwise
            // a full stdout pipe can stall a child that is still reading stdin.
            writer.start()
        } catch (error: Throwable) {
            process.destroy()
            runCatching { process.inputStream.close() }
            runCatching { output.close() }
            throw error
        }
        return ProcessOutput(process, writer, failure, outputFile)
    }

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

    /** Keep the API-26 ProcessBuilder overload out of the API 24–25 path. */
    @RequiresApi(Build.VERSION_CODES.O)
    private object Api26ProcessBuilder {
        @DoNotInline
        fun redirectOutput(builder: ProcessBuilder, outputFile: File) {
            builder.redirectOutput(outputFile)
        }
    }

    internal class ProcessOutput internal constructor(
        val process: Process,
        private val writer: Thread?,
        private val failure: AtomicReference<IOException?>?,
        private val outputFile: File,
    ) {
        /**
         * Waits briefly for the pipe to reach EOF. A child that inherited the
         * pipe may outlive the direct process, so a timeout does not terminate
         * the writer or discard its remaining output.
         */
        fun awaitOutput(timeoutMillis: Long = 3000): Boolean {
            val thread = writer ?: return true
            try {
                thread.join(timeoutMillis)
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("interrupted while collecting process output", error)
            }
            failure?.get()?.let {
                throw IOException("cannot write process output to $outputFile", it)
            }
            return !thread.isAlive
        }

        /**
         * Allows inherited-pipe output a bounded grace period after the direct
         * process exits. The pipe is closed if the writer still has not reached
         * EOF, so callers can safely stop their log tailers afterwards.
         */
        fun finishOutput(
            timeoutMillis: Long = 3000,
            graceMillis: Long = OutputDrainGraceMillis,
        ): Boolean {
            try {
                if (awaitOutput(timeoutMillis)) return true
                return awaitOutput(graceMillis)
            } finally {
                if (writer?.isAlive == true) closeOutput()
            }
        }

        /** Stops the API 24–25 pipe reader when its process was cancelled. */
        fun closeOutput(): Boolean {
            val thread = writer ?: return true
            runCatching { process.inputStream.close() }
            thread.interrupt()
            try {
                thread.join(3000)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            return !thread.isAlive
        }
    }
}
