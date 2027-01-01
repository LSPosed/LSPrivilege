package org.lsposed.lsprivilege.ui.component

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.theme.isInDarkTheme

/** Compact card actions retain the native KernelSU button treatments in both themes. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun CompactActionButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    icon: ImageVector? = null,
    showLabel: Boolean = true,
) {
    val semantics = Modifier.semantics {
        role = Role.Button
        if (!enabled) disabled()
    }
    when (LocalUiMode.current) {
        UiMode.Material -> {
            val colors = ButtonDefaults.filledTonalButtonColors()
            Surface(
                modifier = modifier.defaultMinSize(if (showLabel) 52.dp else 40.dp, 40.dp).then(semantics)
                    .clip(ButtonDefaults.filledTonalShape)
                    .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick),
                shape = ButtonDefaults.filledTonalShape,
                color = if (enabled) colors.containerColor else colors.disabledContainerColor,
                contentColor = if (enabled) colors.contentColor else colors.disabledContentColor,
            ) {
                Row(
                    Modifier.defaultMinSize(if (showLabel) ButtonDefaults.MinWidth else 40.dp, ButtonDefaults.MinHeight)
                        .padding(if (showLabel) ButtonDefaults.TextButtonContentPadding else PaddingValues(8.dp)),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    icon?.let { androidx.compose.material3.Icon(it, if (showLabel) null else text, Modifier.size(20.dp)) }
                    if (showLabel) androidx.compose.material3.Text(
                        text, Modifier.padding(start = if (icon != null) 7.dp else 0.dp),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
        UiMode.Miuix -> {
            val colors = top.yukonga.miuix.kmp.theme.MiuixTheme.colorScheme
            val tint = colors.onSurface.copy(alpha = if (isInDarkTheme()) 0.7f else 0.9f)
            Row(
                modifier = modifier.heightIn(min = 35.dp).widthIn(min = 35.dp)
                    .clip(CircleShape).background(colors.secondaryContainer.copy(alpha = 0.8f))
                    .alpha(if (enabled) 1f else 0.38f).then(semantics)
                    .combinedClickable(enabled = enabled, onClick = onClick, onLongClick = onLongClick)
                    .padding(start = if (showLabel) 6.dp else 0.dp, end = if (showLabel) 8.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                icon?.let { top.yukonga.miuix.kmp.basic.Icon(it, if (showLabel) null else text, Modifier.size(24.dp), tint = tint) }
                if (showLabel) top.yukonga.miuix.kmp.basic.Text(
                    text, Modifier.padding(start = 3.dp, end = 4.dp), color = tint,
                    fontWeight = FontWeight.Medium, fontSize = 15.sp,
                )
            }
        }
    }
}
