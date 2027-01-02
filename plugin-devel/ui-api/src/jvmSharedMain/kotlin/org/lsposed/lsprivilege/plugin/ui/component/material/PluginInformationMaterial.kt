package org.lsposed.lsprivilege.plugin.ui.component.material


import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun PluginInformationGroupMaterial(title: String, rows: (@Composable () -> Unit)?, content: (@Composable () -> Unit)?) {
    TonalCard(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            org.lsposed.lsprivilege.plugin.ui.component.PluginInformationContent {
                Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                content?.invoke()
            }
            rows?.invoke()
        }
    }
}
