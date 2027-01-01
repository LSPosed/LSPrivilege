package org.lsposed.lsprivilege.ui.component

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.ui.LocalUiMode
import org.lsposed.lsprivilege.ui.UiMode
import org.lsposed.lsprivilege.ui.icon.Icons
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import org.jetbrains.compose.resources.stringResource
import org.lsposed.lsprivilege.shared.generated.resources.*
import org.lsposed.lsprivilege.ui.theme.isInDarkTheme
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** A compact, themed identity label; names wrap rather than being truncated. */
@Composable
fun Badge(
    type: BadgeType,
    text: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val miuix = LocalUiMode.current == UiMode.Miuix
    val labelBackground = if (miuix) MiuixTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerHigh
    val labelColor = if (miuix) MiuixTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface
    val dark = isInDarkTheme()
    val valueBackground = when (type) {
        BadgeType.Plugin -> if (dark) Color(0xFFC4B5FD) else Color(0xFF6D28D9)
        BadgeType.ExtensionPoint -> if (dark) Color(0xFF67E8F9) else Color(0xFF006B80)
        BadgeType.Contribution -> if (dark) Color(0xFF86EFAC) else Color(0xFF157F3B)
        BadgeType.Operation -> if (dark) Color(0xFFFDBA74) else Color(0xFFC45100)
    }
    val valueColor = if (dark) Color(0xFF161616) else Color.White
    val label = stringResource(when (type) {
        BadgeType.Plugin -> Res.string.badge_plugin
        BadgeType.ExtensionPoint -> Res.string.badge_extension_point
        BadgeType.Contribution -> Res.string.badge_contribution
        BadgeType.Operation -> Res.string.badge_operation
    })
    val style = if (miuix) MiuixTheme.textStyles.footnote1 else MaterialTheme.typography.labelLarge
    Box(
        modifier = modifier.then(if (onClick != null) Modifier.heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick) else Modifier),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.height(IntrinsicSize.Min).clip(RoundedCornerShape(4.dp))
            .semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.fillMaxHeight().background(labelBackground).padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                when (type) {
                    BadgeType.Plugin -> Image(Icons.Filled.Extension.material,
                        contentDescription = null, modifier = Modifier.size(18.dp), colorFilter = ColorFilter.tint(labelColor))
                    BadgeType.ExtensionPoint, BadgeType.Contribution -> Canvas(Modifier.size(18.dp)) {
                        val inset = 2.dp.toPx()
                        val box = Size(size.width - inset * 2, size.height - inset * 2)
                        if (type == BadgeType.ExtensionPoint) drawRect(labelColor, Offset(inset, inset), box,
                            style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.dp.toPx()))))
                        else drawRect(labelColor, Offset(inset, inset), box)
                    }
                    BadgeType.Operation -> BasicText("f(x)", Modifier.clearAndSetSemantics {},
                        style = style.copy(color = labelColor, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
                }
                BasicText(label, style = style.copy(color = labelColor))
            }
            Box(Modifier.weight(1f, fill = false).fillMaxHeight().background(valueBackground)
                .padding(horizontal = 10.dp, vertical = 6.dp), contentAlignment = Alignment.CenterStart) {
                BasicText(text, style = style.copy(color = valueColor))
            }
        }
    }
}
