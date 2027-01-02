package org.lsposed.lsprivilege.plugin.ui.component.markdown

import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.commonmark.parser.Parser
import org.commonmark.renderer.text.TextContentRenderer
import java.io.StringReader
import javax.swing.text.html.HTMLEditorKit

@Composable
actual fun GithubMarkdown(
    modifier: Modifier,
    content: String,
    isMarkdown: Boolean,
    onLoadingChange: (Boolean) -> Unit,
    containerColor: Color?,
    restrictedBaseUrl: String?,
) {
    val rendered = remember(content, isMarkdown) {
        if (isMarkdown) {
            TextContentRenderer.builder().build().render(Parser.builder().build().parse(content))
        } else {
            val document = HTMLEditorKit().createDefaultDocument()
            HTMLEditorKit().read(StringReader(content), document, 0)
            document.getText(0, document.length).trim()
        }
    }
    LaunchedEffect(rendered) { onLoadingChange(false) }
    Text(
        text = rendered,
        modifier = if (containerColor == null) modifier else modifier.background(containerColor),
    )
}
