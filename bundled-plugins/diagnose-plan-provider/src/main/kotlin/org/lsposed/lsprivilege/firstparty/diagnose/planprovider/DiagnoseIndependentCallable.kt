package org.lsposed.lsprivilege.firstparty.diagnose.planprovider

import org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlatform
import kotlinx.coroutines.delay
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginModule
import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose_x2d_plan_x2d_provider.module.m_main.PluginEnv

private fun PluginModule.moduleCoordinate(): String {
    val release = identity.plugin.release
    return "${release.authorPackage}:${release.groupPackage}:${release.id}:${release.versionCode}:${release.contractHash}:${identity.moduleId}"
}

@Operation(id = "diagnose.independentCallable", domains = [ExecutionDomain.APP_UID])
class DiagnoseIndependentCallable {
    private object Constructions { var count = 0 }
    private class PlainState(var calls: Int = 0) {
        init { Constructions.count++ }
    }

    fun capturePrecompiled(): () -> List<String> {
        val owner = PluginEnv.module
        val state = PlainState()
        val host = DiagnosePlatform.myPid()
        val constructions = Constructions.count
        val producer = org.apache.commons.lang3.function.FailableFunction<String, List<String>, RuntimeException> { input ->
            check(Constructions.count == if (DiagnosePlatform.myPid() == host) constructions else 0) {
                "Captured object construction was replayed"
            }
            state.calls++
            listOf(input, owner.moduleCoordinate(), owner.identity.plugin.release.toString(),
                DiagnosePlatform.myPid().toString(), state.calls.toString())
        }
        val identity = org.apache.commons.lang3.function.FailableFunction.identity<List<String>, RuntimeException>()
        val composed = producer.andThen(identity)
        check(!java.io.Serializable::class.java.isInstance(state))
        check(!java.io.Serializable::class.java.isInstance(composed))
        check(composed.javaClass.name.startsWith("org.apache.commons.lang3.function.FailableFunction"))
        check(composed.javaClass.classLoader === javaClass.classLoader)
        return { composed.apply("precompiled-library").plus(composed.javaClass.name) }
    }

    fun captureOrdinary(): () -> List<String> {
        val owner = PluginEnv.module
        val values = arrayListOf("independently-compiled-ordinary")
        val alias = values
        return {
            check(values === alias)
            listOf(values.single(), owner.moduleCoordinate(),
                owner.identity.plugin.release.toString(), DiagnosePlatform.myPid().toString())
        }
    }

    fun capture(): suspend () -> List<String> {
        val owner = PluginEnv.module
        val values = arrayListOf("independently-compiled")
        val alias = values
        return {
            delay(1)
            check(values === alias)
            listOf(values.single(), owner.moduleCoordinate(),
                owner.identity.plugin.release.toString(), DiagnosePlatform.myPid().toString())
        }
    }
}
