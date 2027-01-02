package org.lsposed.lsprivilege.plugin.ui.component

import androidx.compose.runtime.Composable
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.plugin.ui.resources.Res
import org.lsposed.lsprivilege.plugin.ui.resources.action_back
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.icon.Icons

/** Standard child-page navigation, rendered by the active theme. */
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    when (LocalUiMode.current) {
        UiMode.Material -> androidx.compose.material3.TopAppBar(
            title = { androidx.compose.material3.Text(title) },
            actions = { actions() },
            navigationIcon = {
                TopBarAction(Icons.AutoMirrored.Filled.ArrowBack.material, stringResource(Res.string.action_back), onBack)
            },
        )
        UiMode.Miuix -> top.yukonga.miuix.kmp.basic.SmallTopAppBar(
            title = title,
            actions = { actions() },
            navigationIcon = {
                TopBarAction(Icons.AutoMirrored.Filled.ArrowBack.material, stringResource(Res.string.action_back), onBack)
            },
        )
    }
}
