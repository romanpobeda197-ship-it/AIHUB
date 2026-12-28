package me.rerere.rikkahub.ui.modifier

import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Reflections over the caller's clipped surface, including glass with a live backdrop. */
internal fun Modifier.kaitHubGloss(
    radius: Dp,
    accent: Color,
    dark: Boolean,
    reflectionPhase: State<Float>? = null,
): Modifier = drawWithCache {
    if (size.minDimension <= 0f) {
        onDrawBehind {}
    } else {
        val light = Color(0xFFF2F6FF)
        val shade = Color(0xFF0C1124)
        val surface = Brush.verticalGradient(
            0f to light.copy(alpha = if (dark) 0.16f else 0.64f),
            0.36f to light.copy(alpha = if (dark) 0.035f else 0.14f),
            0.70f to shade.copy(alpha = 0f),
            1f to shade.copy(alpha = if (dark) 0.26f else 0.12f),
        )
        val reflection = Brush.radialGradient(
            colors = listOf(accent.copy(alpha = if (dark) 0.24f else 0.17f), accent.copy(alpha = 0f)),
            center = Offset(size.width * 0.86f, size.height * 1.12f),
            radius = size.width * 0.48f,
        )
        val rim = Brush.linearGradient(
            0f to light.copy(alpha = if (dark) 0.77f else 0.98f),
            0.28f to light.copy(alpha = if (dark) 0.32f else 0.76f),
            0.58f to accent.copy(alpha = if (dark) 0.20f else 0.42f),
            1f to accent.copy(alpha = if (dark) 0.55f else 0.74f),
            start = Offset.Zero,
            end = Offset(size.width * 0.9f, size.height),
        )
        val lineWidth = 1.dp.toPx().coerceAtMost(size.minDimension)
        val inset = lineWidth / 2f
        val edge = Offset(inset, inset)
        val edgeSize = Size(size.width - lineWidth, size.height - lineWidth)
        val rounding = CornerRadius((radius.toPx().coerceAtMost(size.minDimension / 2f) - inset).coerceAtLeast(0f))
        val stroke = Stroke(lineWidth)

        val glintWidth = size.width * 0.48f
        val glint = reflectionPhase?.let {
            Brush.horizontalGradient(
                0f to accent.copy(alpha = 0f),
                0.30f to accent.copy(alpha = 0.62f),
                0.52f to light.copy(alpha = 0.95f),
                0.72f to accent.copy(alpha = 0.72f),
                1f to accent.copy(alpha = 0f),
                startX = 0f,
                endX = glintWidth,
            )
        }

        onDrawBehind {
            drawRect(surface)
            drawRect(reflection)
            drawRoundRect(rim, topLeft = edge, size = edgeSize, cornerRadius = rounding, style = stroke)
            if (glint != null && reflectionPhase != null) {
                val x = reflectionPhase.value * (size.width + glintWidth) - glintWidth
                translate(left = x) {
                    drawRoundRect(
                        glint,
                        topLeft = edge - Offset(x, 0f),
                        size = edgeSize,
                        cornerRadius = rounding,
                        style = stroke,
                    )
                }
            }
        }
    }
}
