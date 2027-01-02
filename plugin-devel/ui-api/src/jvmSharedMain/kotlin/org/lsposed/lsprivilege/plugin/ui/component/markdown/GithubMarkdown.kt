package org.lsposed.lsprivilege.plugin.ui.component.markdown

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

/** Renders Markdown or HTML using the platform's rich-content surface. */
@Composable
expect fun GithubMarkdown(
    modifier: Modifier = Modifier,
    content: String,
    isMarkdown: Boolean = false,
    onLoadingChange: (Boolean) -> Unit = {},
    containerColor: Color? = null,
    restrictedBaseUrl: String? = null,
)
