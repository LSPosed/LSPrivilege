package org.lsposed.lsprivilege.ui.component

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.Res
import org.lsposed.lsprivilege.shared.generated.resources.action_back
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.icon.Icons

/** Standard child-page navigation, rendered by the active theme. */
@Composable
fun BackTopBar(title: String, onBack: () -> Unit) {
    when (LocalUiMode.current) {
        UiMode.Material -> androidx.compose.material3.TopAppBar(
            title = { androidx.compose.material3.Text(title) },
            navigationIcon = {
                androidx.compose.material3.IconButton(onClick = onBack) {
                    androidx.compose.material3.Icon(Icons.AutoMirrored.Filled.ArrowBack.material, stringResource(Res.string.action_back))
                }
            },
        )
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.SmallTopAppBar(
            title = title,
            navigationIcon = {
                top.yukonga.miuix.kmp.basic.IconButton(onClick = onBack) {
                    top.yukonga.miuix.kmp.basic.Icon(
                        Icons.AutoMirrored.Filled.ArrowBack.material,
                        stringResource(Res.string.action_back),
                        tint = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme.onSurface,
                    )
                }
            },
        )
    }
}
