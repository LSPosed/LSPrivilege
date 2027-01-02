package org.lsposed.lsprivilege.plugin.ui.component.markdown

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import org.jsoup.nodes.Element

internal expect class DocumentImage {
    val width: Dp
    val height: Dp
    val alt: String
    @Composable fun Content(onClick: (() -> Unit)? = null, modifier: Modifier = Modifier)
}

internal expect class DocumentImageSelections()

@Composable
internal expect fun rememberDocumentImage(
    element: Element, baseUrl: String?, selections: DocumentImageSelections,
    availableWidth: Dp, documentWidth: Dp = availableWidth, currentColor: Color = Color.Black,
): DocumentImage
