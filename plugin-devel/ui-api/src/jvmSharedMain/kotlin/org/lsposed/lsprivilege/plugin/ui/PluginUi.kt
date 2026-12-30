package org.lsposed.lsprivilege.plugin.ui

import androidx.compose.runtime.Composable
import org.lsposed.lsprivilege.plugin.api.ExtensionCardinality
import org.lsposed.lsprivilege.plugin.api.ExtensionPoint

@ExtensionPoint(id = "lsprivilege.pluginUi", cardinality = ExtensionCardinality.MULTIPLE)
interface PluginUi {
    val title: String

    @Composable
    fun Content()
}
