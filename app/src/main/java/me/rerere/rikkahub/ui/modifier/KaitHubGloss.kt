package me.rerere.rikkahub.ui.modifier

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.theme.LocalDarkMode

@Composable
internal fun Modifier.kaitHubPanel(
    shape: Shape,
    accent: Color = MaterialTheme.colorScheme.primary,
    strength: Float = 0.95f,
    dark: Boolean = LocalDarkMode.current,
): Modifier = kaitHubGloss(shape, accent, dark, strength = strength)

/** Draw beneath the content of a Material surface, including glass with a live backdrop. */
internal fun Modifier.kaitHubGloss(
    shape: Shape,
    accent: Color,
    dark: Boolean,
    reflectionPhase: State<Float>? = null,
    strength: Float = 1f,
): Modifier = drawWithCache {
    if (size.minDimension <= 0f) {
        onDrawBehind {}
    } else {
        val light = Color(0xFFF2F6FF)
        val shade = Color(0xFF0C1124)
        val surface = Brush.verticalGradient(
            0f to light.copy(alpha = (if (dark) 0.38f else 0.64f) * strength),
            0.36f to light.copy(alpha = (if (dark) 0.035f else 0.14f) * strength),
            0.70f to shade.copy(alpha = 0f),
            1f to shade.copy(alpha = (if (dark) 0.26f else 0.12f) * strength),
        )
        val reflection = Brush.radialGradient(
            colors = listOf(accent.copy(alpha = (if (dark) 0.46f else 0.17f) * strength), accent.copy(alpha = 0f)),
            center = Offset(size.width * 0.83f, size.height * 1.10f),
            radius = size.width * 0.52f,
        )
        val rim = Brush.linearGradient(
            0f to light.copy(alpha = (if (dark) 0.77f else 0.98f) * strength),
            0.28f to light.copy(alpha = (if (dark) 0.32f else 0.76f) * strength),
            0.58f to accent.copy(alpha = (if (dark) 0.90f else 0.42f) * strength),
            1f to accent.copy(alpha = (if (dark) 1f else 0.74f) * strength),
            start = Offset.Zero,
            end = Offset(size.width * 0.9f, size.height),
        )
        val outline = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
        val stroke = Stroke(width = 3.dp.toPx())
        val sheen = Path().apply {
            moveTo(0f, 0f)
            lineTo(size.width, 0f)
            cubicTo(size.width * 0.66f, size.height * 0.16f, size.width * 0.38f, size.height * 0.66f, 0f, size.height * 0.40f)
            close()
        }
        val sheenBrush = Brush.linearGradient(
            listOf(light.copy(alpha = 0.30f * strength), light.copy(alpha = 0.02f)),
            Offset.Zero, Offset(size.width * 0.7f, size.height * 0.5f),
        )

        onDrawBehind {
            drawPath(outline, surface)
            drawPath(outline, reflection)
            clipPath(outline) {
                drawPath(sheen, sheenBrush)
                drawPath(outline, accent.copy(alpha = 0.15f * strength), style = Stroke(7.dp.toPx()))
                drawPath(outline, rim, style = stroke)
                reflectionPhase?.let { phase ->
                    val width = size.width * 0.48f
                    val start = phase.value * (size.width + width) - width
                    val glint = Brush.horizontalGradient(
                        0f to accent.copy(alpha = 0f),
                        0.30f to accent.copy(alpha = 0.62f),
                        0.52f to light.copy(alpha = 0.95f),
                        0.72f to accent.copy(alpha = 0.72f),
                        1f to accent.copy(alpha = 0f),
                        startX = start,
                        endX = start + width,
                    )
                    drawPath(outline, glint, style = stroke)
                }
            }
        }
    }
}

/** Static reflected light for the space between panels. */
@Composable
internal fun Modifier.kaitHubBackdrop(
    base: Color = MaterialTheme.colorScheme.background,
): Modifier {
    if (base.alpha == 0f) return this
    val scheme = MaterialTheme.colorScheme
    val dark = LocalDarkMode.current
    return drawWithCache {
        val scale = maxOf(size.width, size.height, 1f)
        val ambient = Brush.radialGradient(
            listOf(scheme.primary.copy(alpha = if (dark) 0.15f else 0.10f), scheme.primary.copy(alpha = 0f)),
            center = Offset(size.width * 0.78f, -size.height * 0.10f),
            radius = scale * 0.72f,
        )
        val reflected = Brush.radialGradient(
            listOf(scheme.tertiary.copy(alpha = if (dark) 0.10f else 0.075f), scheme.tertiary.copy(alpha = 0f)),
            center = Offset(-size.width * 0.10f, size.height * 0.70f),
            radius = scale * 0.62f,
        )
        onDrawBehind {
            drawRect(base)
            if (base != Color.Black) {
                drawRect(ambient)
                drawRect(reflected)
            }
        }
    }
}
