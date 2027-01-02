package org.lsposed.lsprivilege.plugin.ui.component

import androidx.compose.foundation.Image
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.decodeToImageBitmap
import org.lsposed.lsprivilege.plugin.api.PluginFileOpenResult
import org.lsposed.lsprivilege.plugin.api.PluginManifestIconRef
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.icon.Icons
import java.io.ByteArrayOutputStream

/** Uses the captured resource capability, never a resource id resolved against the current plugin. */
@Composable
fun PluginIcon(icon: PluginManifestIconRef?, modifier: Modifier = Modifier) {
    val bitmap by produceState<ImageBitmap?>(null, icon) {
        value = null
        val reference = icon ?: return@produceState
        value = withContext(Dispatchers.IO) {
            try {
                val opened = reference.open() as? PluginFileOpenResult.Found ?: return@withContext null
                opened.source.use { source ->
                    val bytes = ByteArrayOutputStream()
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = source.read(buffer, 0, buffer.size)
                        if (count < 0) break
                        if (count > 0) bytes.write(buffer, 0, count)
                    }
                    bytes.toByteArray().decodeToImageBitmap()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            }
        }
    }
    val image = bitmap
    if (image != null) {
        Image(image, contentDescription = null, modifier = modifier)
    } else when (LocalUiMode.current) {
        UiMode.Material -> androidx.compose.material3.Icon(Icons.Filled.Extension.material, null, modifier)
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.Icon(Icons.Filled.Extension.miuix, null, modifier)
    }
}
