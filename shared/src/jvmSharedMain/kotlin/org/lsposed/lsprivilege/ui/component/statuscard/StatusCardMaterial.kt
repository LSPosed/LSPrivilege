package org.lsposed.lsprivilege.ui.component.statuscard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.graphics.Color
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
        ListItem(
            colors = ListItemDefaults.colors(containerColor = Color.Transparent,
                headlineColor = content, supportingColor = content.copy(alpha = 0.7f),
                leadingIconColor = content),
            leadingContent = { Icon(icon, contentDescription = null) },
            headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
            supportingContent = if (description != null || note != null) ({
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    description?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    note?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }) else null,
        )
    }
}
