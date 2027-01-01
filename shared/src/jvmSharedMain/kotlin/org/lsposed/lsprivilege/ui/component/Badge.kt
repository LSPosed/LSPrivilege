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
    label: String? = null,
) {
    val miuix = LocalUiMode.current == UiMode.Miuix
    val valueBackground = if (miuix) MiuixTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerHigh
    val valueColor = if (miuix) MiuixTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface
    val dark = isInDarkTheme()
    val labelColor = when (type) {
        BadgeType.Plugin -> if (dark) Color(0xFFCDB4F6) else Color(0xFF7351B5)
        BadgeType.ExtensionPoint -> if (dark) Color(0xFF71D4E2) else Color(0xFF007B8A)
        BadgeType.Contribution -> if (dark) Color(0xFF99D5A4) else Color(0xFF39784B)
        BadgeType.Operation -> if (dark) Color(0xFFF4BD82) else Color(0xFFA85D16)
    }
    val labelBackground = when (type) {
        BadgeType.Plugin -> if (dark) Color(0xFF3C3055) else Color(0xFFEDE5FB)
        BadgeType.ExtensionPoint -> if (dark) Color(0xFF173F45) else Color(0xFFD9F1F3)
        BadgeType.Contribution -> if (dark) Color(0xFF293F2F) else Color(0xFFE1F0E4)
        BadgeType.Operation -> if (dark) Color(0xFF49351F) else Color(0xFFFFF0DC)
    }
    val displayLabel = label ?: stringResource(when (type) {
        BadgeType.Plugin -> Res.string.badge_plugin
        BadgeType.ExtensionPoint -> Res.string.badge_extension_point
        BadgeType.Contribution -> Res.string.badge_contribution
        BadgeType.Operation -> Res.string.badge_operation
    })
    val style = if (miuix) MiuixTheme.textStyles.footnote2 else MaterialTheme.typography.bodySmall
    Box(
        modifier = modifier.then(if (onClick != null) Modifier.heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick) else Modifier),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.height(IntrinsicSize.Min).clip(RoundedCornerShape(4.dp))
            .semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.fillMaxHeight().background(labelBackground).padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                when (type) {
                    BadgeType.Plugin -> Image(Icons.Filled.Extension.material,
                        contentDescription = null, modifier = Modifier.size(12.dp), colorFilter = ColorFilter.tint(labelColor))
                    BadgeType.ExtensionPoint, BadgeType.Contribution -> Canvas(Modifier.size(12.dp)) {
                        val inset = 1.dp.toPx()
                        val box = Size(size.width - inset * 2, size.height - inset * 2)
                        if (type == BadgeType.ExtensionPoint) drawRect(labelColor, Offset(inset, inset), box,
                            style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 1.5.dp.toPx()))))
                        else drawRect(labelColor, Offset(inset, inset), box)
                    }
                    BadgeType.Operation -> BasicText("f(x)", Modifier.clearAndSetSemantics {},
                        style = style.copy(color = labelColor, fontSize = 10.sp, fontWeight = FontWeight.SemiBold))
                }
                BasicText(displayLabel, style = style.copy(color = labelColor))
            }
            Box(Modifier.weight(1f, fill = false).fillMaxHeight().background(valueBackground)
                .padding(horizontal = 6.dp, vertical = 2.dp), contentAlignment = Alignment.CenterStart) {
                BasicText(text, style = style.copy(color = valueColor))
            }
        }
    }
}
