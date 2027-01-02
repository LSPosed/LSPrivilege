package org.lsposed.lsprivilege.plugin.ui.component

import org.lsposed.lsprivilege.plugin.ui.theme.LocalEnableBlur
import org.lsposed.lsprivilege.plugin.ui.util.LocalPageBackdrop
import org.lsposed.lsprivilege.plugin.ui.component.liquid.lens
import org.lsposed.lsprivilege.plugin.ui.component.liquid.vibrancy
import top.yukonga.miuix.kmp.blur.blur
import top.yukonga.miuix.kmp.blur.drawBackdrop
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.border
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.lsposed.lsprivilege.plugin.ui.LocalUiMode
import org.lsposed.lsprivilege.plugin.ui.UiMode
import top.yukonga.miuix.kmp.theme.MiuixTheme

/** Two compact text segments with caller-owned content and appearance. Names may wrap. */
@Composable
fun Badge(
    label: String,
    text: String,
    labelBackground: Color,
    labelColor: Color,
    valueBackground: Color,
    valueColor: Color,
    modifier: Modifier = Modifier,
    icon: (@Composable (Modifier, Color) -> Unit)? = null,
    iconColor: Color = labelColor,
    iconSize: Dp = 12.dp,
    iconSpacing: Dp = 4.dp,
    labelStyle: TextStyle = if (LocalUiMode.current == UiMode.Miuix)
        MiuixTheme.textStyles.footnote2 else MaterialTheme.typography.bodySmall,
    valueStyle: TextStyle = labelStyle,
    labelPadding: PaddingValues = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
    valuePadding: PaddingValues = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
    shape: Shape = RoundedCornerShape(4.dp),
    glass: Boolean = false,
    border: BorderStroke? = null,
    divider: BorderStroke? = border,
    onClick: (() -> Unit)? = null,
) {
    val backdrop = LocalPageBackdrop.current
    val glassEnabled = glass && LocalUiMode.current == UiMode.Miuix && LocalEnableBlur.current && backdrop != null
    val surface = if (glassEnabled) Modifier.drawBackdrop(
        backdrop = requireNotNull(backdrop), shape = { shape },
        effects = {
            vibrancy()
            blur(4.dp.toPx(), 4.dp.toPx())
            lens(refractionHeight = 4.dp.toPx(), refractionAmount = 4.dp.toPx())
        },
    ) else Modifier
    Box(
        modifier = modifier.then(if (onClick != null) Modifier.heightIn(min = 48.dp)
            .clickable(role = Role.Button, onClick = onClick) else Modifier),
        contentAlignment = Alignment.CenterStart,
    ) {
        Row(Modifier.height(IntrinsicSize.Min).clip(shape).then(surface)
            .then(if (border != null) Modifier.border(border, shape) else Modifier)
            .semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.fillMaxHeight().background(labelBackground).padding(labelPadding),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(iconSpacing)) {
                icon?.invoke(Modifier.size(iconSize).clearAndSetSemantics {}, iconColor)
                BasicText(label, style = labelStyle.copy(color = labelColor))
            }
            divider?.let { Spacer(Modifier.fillMaxHeight().width(it.width).background(it.brush)) }
            Box(Modifier.weight(1f, fill = false).fillMaxHeight().background(valueBackground)
                .padding(valuePadding), contentAlignment = Alignment.CenterStart) {
                BasicText(text, style = valueStyle.copy(color = valueColor))
            }
        }
    }
}
