package org.lsposed.lsprivilege.ui.component

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.icon.Icons
import org.lsposed.lsprivilege.ui.util.LocalPageBackdrop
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
) {
    val summary = selectedLabel ?: items.getOrNull(selectedIndex) ?: placeholder
    when (LocalUiMode.current) {
        UiMode.Material -> {
            var expanded by remember { mutableStateOf(false) }
            Box(modifier) {
                ListItem(
                    headlineContent = { Text(title) },
                    supportingContent = { Text(summary) },
                    trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight.material, null) },
                    modifier = Modifier.clickable(enabled = items.isNotEmpty()) { expanded = true },
                )
                DropdownMenu(expanded = expanded && items.isNotEmpty(), onDismissRequest = { expanded = false }) {
                    items.forEachIndexed { index, label ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            expanded = false
                            onSelect(index)
                        })
                    }
                }
            }
        }
        UiMode.Miuix -> GlassDropdownPreference(
            title = title,
            summary = summary,
            items = items,
            selectedIndex = selectedIndex,
            showValue = false,
            enabled = items.isNotEmpty(),
            onSelectedIndexChange = onSelect,
            backdrop = LocalPageBackdrop.current,
            modifier = modifier,
        )
    }
}
