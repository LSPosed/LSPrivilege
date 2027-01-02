package org.lsposed.lsprivilege.plugin.ui.platform

import androidx.compose.runtime.Composable
import javax.swing.UIManager

@Composable
actual fun platformOkText(): String = UIManager.getString("OptionPane.okButtonText") ?: "OK"

@Composable
actual fun platformCancelText(): String = UIManager.getString("OptionPane.cancelButtonText") ?: "Cancel"
