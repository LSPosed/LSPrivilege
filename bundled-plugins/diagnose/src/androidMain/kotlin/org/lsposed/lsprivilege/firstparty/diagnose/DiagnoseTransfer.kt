package org.lsposed.lsprivilege.firstparty.diagnose

import android.os.Process
import kotlinx.coroutines.delay
import org.lsposed.lsprivilege.plugin.api.Transfer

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

    @Transfer
    suspend fun report(value: Int): String {
        calls++
        last = value
        delay(20)
        delay(20)
        return "$token:$last:${Process.myPid()}:${System.identityHashCode(this)}:$calls"
    }

    @Transfer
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

    @Transfer
    suspend fun report(): String {
        calls++
        delay(20)
        return "${Process.myPid()}:${System.identityHashCode(this)}:$calls"
    }
}
