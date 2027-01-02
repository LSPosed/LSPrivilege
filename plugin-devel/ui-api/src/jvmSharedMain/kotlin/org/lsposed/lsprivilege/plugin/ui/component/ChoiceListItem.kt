package org.lsposed.lsprivilege.plugin.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.icon.Icons

/** A wrapping navigation or radio row with visible secondary identity in both themes. */
@Composable
fun ChoiceListItem(
    title: String,
    summary: String?,
    detail: String? = null,
    selected: Boolean? = null,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    leadingContent: @Composable (() -> Unit)? = null,
    grouped: Boolean = false,
    onClick: () -> Unit,
) {
    when (LocalUiMode.current) {
        UiMode.Material -> androidx.compose.material3.ListItem(
            modifier = modifier.heightIn(min = 48.dp).then(
                if (selected == null) Modifier.clickable(enabled = enabled, onClick = onClick)
                else Modifier.selectable(selected = selected, enabled = enabled, role = Role.RadioButton, onClick = onClick),
            ),
            colors = if (grouped) androidx.compose.material3.ListItemDefaults.colors(
                containerColor = androidx.compose.ui.graphics.Color.Transparent,
            ) else androidx.compose.material3.ListItemDefaults.colors(),
            headlineContent = { androidx.compose.material3.Text(title) },
            leadingContent = leadingContent,
            supportingContent = if (summary == null && detail == null) null else ({
                Column {
                    summary?.let { androidx.compose.material3.Text(it) }
                    detail?.let { androidx.compose.material3.Text(it, style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }),
            trailingContent = {
                if (selected == null) androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight.material, null)
                else androidx.compose.material3.RadioButton(selected, null, enabled = enabled)
            },
        )
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.BasicComponent(
            modifier = modifier.heightIn(min = 48.dp).semantics {
                if (selected != null) this.selected = selected
            },
            role = if (selected != null) Role.RadioButton else Role.Button,
            enabled = enabled,
            onClick = onClick,
            startAction = leadingContent,
            endActions = {
                if (selected == null) top.yukonga.miuix.kmp.basic.Icon(
                    Icons.AutoMirrored.Filled.KeyboardArrowRight.material, null,
                    tint = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurface,
                ) else top.yukonga.miuix.kmp.basic.RadioButton(selected, null, enabled = enabled)
            },
        ) {
            top.yukonga.miuix.kmp.basic.Text(title, style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body1)
            summary?.let { top.yukonga.miuix.kmp.basic.Text(it, style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.body2) }
            detail?.let { top.yukonga.miuix.kmp.basic.Text(it, style = top.yukonga.miuix.kmp.theme.MiuixTheme.textStyles.footnote1) }
        }
    }
}
