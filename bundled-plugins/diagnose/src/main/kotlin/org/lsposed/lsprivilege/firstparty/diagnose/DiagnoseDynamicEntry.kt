package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext

@Operation("diagnose.entry.dynamic")
class DiagnoseDynamicEntry(context: PluginContext) {
    init {
        System.setProperty("lsprivilege.diagnose.entry.effects", "dynamic-constructor-executed")
        context.operations.resolve(Class.forName(System.getProperty("lsprivilege.diagnose.entry.type",
            DiagnoseVersionOperation::class.java.name)))
    }
}
