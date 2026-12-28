package me.rerere.rikkahub.ui.moxy.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.moxy.animation.moxyMotionEnabled
import me.rerere.rikkahub.ui.moxy.animation.rememberMoxyPhase
import me.rerere.rikkahub.ui.moxy.model.MoxyVisualState
import me.rerere.rikkahub.ui.moxy.theme.MoxyGold
import me.rerere.rikkahub.ui.moxy.theme.MoxyNight
import me.rerere.rikkahub.ui.moxy.theme.colors
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

private const val silhouetteSize = 100f
private val origin = Offset(50f, 50f)
private const val TURN = 6.2831855f

@Composable
internal fun MoxyAvatar(
    size: Dp,
    modifier: Modifier = Modifier,
    state: MoxyVisualState = MoxyVisualState.IDLE,
    animated: Boolean = false,
) {
    val fullBody = size >= 56.dp
    val motion = animated && state != MoxyVisualState.OFFLINE && moxyMotionEnabled()
    val phase = rememberMoxyPhase(state, motion)
    val colors = state.colors()
    val eye = if (motion) animateColorAsState(colors[0], tween(220), label = "Moxy eye color") else null
    val blue = if (motion) animateColorAsState(colors[1], tween(220), label = "Moxy hood color") else null
    val violet = if (motion) animateColorAsState(colors[2], tween(220), label = "Moxy shadow") else null
    val pink = if (motion) animateColorAsState(colors[3], tween(220), label = "Moxy rim color") else null
    val shapes = remember { SpiritShapes() }
    val success = remember { Animatable(0f) }
    if (motion) {
        LaunchedEffect(state) {
            if (state == MoxyVisualState.SUCCESS) {
                success.snapTo(1f)
                success.animateTo(0f, tween(760))
            } else {
                success.snapTo(0f)
            }
        }
    }

    Canvas(modifier.size(size)) {
        val eyeColor = eye?.value ?: colors[0]
        val blueColor = blue?.value ?: colors[1]
        val violetColor = violet?.value ?: colors[2]
        val pinkColor = pink?.value ?: colors[3]
        val loop = phase.value
        val angle = loop * TURN
        val floatY = if (motion) sin(angle) * 1.65f else 0f
        val breath = if (motion) 1f + sin(angle * 2) * 0.016f else 1f
        val intensity = if (motion) 0.7f + 0.3f * cos(angle * 2) else 0.7f
        val brush = Brush.linearGradient(
            listOf(eyeColor, blueColor, violetColor, pinkColor),
            start = Offset(10f + 15f * sin(angle), 71f),
            end = Offset(90f + 12f * sin(angle), 11f),
        )
        scale(this.size.minDimension / silhouetteSize, pivot = Offset.Zero) {
            if (fullBody) {
                val glow = if (state == MoxyVisualState.OFFLINE) 0.08f else 0.25f
                drawCircle(
                    Brush.radialGradient(listOf(violetColor.copy(alpha = glow), Color.Transparent), origin, 48f),
                    radius = 48f,
                    center = origin,
                )
                if (state != MoxyVisualState.OFFLINE) {
                    particles(angle, eyeColor, pinkColor, intensity)
                }
                translate(top = floatY) {
                    rotate(if (motion) sin(angle * 2) * 5f else 0f, Offset(58f, 65f)) {
                        drawPath(shapes.tail, brush, alpha = 0.26f, style = Stroke(width = 5f))
                        drawPath(shapes.tail, brush)
                        drawPath(shapes.tailHighlight, eyeColor.copy(alpha = 0.48f), style = Stroke(1.05f, cap = StrokeCap.Round))
                    }
                    drawPath(shapes.body, brush, alpha = 0.86f)
                    drawPath(shapes.orbit, pinkColor.copy(alpha = 0.7f), style = Stroke(1.4f, cap = StrokeCap.Round))
                    drawPath(shapes.orbit, eyeColor.copy(alpha = 0.16f), style = Stroke(4f, cap = StrokeCap.Round))
                }
            }

            val headScale = if (fullBody) breath else 1.14f * breath
            translate(top = if (fullBody) floatY else 8f) {
                scale(headScale, pivot = Offset(51f, 43f)) {
                    drawHood(shapes, brush, eyeColor, pinkColor, intensity, fullBody)
                    drawFace(shapes, brush, eyeColor, blueColor, pinkColor, state, loop)
                }
            }
            if (fullBody && motion && success.value > 0f) {
                drawCircle(
                    eyeColor.copy(alpha = success.value * 0.65f),
                    radius = 28f + (1f - success.value) * 18f,
                    center = Offset(52f, 43f),
                    style = Stroke(1.5f),
                )
            }
        }
    }
}

private fun DrawScope.drawHood(
    shapes: SpiritShapes,
    energy: Brush,
    eye: Color,
    rim: Color,
    intensity: Float,
    detailed: Boolean,
) {
    drawPath(shapes.hood, rim.copy(alpha = intensity * 0.22f), style = Stroke(4.4f, join = StrokeJoin.Round))
    drawPath(shapes.hood, energy)
    clipPath(shapes.hood) {
        drawRect(Brush.radialGradient(listOf(MoxyNight.copy(alpha = 0.85f), Color.Transparent), Offset(42f, 48f), 44f),
            size = Size(100f, 100f))
        drawRect(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.57f), Color.Transparent), Offset(45f, 14f), 30f),
            size = Size(100f, 100f))
    }
    drawPath(shapes.hood, energy, style = Stroke(1.5f, join = StrokeJoin.Round))
    if (detailed) {
        rotate(-21f, Offset(25f, 47f)) {
            drawOval(Color(0xFF14152A), Offset(17f, 33f), Size(16f, 27f))
            drawOval(energy, Offset(17f, 33f), Size(16f, 27f), style = Stroke(1.3f))
            drawOval(MoxyGold.copy(alpha = 0.84f), Offset(19.2f, 36f), Size(10f, 20f), style = Stroke(1.5f))
        }
    }
    drawPath(shapes.mark, rim.copy(alpha = 0.42f), style = Stroke(6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    drawPath(shapes.mark, Color(0xFFF4F5FF), style = Stroke(3.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

private fun DrawScope.drawFace(
    shapes: SpiritShapes,
    energy: Brush,
    eye: Color,
    blue: Color,
    rim: Color,
    state: MoxyVisualState,
    phase: Float,
) {
    drawPath(shapes.visor, Brush.radialGradient(
        listOf(Color(0xFF182446), MoxyNight, Color(0xFF04050F)),
        Offset(52f, 61f), 30f,
    ))
    drawPath(shapes.visor, energy, style = Stroke(2.5f, join = StrokeJoin.Round))
    drawPath(shapes.visorLight, eye.copy(alpha = 0.53f), style = Stroke(1.25f, cap = StrokeCap.Round))
    val blink = (abs(phase - 0.67f) * 75f).coerceIn(0.10f, 1f)
    val arch = when (state) {
        MoxyVisualState.THINKING -> 0.9f
        MoxyVisualState.ERROR -> -3.1f
        MoxyVisualState.ATTENTION -> 2.5f
        MoxyVisualState.SUCCESS -> 6.3f
        MoxyVisualState.PAUSED, MoxyVisualState.OFFLINE -> 1.9f
        else -> 4.7f
    }
    for (index in 0..1) {
        val x = 48f + 21f * index
        val y = 55f - 6f * index
        val path = Path().apply {
            moveTo(x - 5.2f, y)
            quadraticBezierTo(x, y - arch * blink, x + 5.2f, y - 1.1f * blink)
        }
        drawPath(path, blue.copy(alpha = 0.33f), style = Stroke(7f, cap = StrokeCap.Round))
        drawPath(path, rim.copy(alpha = 0.45f), style = Stroke(4.9f, cap = StrokeCap.Round))
        drawPath(path, eye, style = Stroke(2.9f, cap = StrokeCap.Round))
    }
}

private fun DrawScope.particles(angle: Float, light: Color, rim: Color, intensity: Float) {
    repeat(5) { index ->
        val a = angle + index * TURN / 5f
        val center = Offset(50f + cos(a) * (38f + index), 50f + sin(a) * 31f)
        drawCircle(if (index % 2 == 0) light else rim, 0.7f + index * 0.19f, center, alpha = intensity * 0.72f)
    }
}

private class SpiritShapes {
    val hood = Path().apply {
        moveTo(18f, 42f)
        cubicTo(20f, 28f, 30f, 20f, 40f, 13f)
        cubicTo(54f, 3f, 67f, 11f, 79f, 21f)
        cubicTo(91f, 30f, 94f, 40f, 89f, 50f)
        cubicTo(86f, 65f, 70f, 74f, 51f, 73f)
        cubicTo(32f, 73f, 14f, 62f, 18f, 42f)
        close()
    }
    val visor = Path().apply {
        moveTo(33f, 51f)
        cubicTo(41f, 36f, 61f, 29f, 75f, 31f)
        cubicTo(88f, 33f, 90f, 43f, 84f, 55f)
        cubicTo(78f, 66f, 64f, 72f, 49f, 69f)
        cubicTo(38f, 68f, 28f, 63f, 33f, 51f)
        close()
    }
    val visorLight = Path().apply {
        moveTo(34f, 59f)
        cubicTo(40f, 68f, 57f, 71f, 68f, 65f)
    }
    val mark = Path().apply {
        moveTo(47f, 36f)
        lineTo(45f, 22f)
        lineTo(54f, 28f)
        lineTo(57f, 17f)
        lineTo(67f, 26f)
    }
    val body = Path().apply {
        moveTo(44f, 60f)
        cubicTo(57f, 72f, 73f, 59f, 75f, 66f)
        cubicTo(80f, 75f, 63f, 89f, 54f, 88f)
        cubicTo(47f, 96f, 41f, 79f, 44f, 75f)
        cubicTo(30f, 82f, 33f, 69f, 44f, 60f)
        close()
    }
    val tail = Path().apply {
        moveTo(68f, 72f)
        cubicTo(55f, 91f, 33f, 80f, 20f, 82f)
        cubicTo(7f, 84f, 15f, 93f, 28f, 91f)
        cubicTo(9f, 101f, 2f, 85f, 10f, 79f)
        cubicTo(24f, 68f, 37f, 88f, 68f, 72f)
        close()
    }
    val tailHighlight = Path().apply {
        moveTo(10f, 82f)
        cubicTo(21f, 74f, 37f, 88f, 57f, 80f)
    }
    val orbit = Path().apply {
        moveTo(38f, 83f)
        cubicTo(54f, 85f, 84f, 71f, 86f, 64f)
        cubicTo(89f, 59f, 82f, 58f, 78f, 61f)
    }
}
