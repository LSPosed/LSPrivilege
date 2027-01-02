package org.lsposed.lsprivilege.plugin.ui.component

import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode

/** A native themed action with the shared minimum touch target. */
@Composable
fun ActionButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    when (LocalUiMode.current) {
        UiMode.Material -> androidx.compose.material3.Button(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), enabled = enabled) {
            androidx.compose.material3.Text(text)
        }
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Button(onClick = onClick, modifier = modifier.heightIn(min = 48.dp), enabled = enabled) {
            top.yukonga.miuix.kmp.basic.Text(text)
        }
    }
}
