package org.lsposed.lsprivilege.diagnose.host

import android.os.Process
import kotlinx.coroutines.delay

/** Compiled into the tested Host APK so the worker can resolve genuine Host code without plugin inputs. */
object DiagnoseHostCallable {
    class Value(val marker: Int) {
        var next: Value? = null
    }

    fun capture(foreignType: kotlin.reflect.KType? = null): suspend () -> List<Int> {
        val host = Process.myPid()
        val value = Value(73).also { it.next = it }
        val aliases = arrayOf(value, value)
        return {
            check(foreignType == null) { "Plugin KType reached a Host-only worker without its code graph" }
            delay(1)
            check(Process.myPid() != host)
            check(aliases[0] === aliases[1] && aliases[0].next === aliases[0])
            check(aliases[0].marker == 73)
            listOf(host, Process.myPid())
        }
    }
}
