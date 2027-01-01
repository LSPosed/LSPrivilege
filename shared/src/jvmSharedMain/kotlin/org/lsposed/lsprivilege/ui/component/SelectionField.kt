package org.lsposed.lsprivilege.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.icon.Icons
import org.lsposed.lsprivilege.ui.util.LocalPageBackdrop
import top.yukonga.miuix.kmp.basic.Card as MiuixCard
import top.yukonga.miuix.kmp.glass.GlassDropdownPreference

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
) {
    val summary = selectedLabel ?: items.getOrNull(selectedIndex) ?: placeholder
    when (LocalUiMode.current) {
        UiMode.Material -> {
            var expanded by remember { mutableStateOf(false) }
            val row: @Composable () -> Unit = {
                Box {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        headlineContent = { Text(title) },
                        supportingContent = { Text(summary) },
                        trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight.material, null) },
                        modifier = Modifier.clickable(enabled = enabled && items.isNotEmpty()) { expanded = true },
                    )
                    DropdownMenu(expanded = expanded && enabled && items.isNotEmpty(), onDismissRequest = { expanded = false }) {
                        items.forEachIndexed { index, label ->
                            SelectableDropdownMenuItem(text = { Text(label) }, selected = index == selectedIndex,
                                shapes = androidx.compose.material3.MenuDefaults.itemShape(index = index, count = items.size),
                                selectedLeadingIcon = { Icon(Icons.Filled.Check.material, null) }, onClick = {
                                expanded = false
                                onSelect(index)
                            })
                        }
                    }
                }
            }
            if (grouped) Box(modifier.fillMaxWidth()) { row() }
            else org.lsposed.lsprivilege.ui.component.material.TonalCard(modifier.fillMaxWidth()) { row() }
        }
        UiMode.Miuix -> {
            val row: @Composable () -> Unit = {
                GlassDropdownPreference(
                    title = title,
                    summary = summary,
                    items = items,
                    selectedIndex = selectedIndex,
                    showValue = false,
                    enabled = enabled && items.isNotEmpty(),
                    onSelectedIndexChange = onSelect,
                    backdrop = LocalPageBackdrop.current,
                    modifier = Modifier,
                )
            }
            if (grouped) Box(modifier.fillMaxWidth()) { row() }
            else MiuixCard(modifier.fillMaxWidth()) { row() }
        }
    }
}
