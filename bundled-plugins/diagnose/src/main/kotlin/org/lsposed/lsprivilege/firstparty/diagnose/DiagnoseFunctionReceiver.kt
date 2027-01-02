package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext

class DiagnoseFunctionReceiver {
    private val calls = AtomicInteger()

    @Operation(id = "diagnose.bound.functions")
    fun nextValue(step: Int): String {
        check(PluginEnv.module.identity.plugin == PluginEnv.context.plugin)
        return "${DiagnoseLateVersion.read()}:${calls.addAndGet(step)}"
    }

    @Operation(id = "diagnose.bound.functions")
    fun otherValue(step: Int): String = "other:${nextValue(step)}"

    @Operation(id = "diagnose.bound.functions")
    suspend fun suspendedValue(step: Int): String {
        delay(1)
        return nextValue(step)
    }

    @Operation(id = "diagnose.bound.functions")
    fun <T> echoValue(value: T): T = value

    @Operation(id = "diagnose.bound.functions")
    fun <T> nullableEchoValue(value: T?): T? = value

    @Operation(id = "diagnose.bound.functions")
    fun overloadedValue(value: Int): String = "int:$value"

    @Operation(id = "diagnose.bound.functions")
    fun overloadedValue(value: String): String = "string:$value"

    context(prefix: String)
    @Operation(id = "diagnose.bound.functions")
    fun contextualValue(value: String): String = "$prefix:$value"

    @Operation(id = "diagnose.bound.functions")
    fun varargValue(vararg values: Int): String = "ints:${values.sum()}"

    @Operation(id = "diagnose.bound.functions")
    fun varargValue(vararg values: String): String = "strings:${values.joinToString(",")}"

    @Operation(id = "diagnose.bound.functions")
    fun transformValue(value: DiagnoseFunctionValue, transform: (DiagnoseFunctionValue) -> DiagnoseFunctionValue): DiagnoseFunctionValue =
        transform(value.copy(text = "${DiagnoseLateVersion.read()}:${value.text}"))

    @Operation(id = "diagnose.bound.functions")
    fun resourceReference(value: org.lsposed.lsprivilege.plugin.api.ResourceRef<DiagnosePlanHeading>):
        org.lsposed.lsprivilege.plugin.api.ResourceRef<DiagnosePlanHeading> = value

    @Operation(id = "diagnose.bound.functions")
    fun fieldEnvelope(value: DiagnoseFieldEnvelope): DiagnoseFieldEnvelope {
        val input = value.values.single()
        value.values[0] = DiagnoseFieldValue("${DiagnoseLateVersion.read()}:${input.text}")
        return value
    }

    @Operation(id = "diagnose.bound.functions")
    fun defaultValue(step: Int = calls.incrementAndGet(), text: String? = "${DiagnoseLateVersion.read()}:$step"): String =
        "$step:$text"

    @Operation(id = "diagnose.bound.functions")
    fun <T> genericDefault(value: T, copy: T = value): T = copy

    @Operation(id = "diagnose.bound.functions")
    suspend fun suspendDefault(value: Int = 3): String {
        delay(1)
        return "${DiagnoseLateVersion.read()}:$value"
    }

    context(prefix: String)
    @Operation(id = "diagnose.bound.functions")
    fun contextDefault(value: String = prefix): String = value

    @Operation(id = "diagnose.bound.functions")
    fun String.extensionDefault(value: String = this): String = value

    @Operation(id = "diagnose.bound.functions")
    fun varargDefault(prefix: String = DiagnoseLateVersion.read(), vararg values: Int): String = "$prefix:${values.sum()}"

    @Operation(id = "diagnose.bound.functions")
    fun wideDefault(value: Long = 9L, fraction: Double = 2.5): String = "$value:$fraction"

    @Operation(id = "diagnose.bound.functions")
    fun String.manyDefaults(
        p0: Int = 0,
        p1: Int = 1,
        p2: Int = 2,
        p3: Int = 3,
        p4: Int = 4,
        p5: Int = 5,
        p6: Int = 6,
        p7: Int = 7,
        p8: Int = 8,
        p9: Int = 9,
        p10: Int = 10,
        p11: Int = 11,
        p12: Int = 12,
        p13: Int = 13,
        p14: Int = 14,
        p15: Int = 15,
        p16: Int = 16,
        p17: Int = 17,
        p18: Int = 18,
        p19: Int = 19,
        p20: Int = 20,
        p21: Int = 21,
        p22: Int = 22,
        p23: Int = 23,
        p24: Int = 24,
        p25: Int = 25,
        p26: Int = 26,
        p27: Int = 27,
        p28: Int = 28,
        p29: Int = 29,
        p30: Int = 30,
        p31: Int = 31,
        p32: Int = 32
    ): String = "$this:$p0:$p31:$p32"

    @Operation(id = "diagnose.bound.functions")
    fun continuationDefault(value: String = "continuation-default", callback: kotlin.coroutines.Continuation<Unit>): String {
        callback.resumeWith(Result.success(Unit))
        return value
    }

    object Defaults {
        @Operation(id = "diagnose.bound.functions")
        fun objectDefault(value: String = DiagnoseLateVersion.read()): String = value

        @JvmStatic
        @Operation(id = "diagnose.bound.functions")
        fun staticDefault(value: String = DiagnoseLateVersion.read()): String = value
    }

    @Operation(id = "diagnose.bound.unavailable", domains = [ExecutionDomain.SHIZUKU_SHELL])
    fun unavailableValue(): String = error("An inapplicable Operation must not be called")
}
