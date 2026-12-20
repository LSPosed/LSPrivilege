package org.lsposed.lsprivilege.ui.component

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.ui.util.AppIconCache


private data class IconKey(val uid: Int, val packageName: String, val sourceDir: String?)

@Composable
fun AppIconImage(
    modifier: Modifier = Modifier,
    applicationInfo: ApplicationInfo,
    label: String,
) {
    val density = LocalDensity.current
    val context = LocalContext.current
    val targetSizePx = with(density) { 48.dp.roundToPx() }

    val iconKey = IconKey(applicationInfo.uid, applicationInfo.packageName, applicationInfo.sourceDir)

    Box(modifier = modifier) {
        val initiallyCached = remember(iconKey) {
            AppIconCache.getCached(applicationInfo, targetSizePx) != null
        }

        var appBitmap by remember(iconKey) {
            mutableStateOf(AppIconCache.getCached(applicationInfo, targetSizePx))
        }

        if (!initiallyCached) {
            LaunchedEffect(iconKey) {
                appBitmap = AppIconCache.loadIcon(context, applicationInfo, targetSizePx)
            }
        }

        val icon = appBitmap
        if (initiallyCached && icon != null) {
            val imageBitmap = remember(icon) { icon.asImageBitmap() }
            Image(
                bitmap = imageBitmap,
                contentDescription = label,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            Crossfade(
                targetState = icon,
                animationSpec = tween(durationMillis = 150),
                label = "IconFade"
            ) { bitmap ->
                if (bitmap != null) {
                    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }
                    Image(
                        bitmap = imageBitmap,
                        contentDescription = label,
                        modifier = Modifier.fillMaxSize()
                    )
                } else {
                    AppIconPlaceholder(Modifier.fillMaxSize())
                }
            }
        }
    }
}
/**
 * Resolves and renders an installed application icon from a caller-supplied package identity.
 *
 * @param modifier Layout modifier for the icon slot.
 * @param packageName Android package identity projected by an outer adapter.
 * @param label Accessibility label used when the package icon is available.
 * @note Missing or invisible packages render the same reusable placeholder and never throw.
 */
@Composable
actual fun AppIconImage(
    modifier: Modifier,
    packageName: String,
    label: String,
) {
    val context = LocalContext.current
    val applicationInfo = remember(packageName) {
        runCatching { context.packageManager.getApplicationInfo(packageName, 0) }.getOrNull()
    }
    if (applicationInfo == null) {
        AppIconPlaceholder(modifier)
        return
    }
    AppIconImage(
        modifier = modifier,
        applicationInfo = applicationInfo,
        label = label,
    )
}

@Composable
fun AppIconImage(
    modifier: Modifier = Modifier,
    packageInfo: PackageInfo,
    label: String,
) {
    val appInfo = packageInfo.applicationInfo
    if (appInfo == null) {
        AppIconPlaceholder(modifier)
        return
    }
    AppIconImage(modifier, appInfo, label)
}
