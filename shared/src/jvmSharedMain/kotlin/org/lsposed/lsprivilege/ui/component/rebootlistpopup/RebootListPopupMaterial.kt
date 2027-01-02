package org.lsposed.lsprivilege.ui.component.rebootlistpopup

import org.lsposed.lsprivilege.plugin.ui.icon.Icons as ProjectIcons

import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.*

@Composable
fun RebootDropdownItems(
    options: List<RebootListOption>,
    onItemClick: (String) -> Unit,
) {
    options.forEachIndexed { index, option ->
        SelectableDropdownMenuItem(
            selected = false,
            onClick = { onItemClick(option.reason) },
            text = { Text("  " + stringResource(option.labelRes)) },
            shapes = MenuDefaults.itemShape(index = index, count = options.size),
        )
    }
}

@Composable
fun RebootListPopupMaterial(
    options: List<RebootListOption>,
    onReboot: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }

    IconButton(onClick = { expanded = true }) {
        Icon(
            imageVector = ProjectIcons.Filled.PowerSettingsNew.material,
            contentDescription = stringResource(resource = Res.string.reboot)
        )
    }

    DropdownMenuPopup(
        expanded = expanded,
        onDismissRequest = { expanded = false }
    ) {
        DropdownMenuGroup(shapes = MenuDefaults.groupShapes()) {
            RebootDropdownItems(options = options) { reason ->
                expanded = false
                onReboot(reason)
            }
        }
    }
}
