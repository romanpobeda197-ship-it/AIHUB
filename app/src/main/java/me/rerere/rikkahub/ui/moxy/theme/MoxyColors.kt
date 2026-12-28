package me.rerere.rikkahub.ui.moxy.theme

import androidx.compose.ui.graphics.Color
import me.rerere.rikkahub.ui.moxy.model.MoxyVisualState

internal val MoxyNight = Color(0xFF090B16)
internal val MoxyCyan = Color(0xFF00C8FF)
internal val MoxyBlue = Color(0xFF356BFF)
internal val MoxyViolet = Color(0xFF7928FF)
internal val MoxyPink = Color(0xFFE83DFF)
internal val MoxyMint = Color(0xFF00D99A)
internal val MoxyGold = Color(0xFFFFBE55)
internal val MoxyRed = Color(0xFFFF405C)

internal fun MoxyVisualState.colors(): List<Color> = when (this) {
    MoxyVisualState.IDLE -> listOf(MoxyCyan, MoxyBlue, MoxyViolet, MoxyPink)
    MoxyVisualState.THINKING -> listOf(Color(0xFF988BFF), MoxyViolet, MoxyPink, Color(0xFFFF95F2))
    MoxyVisualState.WORKING -> listOf(Color(0xFF81F6FF), MoxyCyan, MoxyBlue, Color(0xFF25EAD4))
    MoxyVisualState.SUCCESS -> listOf(Color(0xFFAAFFE4), MoxyMint, Color(0xFF087A78), MoxyCyan)
    MoxyVisualState.ATTENTION -> listOf(Color(0xFFFFE6A7), MoxyGold, Color(0xFFAA4B1E), Color(0xFFFF9955))
    MoxyVisualState.ERROR -> listOf(Color(0xFFFFA9B6), MoxyRed, Color(0xFF9E2457), Color(0xFFFF75AF))
    MoxyVisualState.PAUSED -> listOf(Color(0xFFA8B9D2), Color(0xFF526C9E), Color(0xFF3B4269), Color(0xFF8599BD))
    MoxyVisualState.OFFLINE -> listOf(Color(0xFFB7BFCB), Color(0xFF636E81), Color(0xFF3D4552), Color(0xFF848B9B))
}
