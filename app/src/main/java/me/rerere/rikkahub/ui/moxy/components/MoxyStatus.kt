package me.rerere.rikkahub.ui.moxy.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.modifier.kaitHubPanel
import me.rerere.rikkahub.ui.moxy.animation.moxyMotionEnabled
import me.rerere.rikkahub.ui.moxy.animation.rememberMoxyPhase
import me.rerere.rikkahub.ui.moxy.model.MoxyVisualState
import me.rerere.rikkahub.ui.moxy.theme.MoxyNight
import me.rerere.rikkahub.ui.moxy.theme.colors
import kotlin.math.cos
import kotlin.math.sin

@Composable
internal fun MoxyStatusCard(state: MoxyVisualState, detail: String? = null, animated: Boolean = true) {
    val palette = MaterialTheme.colorScheme
    val accent = state.colors().first()
    val shape = RoundedCornerShape(24.dp)
    Surface(shape = shape, color = palette.surfaceContainerLow) {
        Column(
            Modifier
                .fillMaxWidth()
                .kaitHubPanel(shape, accent, strength = 0.92f)
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = RoundedCornerShape(23.dp),
                    color = MoxyNight,
                ) {
                    MoxyAvatar(96.dp, state = state, animated = animated)
                }
                Column(Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite }) {
                    Text(stringResource(R.string.kaithub_nav_rhythm), style = MaterialTheme.typography.titleLarge)
                    Text(stringResource(state.label), style = MaterialTheme.typography.labelLarge)
                    if (detail != null) {
                        Text(detail, style = MaterialTheme.typography.bodyMedium, color = palette.onSurfaceVariant)
                    }
                }
            }
            if (state == MoxyVisualState.WORKING || state == MoxyVisualState.THINKING) {
                MoxyProgressBar(state, animated)
            }
        }
    }
}

@Composable
internal fun MoxyWelcomeCard() {
    val motion = moxyMotionEnabled()
    val phase = rememberMoxyPhase(MoxyVisualState.IDLE, motion)
    val shape = RoundedCornerShape(24.dp)
    Surface(shape = shape, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(
            Modifier.fillMaxWidth().kaitHubPanel(shape, MoxyVisualState.IDLE.colors().first(), strength = 0.88f)
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Image(
                painterResource(R.drawable.moxy_spirit),
                contentDescription = null,
                modifier = Modifier.size(144.dp).graphicsLayer {
                    val wave = sin(phase.value * 6.2831855f)
                    translationY = wave * 3.dp.toPx()
                    scaleX = 1f + wave * 0.015f
                    scaleY = scaleX
                },
            )
            Text(stringResource(R.string.kaithub_nav_rhythm), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.kaithub_rhythm_caption), style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
internal fun MoxyProgressBar(state: MoxyVisualState, animated: Boolean = true) {
    val motion = moxyMotionEnabled() && animated
    val phase = rememberMoxyPhase(state, motion)
    val colors = state.colors()
    val track = MaterialTheme.colorScheme.outlineVariant
    Canvas(
        Modifier.fillMaxWidth().height(5.dp)
            .semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate },
    ) {
        val width = size.width * 0.41f
        val fraction = if (motion) (1f - cos(phase.value * 6.2831855f)) / 2f else 0.5f
        val start = (size.width - width) * fraction
        val radius = CornerRadius(size.height / 2)
        drawRoundRect(track, cornerRadius = radius)
        drawRoundRect(
            brush = Brush.horizontalGradient(colors, startX = start, endX = start + width),
            topLeft = Offset(start, 0f),
            size = Size(width, size.height),
            cornerRadius = radius,
        )
    }
}
