package org.lsposed.lsprivilege.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.util.LocalPageBackdrop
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
) {
    val summary = selectedLabel ?: items.getOrNull(selectedIndex) ?: placeholder
    when (LocalUiMode.current) {
        UiMode.Material -> {
            val row: @Composable () -> Unit = {
                org.lsposed.lsprivilege.ui.component.material.SegmentedDropdownItem(
                    title = title,
                    summary = summary,
                    items = items,
                    selectedIndex = selectedIndex,
                    showValue = false,
                    enabled = enabled && items.isNotEmpty(),
                    onItemSelected = onSelect,
                )
            }
            if (grouped || org.lsposed.lsprivilege.ui.component.material.LocalListItemShapes.current != null) {
                Box(modifier.fillMaxWidth()) { row() }
            } else {
                org.lsposed.lsprivilege.ui.component.material.SegmentedColumn(modifier.fillMaxWidth()) {
                    item { row() }
                }
            }
        }
        UiMode.Miuix -> {
            val row: @Composable () -> Unit = {
                GlassDropdownPreference(
                    title = title,
                    summary = summary,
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
