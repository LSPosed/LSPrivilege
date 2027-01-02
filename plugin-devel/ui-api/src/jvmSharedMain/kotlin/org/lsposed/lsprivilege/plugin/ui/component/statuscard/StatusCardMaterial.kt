package org.lsposed.lsprivilege.plugin.ui.component.statuscard

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.plugin.ui.component.material.TonalCard

@Composable
internal fun StatusCardMaterial(
    title: String,
    icon: ImageVector,
    tone: StatusCardTone,
    onClick: () -> Unit,
    modifier: Modifier,
    description: String?,
    note: String?,
    footer: (@Composable () -> Unit)?,
) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (tone) {
        StatusCardTone.Neutral -> colors.surfaceContainerHigh to colors.onSurface
        StatusCardTone.Positive -> colors.secondaryContainer to colors.onSecondaryContainer
        StatusCardTone.Warning -> colors.tertiaryContainer to colors.onTertiaryContainer
        StatusCardTone.Error -> colors.errorContainer to colors.onErrorContainer
    }
    TonalCard(
        modifier = modifier.fillMaxWidth(),
        containerColor = container,
        contentColor = content,
        onClick = onClick,
    ) {
        androidx.compose.foundation.layout.Box {
            androidx.compose.foundation.layout.Box(
                Modifier.matchParentSize().offset(27.dp, 31.dp),
                contentAlignment = Alignment.BottomEnd,
            ) {
                Icon(icon, contentDescription = null, modifier = Modifier.size(110.dp),
                    tint = content.copy(alpha = 0.22f))
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge,
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold, color = content)
                description?.let {
                    androidx.compose.foundation.layout.Spacer(Modifier.height(1.dp))
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = content)
                }
                note?.let {
                    androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall, color = content)
                }
                footer?.let {
                    androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
                    it()
                }
            }
        }
    }
}
