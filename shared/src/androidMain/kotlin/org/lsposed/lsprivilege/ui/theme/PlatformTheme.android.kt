package org.lsposed.lsprivilege.ui.theme

import org.lsposed.lsprivilege.plugin.ui.theme.*

import android.app.Activity
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.core.view.WindowInsetsControllerCompat

@Composable
actual fun platformDynamicColorSeed(isDark: Boolean): Color? {
    val context = LocalContext.current
    return (if (isDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)).primary
}

@Composable
actual fun PlatformSystemBarAppearance(isDark: Boolean) {
    val context = LocalContext.current
    LaunchedEffect(context, isDark) {
        val activity = context as? Activity ?: return@LaunchedEffect
        (activity as? ComponentActivity)?.enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(
                AndroidColor.TRANSPARENT,
                AndroidColor.TRANSPARENT,
            ) { isDark },
            navigationBarStyle = SystemBarStyle.auto(
                AndroidColor.TRANSPARENT,
                AndroidColor.TRANSPARENT,
            ) { isDark },
        )
        val window = activity.window
        window.isNavigationBarContrastEnforced = false
        WindowInsetsControllerCompat(window, window.decorView).apply {
            isAppearanceLightStatusBars = !isDark
            isAppearanceLightNavigationBars = !isDark
        }
    }
}
