package me.rerere.rikkahub.ui.components.ai

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import me.rerere.rikkahub.ui.modifier.kaitHubGloss

@Composable
internal fun ChatToolbarButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    enabled: Boolean = true,
    content: @Composable RowScope.() -> Unit,
) {
    val shape = RoundedCornerShape(14.dp)
    val gold = Color(0xFFFFCF58)
    Surface(
        onClick = onClick, enabled = enabled, modifier = modifier,
        shape = shape, color = Color(0xFF080B12),
        contentColor = if (enabled) Color(0xFFFFE3A0) else Color(0xFF8A8170),
    ) {
        Row(
            modifier = Modifier.heightIn(min = 40.dp)
                .background(Brush.verticalGradient(if (selected) listOf(
                    Color(0xFFFFE9A3), Color(0xFF9A5900), Color(0xFF503000), Color(0xFFDDA323),
                ) else listOf(Color(0xFF242832), Color(0xFF080B12), Color(0xFF13100A))))
                .kaitHubGloss(shape, gold, dark = true, strength = 1f)
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}
