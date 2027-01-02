// Mirrored from the compose-miuix-ui example with a portable Compose brush renderer.

package org.lsposed.lsprivilege.plugin.ui.component.miuix.effect

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.sin

internal class BgEffectPainter {
    private var width = 1f
    private var height = 1f
    private var animTime = 0f
    private var colors = listOf(Color.Transparent, Color.Transparent)

    val brush: Brush
        get() {
            val travel = ((sin(animTime * 0.35f) + 1f) * 0.25f + 0.25f) * width
            return Brush.linearGradient(
                colors = colors,
                start = Offset(travel - width * 0.35f, 0f),
                end = Offset(travel + width * 0.65f, height),
            )
        }

    fun updateResolution(width: Float, height: Float) {
        this.width = width.coerceAtLeast(1f)
        this.height = height.coerceAtLeast(1f)
    }

    fun updateAnimTime(time: Float) {
        animTime = time
    }

    fun updatePointsAnim(time: Float, preset: BgEffectConfig.Config) {
        animTime = time + preset.pointOffset
    }

    fun updateColors(preset: BgEffectConfig.Config, stage: Float) {
        val base = stage.toInt()
        val fraction = stage - base
        val start = colorsForCycleIndex(preset, base)
        val end = colorsForCycleIndex(preset, base + 1)
        colors = List(4) { index ->
            val offset = index * 4
            Color(
                red = lerp(start[offset], end[offset], fraction),
                green = lerp(start[offset + 1], end[offset + 1], fraction),
                blue = lerp(start[offset + 2], end[offset + 2], fraction),
                alpha = lerp(start[offset + 3], end[offset + 3], fraction),
            )
        }
    }

    fun updateBoundIfNeeded(logoHeight: Float, totalHeight: Float, totalWidth: Float) {
        width = totalWidth.coerceAtLeast(1f)
        height = maxOf(logoHeight, totalHeight).coerceAtLeast(1f)
    }

    fun updatePresetIfNeeded(deviceType: DeviceType, isDark: Boolean) = Unit

    private fun colorsForCycleIndex(preset: BgEffectConfig.Config, index: Int): FloatArray =
        when (index.mod(4)) {
            1 -> preset.colors1
            3 -> preset.colors3
            else -> preset.colors2
        }

    private fun lerp(start: Float, end: Float, fraction: Float): Float =
        start + (end - start) * fraction
}
