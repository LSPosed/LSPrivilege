package org.lsposed.lsprivilege.plugin.ui.component.miuix


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun PluginInformationGroupMiuix(title: String, rows: (@Composable () -> Unit)?, content: (@Composable () -> Unit)?) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, modifier = Modifier.padding(horizontal = 16.dp),
            style = MiuixTheme.textStyles.subtitle,
            color = MiuixTheme.colorScheme.onBackgroundVariant)
        Card(modifier = Modifier.fillMaxWidth(), insideMargin = PaddingValues(vertical = 16.dp)) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (content != null) org.lsposed.lsprivilege.plugin.ui.component.PluginInformationContent(content)
                rows?.invoke()
            }
        }
    }
}
