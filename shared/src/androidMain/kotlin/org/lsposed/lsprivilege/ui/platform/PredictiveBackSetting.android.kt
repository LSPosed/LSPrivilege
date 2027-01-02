package org.lsposed.lsprivilege.ui.platform

import org.lsposed.lsprivilege.plugin.ui.platform.*

import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

@Composable
internal actual fun rememberPredictiveBackSettingApplier(): ((Boolean) -> Unit)? {
    val context = LocalContext.current
    val activity = LocalActivity.current
    return remember(context, activity) {
        { enabled ->
            setPredictiveBackCallbackEnabled(context.applicationInfo, enabled)
            activity?.recreate()
        }
    }
}
