package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import me.rerere.rikkahub.ui.moxy.animation.moxyMotionEnabled
import me.rerere.rikkahub.ui.moxy.animation.rememberMoxyPhase
import me.rerere.rikkahub.ui.moxy.model.MoxyVisualState
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Animated aurora with lifecycle-aware motion and a static reduced-motion variant. */
@Composable
fun MeshGradientBackground(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val phase = rememberMoxyPhase(MoxyVisualState.IDLE, moxyMotionEnabled())
    val dark = LocalDarkMode.current
    val baseGradient = if (dark) {
        // 暗色:顶部深蓝,向下渐隐到接近纯黑
        arrayOf(
            0.0f to Color(0xFF020B1C),
            0.22f to Color(0xFF020819),
            0.45f to Color(0xFF0D1626),
            0.65f to Color(0xFF0A0F18),
            1.0f to Color(0xFF080B12),
        )
    } else {
        // 亮色:顶部偏蓝,向下渐隐到白
        arrayOf(
            0.0f to Color(0xFFAFD0F2),
            0.22f to Color(0xFFCBE0F6),
            0.45f to Color(0xFFF1F7FD),
            0.65f to Color(0xFFFFFFFF),
            1.0f to Color(0xFFFFFFFF),
        )
    }

    // 光斑配色(蓝 / 青 / 淡蓝 / 暖色)及浓度,亮暗各一套
    val blobBlue = if (dark) Color(0xFF005CFF) else Color(0xFF9EC5F0)
    val blobTeal = if (dark) Color(0xFF00C8B2) else Color(0xFFA8E6E0)
    val blobLightBlue = if (dark) Color(0xFF2145FF) else Color(0xFFB6D7F2)
    val blobWarm = if (dark) Color(0xFF7526F5) else Color(0xFFFFC8D2)
    val alphaBlue = if (dark) 0.76f else 0.72f
    val alphaTeal = if (dark) 0.44f else 0.56f
    val alphaLightBlue = if (dark) 0.48f else 0.62f
    val alphaWarm = if (dark) 0.62f else 0.42f

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(colorStops = baseGradient)),
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val p1 = phase.value * (2 * PI).toFloat()
            val p2 = p1 + 1.4f
            val p3 = p1 + 2.8f
            val p4 = p1 + 4.2f
            val w = size.width
            val h = size.height
            // 光斑半径取屏幕较长边的比例,够大才柔
            val r = maxOf(w, h)

            // 光斑全部聚在顶部,向下渐隐,保留下半屏留白
            // 顶部蓝(主色,横向缓慢漂移)
            drawBlob(
                center = Offset(
                    w * 0.48f + sin(p1) * w * 0.38f,
                    h * 0.08f + cos(p1) * h * 0.18f,
                ),
                radius = r * 0.36f,
                color = blobBlue,
                centerAlpha = alphaBlue,
            )
            // 左上青绿点缀
            drawBlob(
                center = Offset(
                    w * 0.18f + sin(p2 + PI.toFloat() * 0.55f) * w * 0.30f,
                    h * 0.24f + cos(p2) * h * 0.20f,
                ),
                radius = r * 0.28f,
                color = blobTeal,
                centerAlpha = alphaTeal,
            )
            // 右上淡蓝
            drawBlob(
                center = Offset(
                    w * 0.82f + sin(p3 + PI.toFloat() * 0.9f) * w * -0.34f,
                    h * 0.12f + cos(p3) * h * 0.18f,
                ),
                radius = r * 0.30f,
                color = blobLightBlue,
                centerAlpha = alphaLightBlue,
            )
            // 暖色光斑给运动提供更明显的色彩参照
            drawBlob(
                center = Offset(
                    w * 0.58f + sin(p4 + PI.toFloat() * 1.25f) * w * 0.28f,
                    h * 0.34f + cos(p4) * h * 0.16f,
                ),
                radius = r * 0.26f,
                color = blobWarm,
                centerAlpha = alphaWarm,
            )
            for (index in 0..2) {
                val y = h * (0.18f + index * 0.23f) + sin(p1 + index) * h * 0.06f
                val ribbon = androidx.compose.ui.graphics.Path().apply {
                    moveTo(-w * 0.1f, y + h * 0.20f)
                    cubicTo(w * 0.32f, y - h * 0.12f, w * 0.64f, y + h * 0.15f, w * 1.1f, y - h * 0.16f)
                    lineTo(w * 1.1f, y - h * 0.10f)
                    cubicTo(w * 0.64f, y + h * 0.22f, w * 0.32f, y - h * 0.06f, -w * 0.1f, y + h * 0.28f)
                    close()
                }
                drawPath(ribbon, Brush.verticalGradient(
                    listOf(Color.Transparent, (if (index == 1) blobWarm else blobBlue).copy(alpha = if (dark) 0.45f else 0.18f), Color.Transparent),
                    startY = y - h * 0.16f, endY = y + h * 0.28f,
                ))
            }
        }

        content()
    }
}

/** 画一个柔光斑:中心有色,向外渐隐到透明。 */
private fun DrawScope.drawBlob(
    center: Offset,
    radius: Float,
    color: Color,
    centerAlpha: Float = 0.75f,
) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(color.copy(alpha = centerAlpha), Color.Transparent),
            center = center,
            radius = radius,
        ),
        radius = radius,
        center = center,
    )
}
