package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext
import org.lsposed.lsprivilege.plugin.api.resolve
import org.lsposed.lsprivilege.plugin.api.resolveOrNull

@Operation("diagnose.entry")
class DiagnoseOperationEntry(private val context: PluginContext) {
    init { effect() }

    fun independent(): String = "independent"
    fun typeOnly(): String = DiagnoseVersionOperation::class.java.name
    fun optionalMissing(): Boolean = context.operations.resolveOrNull<DiagnoseMissingOperation>()?.read() == null

    fun optionalVersion(): String? = context.operations.resolveOrNull<DiagnoseVersionOperation>()?.identity()

    fun requiredMissing(): DiagnoseMissingOperation {
        effect()
        return context.operations.resolve<DiagnoseMissingOperation>()
    }

    fun selectedVersion(): String {
        effect()
        return context.operations.resolve<DiagnoseVersionOperation>().identity()
    }

    fun boundFunction(): String {
        effect()
        return context.operations.bindNextValue()(1)
    }

    fun conditional(useOperation: Boolean): String =
        if (useOperation) context.operations.resolve<DiagnoseVersionOperation>().identity() else "unused"

    private fun effect() {
        val key = "lsprivilege.diagnose.entry.effects"
        System.setProperty(key, ((System.getProperty(key)?.toInt() ?: 0) + 1).toString())
    }
}
