package org.lsposed.lsprivilege.plugin.ui.component

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.kit.LocalUiKit
import org.lsposed.lsprivilege.plugin.ui.kit.Spacing
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Fixed page action above the navigation area supplied by the containing shell. */
@Composable
fun RunActionBar(
    text: String,
    enabled: Boolean,
    bottomInset: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val background = when (LocalUiMode.current) {
        UiMode.Material -> MaterialTheme.colorScheme.surfaceContainer
        UiMode.Miuix -> MiuixTheme.colorScheme.surface
    }
    Box(modifier.fillMaxWidth().padding(bottom = bottomInset).background(background)
        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
        .padding(start = Spacing.lg, end = Spacing.lg, top = Spacing.md, bottom = Spacing.md)) {
        LocalUiKit.current.PrimaryButton(text, enabled, onClick)
    }
}
