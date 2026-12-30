package org.lsposed.lsprivilege.ui.component.statuscard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.ui.icon.Icons
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun StatusCardMiuix(
    title: String,
    icon: ImageVector,
    tone: StatusCardTone,
    onClick: () -> Unit,
    modifier: Modifier,
    description: String?,
    note: String?,
) {
    val colors = MiuixTheme.colorScheme
    val (container, content) = when (tone) {
        StatusCardTone.Neutral -> colors.surfaceContainerHigh to colors.onSurface
        StatusCardTone.Positive -> colors.primaryContainer to colors.onPrimaryContainer
        StatusCardTone.Warning -> colors.tertiaryContainer to colors.onTertiaryContainer
        StatusCardTone.Error -> colors.errorContainer to colors.onErrorContainer
    }
    Card(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        colors = CardDefaults.defaultColors(color = container, contentColor = content),
        showIndication = true,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(48.dp), tint = content)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(title, style = MiuixTheme.textStyles.title2, color = content)
                description?.let {
                    Text(it, style = MiuixTheme.textStyles.body2, color = content)
                }
                note?.let {
                    Text(it, style = MiuixTheme.textStyles.footnote1, color = content)
                }
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight.miuix,
                contentDescription = null,
                tint = content,
            )
        }
    }
}
