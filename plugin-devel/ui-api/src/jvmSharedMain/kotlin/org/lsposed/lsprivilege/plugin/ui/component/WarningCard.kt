package org.lsposed.lsprivilege.plugin.ui.component

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.icon.Icons

/** Compact list-level notice with an independent details destination. */
@Composable
fun WarningCard(message: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    when (LocalUiMode.current) {
        UiMode.Material -> {
            val colors = androidx.compose.material3.MaterialTheme.colorScheme
            org.lsposed.lsprivilege.plugin.ui.component.material.TonalCard(
                modifier = modifier.fillMaxWidth(), containerColor = colors.errorContainer,
                contentColor = colors.onErrorContainer, onClick = onClick,
            ) {
                Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    androidx.compose.material3.Icon(Icons.Rounded.ErrorOutline.material, null)
                    androidx.compose.material3.Text(message, Modifier.weight(1f),
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium)
                    androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight.material, null)
                }
            }
        }
        UiMode.Miuix -> org.lsposed.lsprivilege.plugin.ui.component.miuix.WarningCard(
            message = message, modifier = modifier.fillMaxWidth(), onClick = onClick,
            action = { top.yukonga.miuix.kmp.basic.Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight.miuix, null) },
        )
    }
}
