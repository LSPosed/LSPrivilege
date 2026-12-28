package org.lsposed.lsprivilege.diagnose.host

import android.os.Process
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/** Compiled into the tested Host APK so the worker can resolve genuine Host code without plugin inputs. */
object DiagnoseHostCallable {
    class Value(val marker: Int) {
        var next: Value? = null
    }

    fun captureServices(
        settings: androidx.datastore.core.DataStore<androidx.datastore.preferences.core.Preferences>,
        storage: org.lsposed.lsprivilege.plugin.api.PluginStorage,
        resources: org.lsposed.lsprivilege.plugin.api.ResourceLibrary,
        reference: org.lsposed.lsprivilege.plugin.api.ResourceRef<*>,
    ): suspend () -> List<Int> {
        val host = Process.myPid()
        return {
            check(Process.myPid() != host)
            check(settings.data.first()[androidx.datastore.preferences.core.stringPreferencesKey("diagnose.domain.marker")] == "migrated:old")
            check(java.nio.file.Files.readAllBytes(storage.resolveData("domain-marker.txt")).decodeToString() == "migrated:old")
            check(resources.freeze(reference).bytes.decodeToString().startsWith("captured-reference|"))
            listOf(host, Process.myPid())
        }
    }

    fun capture(foreignType: kotlin.reflect.KType? = null): suspend () -> List<Int> {
        val host = Process.myPid()
        val value = Value(73).also { it.next = it }
        val aliases = arrayOf(value, value)
        return {
            foreignType?.let {
                val type = (it.classifier as kotlin.reflect.KClass<*>).java
                check(type.name.endsWith("\$BoundWork"))
                check(type.classLoader !== DiagnoseHostCallable::class.java.classLoader)
            }
            delay(1)
            check(Process.myPid() != host)
            check(aliases[0] === aliases[1] && aliases[0].next === aliases[0])
            check(aliases[0].marker == 73)
            listOf(host, Process.myPid())
        }
    }
}
