package org.lsposed.lsprivilege.ui.component

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.component.miuix.GlassMenuItem
import org.lsposed.lsprivilege.ui.component.miuix.GlassMenuLayer
import org.lsposed.lsprivilege.ui.component.miuix.rememberGlassMenuState
import org.lsposed.lsprivilege.ui.util.LocalPageBackdrop
import top.yukonga.miuix.kmp.glass.GlassTransformPopup
import top.yukonga.miuix.kmp.glass.glassPopupAnchor
import top.yukonga.miuix.kmp.glass.rememberGlassPopupAnchor

/** Keeps the existing action button, with a native themed menu only when a choice is necessary. */
@Composable
fun ActionChoices(
    items: List<String>,
    onSelect: (Int) -> Unit,
    content: @Composable (onClick: () -> Unit) -> Unit,
) {
    if (items.size <= 1) {
        content { if (items.isNotEmpty()) onSelect(0) }
        return
    }
    when (LocalUiMode.current) {
        UiMode.Material -> {
            var expanded by remember { mutableStateOf(false) }
            Box {
                content { expanded = true }
                DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                    items.forEachIndexed { index, label ->
                        DropdownMenuItem(text = { Text(label) }, onClick = {
                            expanded = false
                            onSelect(index)
                        })
                    }
                }
            }
        }
        UiMode.Miuix -> {
            val anchor = rememberGlassPopupAnchor()
            val menu = rememberGlassMenuState()
            val backdrop = LocalPageBackdrop.current
            GlassMenuLayer(menu) {
                GlassTransformPopup(
                    show = menu.isOpen,
                    onDismissRequest = menu::dismiss,
                    anchor = anchor,
                    backdrop = backdrop,
                    anchorContent = { content {} },
                ) {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        items.forEachIndexed { index, label ->
                            GlassMenuItem(text = label, onClick = {
                                menu.dismiss()
                                onSelect(index)
                            })
                        }
                    }
                }
            }
            Box(Modifier.glassPopupAnchor(anchor, 18.dp)) {
                content(menu::open)
            }
        }
    }
}
