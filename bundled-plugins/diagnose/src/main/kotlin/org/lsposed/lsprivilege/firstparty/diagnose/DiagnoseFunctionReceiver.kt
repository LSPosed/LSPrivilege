package org.lsposed.lsprivilege.firstparty.diagnose

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext

class DiagnoseFunctionReceiver(private val context: PluginContext) {
    private val calls = AtomicInteger()

    @Operation(id = "diagnose.bound.functions")
    fun nextValue(step: Int): String {
        check(context.module.plugin == context.plugin)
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

    @Operation(id = "diagnose.bound.unavailable", domains = [ExecutionDomain.SHIZUKU_SHELL])
    fun unavailableValue(): String = error("An inapplicable Operation must not be called")
}
