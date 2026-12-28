package me.rerere.rikkahub.ui.moxy.model

import me.rerere.rikkahub.R

internal enum class MoxyVisualState(val label: Int) {
    IDLE(R.string.kaithub_moxy_idle),
    THINKING(R.string.kaithub_moxy_thinking),
    WORKING(R.string.kaithub_rhythm_running),
    SUCCESS(R.string.kaithub_rhythm_ready),
    ATTENTION(R.string.kaithub_moxy_attention),
    ERROR(R.string.kaithub_moxy_error),
    PAUSED(R.string.kaithub_rhythm_inactive),
    OFFLINE(R.string.kaithub_moxy_offline),
}

internal fun moxyResultState(status: String) = when (status) {
    "ready" -> MoxyVisualState.SUCCESS
    "model_unavailable", "search_unavailable", "images_unavailable" -> MoxyVisualState.ATTENTION
    else -> MoxyVisualState.ERROR
}
