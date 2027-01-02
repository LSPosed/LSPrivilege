package org.lsposed.lsprivilege.firstparty.diagnose

import org.lsposed.lsprivilege.generated.author.m_org.m_lsposed.group.m_org.m_lsposed.m_lsprivilege.m_firstparty.plugin.m_diagnose.module.m_main.PluginEnv

import org.lsposed.lsprivilege.plugin.api.Operation
import org.lsposed.lsprivilege.plugin.api.PluginContext

@Operation("diagnose.entry.dynamic")
class DiagnoseDynamicEntry {
    init {
        System.setProperty("lsprivilege.diagnose.entry.effects", "dynamic-constructor-executed")
        PluginEnv.context.operations.resolve(Class.forName(System.getProperty("lsprivilege.diagnose.entry.type",
            DiagnoseVersionOperation::class.java.name)))
    }
}
