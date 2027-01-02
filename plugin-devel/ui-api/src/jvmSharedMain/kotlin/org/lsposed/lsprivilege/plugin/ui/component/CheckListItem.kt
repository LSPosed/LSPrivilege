package org.lsposed.lsprivilege.plugin.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode

@Composable
fun CheckListItem(
    title: String,
    summary: String? = null,
    checked: Boolean,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onChange: (Boolean) -> Unit,
) {
    val row = modifier.heightIn(min = 48.dp)
        .toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = onChange)
    when (LocalUiMode.current) {
        UiMode.Material -> androidx.compose.material3.ListItem(
            modifier = row,
            colors = androidx.compose.material3.ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
            headlineContent = { androidx.compose.material3.Text(title) },
            supportingContent = if (summary == null) null else ({ androidx.compose.material3.Text(summary) }),
            trailingContent = { androidx.compose.material3.Checkbox(checked, null, enabled = enabled) },
        )
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.BasicComponent(
            modifier = row,
            enabled = enabled,
            endActions = { top.yukonga.miuix.kmp.basic.Checkbox(checked = checked, onCheckedChange = null, enabled = enabled) },
        ) {
            Column {
                top.yukonga.miuix.kmp.basic.Text(title, style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body1)
                summary?.let { top.yukonga.miuix.kmp.basic.Text(it, style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body2, color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary) }
            }
        }
    }
}
