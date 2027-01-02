package org.lsposed.lsprivilege.firstparty.diagnose

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLong
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.nio.charset.StandardCharsets
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

internal interface DiagnoseLibC : Library {
    fun pipe(descriptors: IntArray): Int
    fun read(fd: Int, buffer: Pointer, size: NativeLong): NativeLong
    fun close(fd: Int): Int
    fun fcntl(fd: Int, command: Int, argument: Int): Int
    fun getuid(): Int
}

internal interface DiagnoseLibrary : Library {
    @Structure.FieldOrder("nonce", "nativeLogFd", "shellLogFd", "handoffHome")
    class Request : Structure() {
        @JvmField var nonce = 0L
        @JvmField var nativeLogFd = -1
        @JvmField var shellLogFd = -1
        @JvmField var handoffHome: String? = null
    }
    @Structure.FieldOrder("uid", "pid", "echoedNonce", "handoffStatus")
    class Result : Structure() {
        @JvmField var uid = -1
        @JvmField var pid = -1
        @JvmField var echoedNonce = 0L
        @JvmField var handoffStatus = Int.MIN_VALUE
    }
    fun gl_diagnose_run(request: Request, result: Result): Int
}

internal data class DiagnoseChainResult(val status: Int, val uid: Int, val pid: Int, val nonce: Long,
    val handoffStatus: Int, val nativeLogValid: Boolean, val shellLogValid: Boolean)

/** JNA proxies, native memory and borrowed pipe descriptors are created and closed in the worker. */
internal class DiagnoseNativeBinding : AutoCloseable {
    private val libc = Native.load("c", DiagnoseLibC::class.java)
    private val library = Native.load("lsprivilege_diagnose", DiagnoseLibrary::class.java)
    private var closed = false

    suspend fun run(home: String, nonce: Long, emit: suspend (String, String) -> Unit): DiagnoseChainResult =
        withContext(NonCancellable + Dispatchers.IO) { coroutineScope {
        check(!closed)
        Pipe(libc).use { native -> Pipe(libc).use { shell ->
            val nativeLog = async(Dispatchers.IO) { native.collect("native", "[diagnose] native roundtrip", emit) }
            val shellLog = async(Dispatchers.IO) { shell.collect("shell", "(diagnose) shell handoff", emit) }
            val request = DiagnoseLibrary.Request().apply {
                this.nonce = nonce; nativeLogFd = native.writeFd; shellLogFd = shell.writeFd; handoffHome = home
            }
            val result = DiagnoseLibrary.Result()
            val status = try {
                // The native helper synchronously reaps its child. Cancellation waits for that ownership boundary.
                library.gl_diagnose_run(request, result)
            } finally { try { native.closeWrite() } finally { shell.closeWrite() } }
            DiagnoseChainResult(status, result.uid, result.pid, result.echoedNonce, result.handoffStatus,
                nativeLog.await(), shellLog.await())
        } }
    } }

    override fun close() { closed = true }

    private class Pipe(private val libc: DiagnoseLibC) : AutoCloseable {
        private val descriptors = IntArray(2) { -1 }
        init {
            check(libc.pipe(descriptors) == 0) { "Cannot open Diagnose log pipe" }
            try {
                descriptors.forEach { descriptor ->
                    val flags = libc.fcntl(descriptor, F_GETFD, 0)
                    check(flags >= 0 && libc.fcntl(descriptor, F_SETFD, flags or FD_CLOEXEC) == 0) {
                        "Cannot prevent Diagnose pipe inheritance"
                    }
                }
            } catch (failure: Throwable) { close(); throw failure }
        }
        val writeFd get() = descriptors[1]
        fun closeWrite() { if (descriptors[1] >= 0) { check(libc.close(descriptors[1]) == 0); descriptors[1] = -1 } }
        suspend fun collect(origin: String, marker: String, emit: suspend (String, String) -> Unit): Boolean {
            var markers = 0
            val pending = ByteArrayOutputStream()
            Memory(4096).use { buffer ->
                while (true) {
                    val count = libc.read(descriptors[0], buffer, NativeLong(buffer.size())).toLong()
                    if (count == 0L) break
                    if (count < 0) { if (Native.getLastError() == 4) continue; error("Diagnose log read failed") }
                    val bytes = buffer.getByteArray(0, count.toInt())
                    var start = 0
                    bytes.forEachIndexed { index, byte ->
                        if (byte == '\n'.code.toByte()) {
                            pending.write(bytes, start, index - start)
                            val line = pending.toByteArray().toString(StandardCharsets.UTF_8)
                            pending.reset()
                            start = index + 1
                            if (line.matches(Regex("\\[I/[0-9]+(?:ms)?] " + Regex.escape(marker)))) markers++
                            // A cancelled or failed receiver must not stop draining a live native pipe.
                            runCatching { emit(origin, line) }
                        }
                    }
                    pending.write(bytes, start, bytes.size - start)
                }
            }
            if (pending.size() > 0) runCatching { emit(origin, pending.toByteArray().toString(StandardCharsets.UTF_8)) }
            return markers == 1 && pending.size() == 0
        }
        override fun close() {
            descriptors.indices.forEach { index ->
                if (descriptors[index] >= 0) { libc.close(descriptors[index]); descriptors[index] = -1 }
            }
        }
        private companion object {
            const val F_GETFD = 1
            const val F_SETFD = 2
            const val FD_CLOEXEC = 1
        }
    }
}
