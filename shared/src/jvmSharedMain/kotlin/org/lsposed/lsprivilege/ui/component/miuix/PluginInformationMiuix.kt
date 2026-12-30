package org.lsposed.lsprivilege.ui.component.miuix

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.ui.component.PluginInformationField
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

@Composable
internal fun PluginInformationGroupMiuix(title: String, fields: List<PluginInformationField>) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        insideMargin = PaddingValues(16.dp),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(title, style = MiuixTheme.textStyles.title4, color = colorScheme.primary)
            fields.forEach { field ->
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(field.label, style = MiuixTheme.textStyles.body2, color = colorScheme.onSurfaceVariantSummary)
                    SelectionContainer {
                        Text(field.value, style = MiuixTheme.textStyles.body1, color = colorScheme.onSurface)
                    }
                }
            }
        }
    }
}
