package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import org.lsposed.lsprivilege.plugin.api.ExecutionDomain
import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext

@Operation(id = "diagnose.caller.a", domains = [ExecutionDomain.APP_UID])
class DiagnoseCallerA(private val operation: DiagnoseVersionOperation, private val singleton: DiagnoseVersionSingleton) {
    private val next = PluginEnv.context.operations.bindNextValue()
    private val other = PluginEnv.context.operations.bindOtherValue()
    private val suspended = PluginEnv.context.operations.bindSuspendedValue()
    private val echo = PluginEnv.context.operations.bindEchoValue()
    private val nullableEcho = PluginEnv.context.operations.bindNullableEchoValue()
    private val overloaded = PluginEnv.context.operations.bindOverloadedValue()
    private val resourceReference = PluginEnv.context.operations.bindResourceReference()
    private val fieldEnvelope = PluginEnv.context.operations.bindFieldEnvelope()
    private val transform = PluginEnv.context.operations.bindTransformValue()
    private val contextual = PluginEnv.context.operations.bindContextualValue()
    private val genericDefaults = PluginEnv.context.operations.bindGenericDefault()
    private val suspendDefaults = PluginEnv.context.operations.bindSuspendDefault()
    private val contextDefaults = PluginEnv.context.operations.bindContextDefault()
    private val extensionDefaults = PluginEnv.context.operations.bindExtensionDefault()
    private val varargDefaults = PluginEnv.context.operations.bindVarargDefault()
    private val wideDefaults = PluginEnv.context.operations.bindWideDefault()
    private val manyDefaults = PluginEnv.context.operations.bindManyDefaults()
    private val objectDefaults = PluginEnv.context.operations.bindObjectDefault()
    private val staticDefaults = PluginEnv.context.operations.bindStaticDefault()
    private val continuationDefaults = PluginEnv.context.operations.bindContinuationDefault()
    private val defaults = PluginEnv.context.operations.bindDefaultValue()
    private val varargs = PluginEnv.context.operations.bindVarargValue()

    init {
        check(PluginEnv.context.operations.bindUnavailableValueOrNull() == null)
    }

    suspend fun boundFunctions(): List<String> = listOf(next(1), other(1), suspended(1),
        echo(42).toString(), echo("generic"), nullableEcho<String>(null) ?: "null", overloaded(7), overloaded("overload"), with("context") { contextual("value") }, varargs(1, 2), varargs("a", "b"), defaults(), defaults(text = null), defaults(step = 7), genericDefaults("generic-default"), suspendDefaults(),
        with("context-default") { contextDefaults() }, extensionDefaults("extension-default"),
        varargDefaults(values = intArrayOf(2, 3)), wideDefaults(), manyDefaults("mask", p31 = 310), manyDefaults("mask", p0 = 7, p32 = 320), objectDefaults(), staticDefaults(),
        continuationDefaults(callback = kotlin.coroutines.Continuation(kotlin.coroutines.EmptyCoroutineContext) { it.getOrThrow() }),
        transform(DiagnoseFunctionValue("input")) { it.copy(text = it.text + ":callback") }.text)

    fun resourceContract(): String {
        val contract = org.lsposed.lsprivilege.plugin.api.ResourceContractId("diagnose.document.v7")
        val input = org.lsposed.lsprivilege.plugin.api.ResourceRef<DiagnosePlanHeading>("document", 4, "diagnose.document", contract)
        val output = resourceReference(input)
        check(output === input)
        return output.contract.value
    }

    fun fieldValue(): String {
        val input = DiagnoseFieldEnvelope().apply { values += DiagnoseFieldValue("field") }
        val output = fieldEnvelope(input)
        check(output === input)
        return output.values.single().text
    }

    fun jnaSnapshot(): String = operation.jnaSnapshot()

    fun nativeSnapshot(): String = operation.nativeSnapshot()

    fun selfReturns(): String {
        check(operation.self() === operation)
        check(operation.selfDefault() === operation)
        check(singleton.self() === singleton)
        return operation.selfDefault(9L, 2.5).identity()
    }

    fun singletonIdentity(): Any = singleton
    suspend fun singletonSnapshot(): String = singleton.snapshot()

    suspend fun resourceCount(): Int = operation.resourceCount()
    suspend fun classDefaults(): List<String> = listOf(operation.defaultSnapshot(),
        operation.defaultSnapshot(text = null), operation.defaultSnapshot(step = 7), operation.defaultSnapshot(8, "explicit"),
        operation.defaultCopy("class-generic"), operation.defaultWide())

    suspend fun read(): String = operation.snapshot()
    fun identity(): String = operation.identity()
    fun operationInstance(): DiagnoseVersionOperation = operation
    fun contractType(): Class<*> = DiagnoseVersionOperation::class.java
    fun implementationType(): Class<*> = operation.javaClass
}
