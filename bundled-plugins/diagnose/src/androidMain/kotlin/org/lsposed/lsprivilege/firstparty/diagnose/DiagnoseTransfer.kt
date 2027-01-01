package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.Container
import android.os.Process
import java.io.File
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.suspendCoroutine

internal suspend fun <T> onDiagnoseTransferThread(block: suspend () -> T): T = suspendCoroutine { completion ->
    Thread({
        completion.resumeWith(runCatching { runBlocking { block() } })
    }, "diagnose-third-party-callback").start()
}

internal fun retainDiagnoseTransferReceiver(probe: DiagnoseTransferProbe, signalPath: String, reportPath: String) {
    val started = CountDownLatch(1)
    Thread({
        started.countDown()
        val signal = File(signalPath)
        while (!signal.exists()) Thread.sleep(5)
        val failure = runCatching { runBlocking { probe.report(99) } }.exceptionOrNull()
        File(reportPath).writeText(listOf(Process.myPid().toString(), failure?.javaClass?.name.orEmpty(),
            failure?.message.orEmpty(), probe.calls.toString(), "complete").joinToString("\n"))
    }, "diagnose-ended-callback").start()
    started.await()
}

class DiagnoseTransferProbe(private val token: String) {
    @Volatile var calls = 0
        private set
    @Volatile var last = 0
        private set
    @Volatile var entered = false
        private set
    @Volatile var finished = false
        private set
    @Volatile private var released = ""

    fun release(value: String) { released = value }

    @Container.Callback
    suspend fun report(value: Int): String {
        calls++
        last = value
        delay(20)
        delay(20)
        return "$token:$last:${Process.myPid()}:${System.identityHashCode(this)}:$calls"
    }

    @Container.Callback
    suspend fun interaction(): String {
        calls++
        entered = true
        try {
            while (released.isEmpty()) delay(10)
            return "$token:$released:${Process.myPid()}:${System.identityHashCode(this)}:$calls"
        } finally { finished = true }
    }

    suspend fun work(wait: Boolean): List<String> = listOf(Process.myPid().toString(),
        if (wait) interaction() else report(7))
}

object DiagnoseTransferSingleton {
    var calls = 0
        private set
    fun reset() { calls = 0 }

    @Container.Callback
    suspend fun report(): String {
        calls++
        delay(20)
        return "${Process.myPid()}:${System.identityHashCode(this)}:$calls"
    }
}
