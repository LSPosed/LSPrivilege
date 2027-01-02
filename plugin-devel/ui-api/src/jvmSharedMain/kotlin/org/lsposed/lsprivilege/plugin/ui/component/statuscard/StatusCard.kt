package org.lsposed.lsprivilege.plugin.ui.component.statuscard

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.icon.IconPair

enum class StatusCardTone { Neutral, Positive, Warning, Error }

@Composable
fun StatusCard(
    title: String,
    icon: IconPair,
    tone: StatusCardTone,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    note: String? = null,
    footer: (@Composable () -> Unit)? = null,
) {
    when (LocalUiMode.current) {
        UiMode.Material -> StatusCardMaterial(
            title, icon.material, tone, onClick, modifier, description, note, footer,
        )
        UiMode.Miuix -> StatusCardMiuix(
            title, icon.miuix, tone, onClick, modifier, description, note, footer,
        )
    }
}
