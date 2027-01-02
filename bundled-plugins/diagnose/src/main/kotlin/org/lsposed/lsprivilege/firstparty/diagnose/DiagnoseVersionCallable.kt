package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlatform
import kotlinx.coroutines.delay
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext

@Operation(id = "diagnose.versionCallable", domains = [ExecutionDomain.APP_UID])
class DiagnoseVersionCallable {
    private class State(val label: String) {
        var self: State? = null
        var invocations = 0
    }

    fun captureNative(): () -> List<String> {
        val state = State("late-native")
        val host = DiagnosePlatform.myPid()
        return {
            check(DiagnosePlatform.myPid() != host)
            val loader = state.javaClass.classLoader
            val paths = listOf("libdiagnose_counter.so", "libdiagnose_state.so").map { name ->
                java.io.File(requireNotNull(loader.getResource(name)).toURI()).canonicalPath
            }
            val before = java.io.File("/proc/self/maps").readText()
            if (state.invocations++ == 0) check(paths.none(before::contains)) { "Native input was loaded before first use" }
            val first = DiagnoseNativeVersion.read()
            val jnaFirst = DiagnoseNativeVersion.jnaRead()
            val jnaSecond = DiagnoseNativeVersion.jnaRead()
            val last = DiagnoseNativeVersion.read()
            val maps = java.io.File("/proc/self/maps").readText()
            check(paths.all(maps::contains)) { "Worker mapped a different native input" }
            val jna = Class.forName("com.sun.jna.NativeLibrary", false, loader)
            listOf(first, jnaFirst, jnaSecond, last, paths[0], paths[1],
                if (jna.classLoader === loader) "private" else "shared", DiagnosePlatform.myPid().toString())
        }
    }

    fun capture(): suspend () -> List<String> {
        val state = State("ordinary-private-state").apply { self = this }
        val alias = state
        return {
            delay(1)
            check(state === alias && state.self === state)
            // Resolve only when the worker executes, after the Host has withdrawn both versions.
            val version = requireNotNull(state.javaClass.classLoader.getResourceAsStream("diagnose-version.txt"))
                .bufferedReader().use { it.readText().trim() }
            check(PluginEnv.module.identity.moduleId == "main")
            listOf(version, PluginEnv.context.plugin.release.versionCode.toString(),
                PluginEnv.module.identity.plugin.release.toString(), DiagnosePlatform.myPid().toString(), state.label)
        }
    }
}
