package org.lsposed.lsprivilege.ui.component.rebootlistpopup

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import org.jetbrains.compose.resources.stringResource
import org.jetbrains.compose.resources.StringResource
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import org.lsposed.lsprivilege.plugin.ui.component.CapabilityGate
import org.lsposed.lsprivilege.plugin.ui.component.dialog.rememberConfirmDialog

data class RebootListOption(
    val labelRes: StringResource,
    val reason: String,
)

fun getRebootListOption(supportsUserspaceReboot: Boolean): List<RebootListOption> {
    return buildList {
        add(RebootListOption(Res.string.reboot, ""))
        if (supportsUserspaceReboot) {
            add(RebootListOption(Res.string.reboot_userspace, "userspace"))
        }
        add(RebootListOption(Res.string.reboot_soft, "soft_reboot"))
        add(RebootListOption(Res.string.reboot_recovery, "recovery"))
        add(RebootListOption(Res.string.reboot_bootloader, "bootloader"))
        add(RebootListOption(Res.string.reboot_download, "download"))
        add(RebootListOption(Res.string.reboot_edl, "edl"))
    }
}

/** Wraps a caller-owned reboot action with optional confirmation for a plain reboot. */
@Composable
fun rememberRebootAction(
    confirmPlainReboot: Boolean,
    onReboot: (String) -> Unit,
): (String) -> Unit {
    val title = stringResource(Res.string.reboot)
    val message = stringResource(Res.string.jailbreak_reboot_warning)
    val currentOnReboot by rememberUpdatedState(onReboot)
    val confirmDialog = rememberConfirmDialog(onConfirm = { currentOnReboot("") })

    return remember(title, message, confirmDialog, confirmPlainReboot) {
        { reason ->
            if (confirmPlainReboot && reason.isEmpty()) {
                confirmDialog.showConfirm(title = title, content = message)
            } else {
                currentOnReboot(reason)
            }
        }
    }
}

@Composable
fun RebootListPopup(
    available: Boolean,
    supportsUserspaceReboot: Boolean,
    confirmPlainReboot: Boolean,
    onReboot: (String) -> Unit,
) {
    val options = remember(supportsUserspaceReboot) {
        getRebootListOption(supportsUserspaceReboot)
    }
    val guardedReboot = rememberRebootAction(confirmPlainReboot, onReboot)
    CapabilityGate(available) {
        when (LocalUiMode.current) {
            UiMode.Miuix -> RebootListPopupMiuix(options = options, onReboot = guardedReboot)
            UiMode.Material -> RebootListPopupMaterial(options = options, onReboot = guardedReboot)
        }
    }
}
