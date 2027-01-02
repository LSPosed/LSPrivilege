package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

import android.widget.Toast
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
actual fun rememberPlatformMessage(): (String) -> Unit {
    val context = LocalContext.current
    return remember(context) {
        { message -> Toast.makeText(context, message, Toast.LENGTH_SHORT).show() }
    }
}
