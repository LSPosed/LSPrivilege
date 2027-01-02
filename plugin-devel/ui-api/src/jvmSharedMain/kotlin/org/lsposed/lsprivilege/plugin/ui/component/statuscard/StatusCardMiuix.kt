package org.lsposed.lsprivilege.plugin.ui.component.statuscard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import top.yukonga.miuix.kmp.utils.PressFeedbackType
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.runtime.CompositionLocalProvider
import org.lsposed.lsprivilege.plugin.ui.theme.LocalEnableBlur
import org.lsposed.lsprivilege.plugin.ui.util.LocalPageBackdrop
import org.lsposed.lsprivilege.plugin.ui.util.rememberBlurBackdrop
import top.yukonga.miuix.kmp.blur.layerBackdrop
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.Color
import top.yukonga.miuix.kmp.theme.MiuixTheme.isDynamicColor
import org.lsposed.lsprivilege.plugin.ui.theme.isInDarkTheme
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.CardDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun StatusCardMiuix(
    title: String,
    icon: ImageVector,
    tone: StatusCardTone,
    onClick: () -> Unit,
    modifier: Modifier,
    description: String?,
    note: String?,
    footer: (@Composable () -> Unit)?,
) {
    val colors = MiuixTheme.colorScheme
    val (container, content) = when (tone) {
        StatusCardTone.Neutral -> colors.surfaceContainerHigh to colors.onSurface
        StatusCardTone.Positive -> (when {
            isDynamicColor -> colors.secondaryContainerVariant
            isInDarkTheme() -> Color(0xFF1A3825)
            else -> Color(0xFFDFFAE4)
        }) to (if (isDynamicColor) colors.onSecondaryContainerVariant else colors.onSurfaceContainer)
        StatusCardTone.Warning -> colors.tertiaryContainer to colors.onTertiaryContainer
        StatusCardTone.Error -> colors.errorContainer to colors.onErrorContainer
    }
    val backdrop = rememberBlurBackdrop(LocalEnableBlur.current)
    Card(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick,
        colors = CardDefaults.defaultColors(color = container, contentColor = content),
        showIndication = true,
        pressFeedbackType = PressFeedbackType.Tilt,
    ) {
        Box {
            // Capture only the card background and watermark; never the glass footer itself.
            Box(Modifier.matchParentSize().then(if (backdrop != null) Modifier.layerBackdrop(backdrop) else Modifier)
                .background(container)) {
                // KernelSU's status watermark is decorative and does not determine card height.
                Box(Modifier.matchParentSize().offset(27.dp, 31.dp), contentAlignment = Alignment.BottomEnd) {
                    Icon(icon, contentDescription = null, modifier = Modifier.size(110.dp),
                        tint = if (tone == StatusCardTone.Positive) {
                            if (isDynamicColor) colors.primary.copy(alpha = 0.8f) else Color(0xFF36D167)
                        } else content.copy(alpha = 0.22f))
                }
            }
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, color = content)
                description?.let {
                    Spacer(Modifier.height(1.dp))
                    Text(it, fontSize = 15.sp, color = content)
                }
                note?.let {
                    Spacer(Modifier.height(12.dp))
                    Text(it, style = MiuixTheme.textStyles.footnote1, color = content)
                }
                footer?.let {
                    androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
                    CompositionLocalProvider(LocalPageBackdrop provides backdrop) { it() }
                }
            }
        }
    }
}
