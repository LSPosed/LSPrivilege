package org.lsposed.lsprivilege.ui.component

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

@Composable
actual fun AppIconImage(modifier: Modifier, packageName: String, label: String) {
    AppIconPlaceholder(modifier)
}
