package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import javax.swing.JOptionPane

@Composable
actual fun rememberPlatformMessage(): (String) -> Unit = remember {
    { message -> JOptionPane.showMessageDialog(null, message) }
}
