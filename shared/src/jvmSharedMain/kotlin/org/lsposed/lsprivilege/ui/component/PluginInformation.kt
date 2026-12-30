package org.lsposed.lsprivilege.ui.component

import androidx.compose.runtime.Composable
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode

data class PluginInformationField(val label: String, val value: String)

/** Theme-matched information group shared by plugin detail views. */
@Composable
fun PluginInformationGroup(title: String, fields: List<PluginInformationField>) {
    when (LocalUiMode.current) {
        UiMode.Material -> PluginInformationGroupMaterial(title, fields)
        UiMode.Miuix -> PluginInformationGroupMiuix(title, fields)
    }
}

@Composable
private fun PluginInformationGroupMaterial(title: String, fields: List<PluginInformationField>) =
    org.lsposed.lsprivilege.ui.component.material.PluginInformationGroupMaterial(title, fields)

@Composable
private fun PluginInformationGroupMiuix(title: String, fields: List<PluginInformationField>) =
    org.lsposed.lsprivilege.ui.component.miuix.PluginInformationGroupMiuix(title, fields)
