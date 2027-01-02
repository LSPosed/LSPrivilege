package org.lsposed.lsprivilege.plugin.ui.component.markdown

import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.jsoup.nodes.Element
import org.lsposed.lsprivilege.plugin.ui.resources.document_image_deferred
import java.util.Base64

/** Desktop keeps a native document surface; Android owns the upstream animated/SVG decoder. */
internal actual class DocumentImage(
    actual val width: Dp, actual val height: Dp, actual val alt: String,
    private val bitmap: ImageBitmap?,
) {
    @Composable actual fun Content(onClick: (() -> Unit)?, modifier: Modifier) {
        Box(modifier.size(width, height).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)) {
            if (bitmap != null) Image(bitmap, alt)
            else org.lsposed.lsprivilege.plugin.ui.component.PluginInformationText(alt, secondary = true)
        }
    }
}
internal actual class DocumentImageSelections actual constructor()

@Composable
internal actual fun rememberDocumentImage(
    element: Element, baseUrl: String?, selections: DocumentImageSelections,
    availableWidth: Dp, documentWidth: Dp, currentColor: Color,
): DocumentImage {
    val source = element.attr("src")
    val bitmap = remember(source) {
        if (!source.startsWith("data:image/") || ";base64," !in source || source.length > 256 * 1024) null
        else runCatching {
            val encoded = Base64.getDecoder().decode(source.substringAfter(";base64,"))
            val image = org.jetbrains.skia.Image.makeFromEncoded(encoded)
            if (image.width > 8192 || image.height > 8192 || image.width.toLong() * image.height > 24L * 1024 * 1024) null
            else image.toComposeImageBitmap()
        }.getOrNull()
    }
    val unavailable = org.jetbrains.compose.resources.stringResource(
        org.lsposed.lsprivilege.plugin.ui.resources.Res.string.document_image_deferred)
    val alt = element.attr("alt").ifBlank { unavailable }
    val width = (element.attr("width").toFloatOrNull()?.dp ?: bitmap?.width?.dp ?: 180.dp)
        .coerceAtMost(availableWidth.takeIf { it.value.isFinite() } ?: 180.dp)
    val height = element.attr("height").toFloatOrNull()?.dp ?: bitmap?.let { width * it.height.toFloat() / it.width } ?: 28.dp
    return DocumentImage(width, height, alt, bitmap)
}

internal actual fun documentTableHeaderScope(): androidx.compose.ui.semantics.SemanticsPropertyKey<String> =
    androidx.compose.ui.semantics.SemanticsPropertyKey<String>("TableHeaderScope")
