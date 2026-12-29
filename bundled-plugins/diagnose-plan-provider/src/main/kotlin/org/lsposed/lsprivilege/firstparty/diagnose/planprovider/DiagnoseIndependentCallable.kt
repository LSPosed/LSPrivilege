package org.lsposed.lsprivilege.firstparty.diagnose.planprovider

import org.lsposed.lsprivilege.firstparty.diagnose.DiagnosePlatform
import kotlinx.coroutines.delay
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext

private fun PluginContext.moduleCoordinate(): String {
    val release = plugin.release
    return "${release.groupId}:${release.artifactId}:${release.version}:${release.variant}:${module.moduleId}"
}

@Operation(id = "diagnose.independentCallable", domains = [ExecutionDomain.APP_UID])
class DiagnoseIndependentCallable(private val context: PluginContext) {
    private object Constructions { var count = 0 }
    private class PlainState(var calls: Int = 0) {
        init { Constructions.count++ }
    }

    fun capturePrecompiled(): () -> List<String> {
        val owner = context
        val state = PlainState()
        val host = DiagnosePlatform.myPid()
        val constructions = Constructions.count
        val producer = org.apache.commons.lang3.function.FailableFunction<String, List<String>, RuntimeException> { input ->
            check(Constructions.count == if (DiagnosePlatform.myPid() == host) constructions else 0) {
                "Captured object construction was replayed"
            }
            state.calls++
            listOf(input, owner.moduleCoordinate(), owner.module.contentSha256,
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
        val owner = context
        val values = arrayListOf("independently-compiled-ordinary")
        val alias = values
        return {
            check(values === alias)
            listOf(values.single(), owner.moduleCoordinate(),
                owner.module.contentSha256, DiagnosePlatform.myPid().toString())
        }
    }

    fun capture(): suspend () -> List<String> {
        val owner = context
        val values = arrayListOf("independently-compiled")
        val alias = values
        return {
            delay(1)
            check(values === alias)
            listOf(values.single(), owner.moduleCoordinate(),
                owner.module.contentSha256, DiagnosePlatform.myPid().toString())
        }
    }
}
