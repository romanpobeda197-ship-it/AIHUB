package me.rerere.rikkahub.ui.moxy.animation

import android.animation.ValueAnimator
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.LifecycleResumeEffect
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.ui.moxy.model.MoxyVisualState

@Composable
internal fun moxyMotionEnabled(): Boolean {
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val system = remember { mutableStateOf(ValueAnimator.areAnimatorsEnabled()) }
    LifecycleResumeEffect(Unit) {
        system.value = ValueAnimator.areAnimatorsEnabled()
        onPauseOrDispose {}
    }
    return lifecycle == Lifecycle.State.RESUMED &&
        system.value && LocalSettings.current.displaySetting.animateMoxy
}

@Composable
internal fun rememberMoxyPhase(state: MoxyVisualState, animate: Boolean): State<Float> {
    if (!animate || state == MoxyVisualState.OFFLINE) {
        return remember { mutableFloatStateOf(0f) }
    }
    val duration = when (state) {
        MoxyVisualState.WORKING -> 4200
        MoxyVisualState.THINKING, MoxyVisualState.ERROR, MoxyVisualState.ATTENTION -> 6400
        MoxyVisualState.PAUSED -> 12000
        else -> 8500
    }
    val transition = rememberInfiniteTransition(label = "Moxy motion")
    return transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(duration, easing = LinearEasing)),
        label = "Moxy phase",
    )
}
