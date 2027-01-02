package org.lsposed.lsprivilege.ui.component.rebootlistpopup

import org.lsposed.lsprivilege.plugin.ui.icon.Icons as ProjectIcons

import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.plugin.ui.component.ListPopupDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.basic.ListPopupColumn
import top.yukonga.miuix.kmp.basic.PopupPositionProvider
import top.yukonga.miuix.kmp.overlay.OverlayListPopup
import top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme

@Composable
fun RebootListPopupMiuix(
    options: List<RebootListOption>,
    onReboot: (String) -> Unit,
    modifier: Modifier = Modifier,
    alignment: PopupPositionProvider.Align = PopupPositionProvider.Align.TopEnd
) {
    val showTopPopup = remember { mutableStateOf(false) }
    IconButton(
        modifier = modifier,
        onClick = { showTopPopup.value = true },
        holdDownState = showTopPopup.value
    ) {
        Icon(
            imageVector = ProjectIcons.Filled.Close2.miuix,
            contentDescription = stringResource(resource = Res.string.reboot),
            tint = colorScheme.onBackground
        )
    }
    OverlayListPopup(
        show = showTopPopup.value,
        popupPositionProvider = ListPopupDefaults.MenuPositionProvider,
        alignment = alignment,
        onDismissRequest = {
            showTopPopup.value = false
        },
        content = {
            ListPopupColumn {
                options.forEachIndexed { idx, option ->
                    RebootDropdownItem(
                        option = option,
                        showTopPopup = showTopPopup,
                        optionSize = options.size,
                        index = idx,
                        onReboot = onReboot
                    )
                }
            }
        }
    )
}

@Composable
fun RebootDropdownItem(
    option: RebootListOption,
    showTopPopup: MutableState<Boolean>,
    optionSize: Int,
    index: Int,
    onReboot: (String) -> Unit,
) {
    org.lsposed.lsprivilege.plugin.ui.component.miuix.DropdownItem(
        text = stringResource(option.labelRes),
        optionSize = optionSize,
        onSelectedIndexChange = {
            showTopPopup.value = false
            onReboot(option.reason)
        },
        index = index
    )
}
