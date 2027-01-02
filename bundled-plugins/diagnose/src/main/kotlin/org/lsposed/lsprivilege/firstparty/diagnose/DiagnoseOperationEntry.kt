package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.resolve
import org.lsposed.lsprivilege.plugin.api.resolveOrNull

@Operation("diagnose.entry")
class DiagnoseOperationEntry {
    fun environmentContext(): PluginContext = PluginEnv.context
    fun environmentModule(): org.lsposed.lsprivilege.plugin.api.PluginModule = PluginEnv.module

    init { effect() }

    fun independent(): String = "independent"
    fun typeOnly(): String = DiagnoseVersionOperation::class.java.name
    fun optionalMissing(): Boolean = PluginEnv.context.operations.resolveOrNull<DiagnoseMissingOperation>()?.read() == null

    fun optionalVersion(): String? = PluginEnv.context.operations.resolveOrNull<DiagnoseVersionOperation>()?.identity()

    fun requiredMissing(): DiagnoseMissingOperation {
        effect()
        return PluginEnv.context.operations.resolve<DiagnoseMissingOperation>()
    }

    fun selectedVersion(): String {
        effect()
        return PluginEnv.context.operations.resolve<DiagnoseVersionOperation>().identity()
    }

    fun boundFunction(): String {
        effect()
        return PluginEnv.context.operations.bindNextValue()(1)
    }

    fun conditional(useOperation: Boolean): String =
        if (useOperation) PluginEnv.context.operations.resolve<DiagnoseVersionOperation>().identity() else "unused"

    private fun effect() {
        val key = "lsprivilege.diagnose.entry.effects"
        System.setProperty(key, ((System.getProperty(key)?.toInt() ?: 0) + 1).toString())
    }
}
