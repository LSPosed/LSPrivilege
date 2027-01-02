package org.lsposed.lsprivilege.plugin.ui.component

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.util.LocalPageBackdrop
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference
import top.yukonga.miuix.kmp.basic.DropdownEntry
import top.yukonga.miuix.kmp.basic.DropdownItem

/** A selection stays visible when empty; both themes open a menu rather than cycling values. */
@Composable
fun SelectionField(
    title: String,
    items: List<String>,
    selectedIndex: Int,
    placeholder: String,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    selectedLabel: String? = null,
    grouped: Boolean = false,
    enabled: Boolean = true,
    metadata: String? = null,
    description: String? = null,
) {
    val summary = selectedLabel ?: items.getOrNull(selectedIndex) ?: placeholder
    val supporting: (@Composable () -> Unit)? = if (metadata != null || description != null) ({
        Column {
            when (LocalUiMode.current) {
                UiMode.Material -> {
                    metadata?.let { androidx.compose.material3.Text(it,
                        style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant) }
                    description?.takeIf(String::isNotBlank)?.let { androidx.compose.material3.Text(it,
                        style = androidx.compose.material3.MaterialTheme.typography.bodyMedium,
                        color = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant) }
                }
                UiMode.Miuix -> {
                    metadata?.let { top.yukonga.miuix.kmp.basic.Text(it, fontSize = 12.sp,
                        fontWeight = FontWeight(550),
                        color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary) }
                    description?.takeIf(String::isNotBlank)?.let { top.yukonga.miuix.kmp.basic.Text(it,
                        fontSize = 14.sp,
                        color = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurfaceVariantSummary) }
                }
            }
        }
    }) else null
    when (LocalUiMode.current) {
        UiMode.Material -> {
            val row: @Composable () -> Unit = {
                org.lsposed.lsprivilege.plugin.ui.component.material.SegmentedDropdownItem(
                    title = title,
                    summary = if (supporting == null) summary else null,
                    supportingContent = supporting,
                    items = items,
                    selectedIndex = selectedIndex,
                    showValue = false,
                    enabled = enabled && items.isNotEmpty(),
                    onItemSelected = onSelect,
                )
            }
            if (grouped || org.lsposed.lsprivilege.plugin.ui.component.material.LocalListItemShapes.current != null) {
                Box(modifier.fillMaxWidth()) { row() }
            } else {
                org.lsposed.lsprivilege.plugin.ui.component.material.SegmentedColumn(modifier.fillMaxWidth()) {
                    item { row() }
                }
            }
        }
        UiMode.Miuix -> {
            val row: @Composable () -> Unit = {
                GlassDropdownPreference(
                    title = title,
                    summary = if (supporting == null) summary else null,
                    bottomAction = supporting,
                    // Miuix menu titles are single-line; preserve the caller's supporting text separately.
                    entry = DropdownEntry(items = items.mapIndexed { index, label ->
                        DropdownItem(
                            text = label.substringBefore('\n'),
                            summary = label.substringAfter('\n', "").takeIf(String::isNotEmpty),
                            selected = index == selectedIndex,
                            enabled = enabled,
                            onClick = { onSelect(index) },
                        )
                    }),
                    showValue = false,
                    enabled = enabled && items.isNotEmpty(),
                    backdrop = LocalPageBackdrop.current,
                    modifier = Modifier,
                )
            }
            if (grouped) Box(modifier.fillMaxWidth()) { row() }
            else MiuixCard(modifier.fillMaxWidth()) { row() }
        }
    }
}
