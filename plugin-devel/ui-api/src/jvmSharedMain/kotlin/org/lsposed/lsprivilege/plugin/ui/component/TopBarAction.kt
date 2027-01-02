package org.lsposed.lsprivilege.plugin.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode

@Composable
fun TopBarAction(icon: ImageVector, label: String, onClick: () -> Unit) {
    when (LocalUiMode.current) {
        UiMode.Material -> androidx.compose.material3.IconButton(onClick = onClick) {
            androidx.compose.material3.Icon(icon, contentDescription = label)
        }
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.IconButton(onClick = onClick) {
            top.yukonga.miuix.kmp.basic.Icon(
                icon, contentDescription = label,
                tint = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurface,
            )
        }
    }
}
