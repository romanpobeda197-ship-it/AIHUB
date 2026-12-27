package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Files02
import me.rerere.hugeicons.stroke.McpServer
import me.rerere.hugeicons.stroke.MessageAdd01
import me.rerere.rikkahub.R

@Composable
internal fun ChatModeChooser(
    workMode: Boolean,
    enabled: Boolean,
    onModeChange: (Boolean) -> Unit,
    onConnections: () -> Unit,
) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Row(
            modifier = Modifier.widthIn(max = 430.dp).fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ModeButton(
                title = stringResource(R.string.kaithub_mode_chat),
                icon = HugeIcons.MessageAdd01,
                active = !workMode,
                enabled = enabled,
                onClick = { onModeChange(false) },
                modifier = Modifier.weight(1f),
            )
            ModeButton(
                title = stringResource(R.string.kaithub_mode_work),
                icon = HugeIcons.Files02,
                active = workMode,
                enabled = enabled,
                onClick = { onModeChange(true) },
                modifier = Modifier.weight(1f),
            )
            if (workMode) {
                IconButton(onClick = onConnections, enabled = enabled) {
                    Icon(HugeIcons.McpServer, stringResource(R.string.kaithub_work_connections))
                }
            }
        }
    }
}

@Composable
private fun ModeButton(
    title: String,
    icon: ImageVector,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.semantics { selected = active },
        shape = CircleShape,
        color = if (active) palette.primaryContainer else palette.surfaceContainerHigh,
        contentColor = if (active) palette.onPrimaryContainer else palette.onSurface,
    ) {
        Row(
            modifier = Modifier.heightIn(min = 44.dp).padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Text(title, style = MaterialTheme.typography.labelLarge)
        }
    }
}
