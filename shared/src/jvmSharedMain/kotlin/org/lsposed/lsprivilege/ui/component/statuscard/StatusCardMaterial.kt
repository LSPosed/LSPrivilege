package org.lsposed.lsprivilege.ui.component.statuscard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import org.lsposed.lsprivilege.ui.component.material.TonalCard
import org.lsposed.lsprivilege.ui.icon.Icons

@Composable
internal fun StatusCardMaterial(
    title: String,
    icon: ImageVector,
    tone: StatusCardTone,
    onClick: () -> Unit,
    modifier: Modifier,
    description: String?,
    note: String?,
) {
    val colors = MaterialTheme.colorScheme
    val (container, content) = when (tone) {
        StatusCardTone.Neutral -> colors.surfaceContainerHigh to colors.onSurface
        StatusCardTone.Positive -> colors.primaryContainer to colors.onPrimaryContainer
        StatusCardTone.Warning -> colors.tertiaryContainer to colors.onTertiaryContainer
        StatusCardTone.Error -> colors.errorContainer to colors.onErrorContainer
    }
    TonalCard(
        modifier = modifier.fillMaxWidth(),
        containerColor = container,
        contentColor = content,
        onClick = onClick,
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
                Text(title, style = MaterialTheme.typography.headlineSmall, color = content)
                description?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = content)
                }
                note?.let {
                    Text(it, style = MaterialTheme.typography.labelMedium, color = content)
                }
            }
            Icon(
                Icons.AutoMirrored.Filled.KeyboardArrowRight.material,
                contentDescription = null,
                tint = content,
            )
        }
    }
}
