package org.lsposed.lsprivilege.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode

data class PluginInformationField(val label: String, val value: String)

@Composable
fun PluginInformationGroup(title: String, fields: List<PluginInformationField>) {
    PluginInformationGroup(title) {
        fields.forEach { field ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                PluginInformationText(field.label, secondary = true)
                SelectionContainer { PluginInformationText(field.value) }
            }
        }
    }
}

@Composable
fun PluginInformationGroup(title: String, content: @Composable () -> Unit) {
    when (LocalUiMode.current) {
        UiMode.Material -> org.lsposed.lsprivilege.ui.component.material.PluginInformationGroupMaterial(title, content)
        UiMode.Miuix -> org.lsposed.lsprivilege.ui.component.miuix.PluginInformationGroupMiuix(title, content)
    }
}

@Composable
fun PluginInformationText(text: String, secondary: Boolean = false) {
    when (LocalUiMode.current) {
        UiMode.Material -> androidx.compose.material3.Text(
            text, style = if (secondary) androidx.compose.material3.MaterialTheme.typography.bodySmall
                else androidx.compose.material3.MaterialTheme.typography.bodyMedium,
            color = if (secondary) androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant
                else androidx.compose.material3.MaterialTheme.colorScheme.onSurface,
        )
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Text(
            text, style = if (secondary) top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body2
                else top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body1,
            color = if (secondary) top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary
                else top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurface,
        )
    }
}

@Composable
fun PluginInformationDisclosure(title: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val state = stringResource(if (expanded) Res.string.plugin_details_expanded else Res.string.plugin_details_collapsed)
        val action = stringResource(if (expanded) Res.string.plugin_details_collapse else Res.string.plugin_details_expand)
        when (LocalUiMode.current) {
            UiMode.Material -> androidx.compose.material3.TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.semantics { stateDescription = state },
            ) { androidx.compose.material3.Text("$title · $action") }
            UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Text(
                "$title · $action",
                modifier = Modifier.heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = action) { expanded = !expanded }
                    .semantics { stateDescription = state }.wrapContentHeight(),
                style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.button,
                color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.primary,
            )
        }
        if (expanded) content()
    }
}
