package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import me.rerere.rikkahub.ui.modifier.kaitHubPanel
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.Files02
import me.rerere.hugeicons.stroke.Image02
import me.rerere.hugeicons.stroke.McpServer
import me.rerere.hugeicons.stroke.MessageAdd01
import me.rerere.hugeicons.stroke.WebDesign01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.model.KaitHubChatMode

internal val KaitHubChatMode.label
    get() = when (this) {
        KaitHubChatMode.CHAT -> R.string.kaithub_mode_chat
        KaitHubChatMode.WORK -> R.string.kaithub_mode_work
        KaitHubChatMode.CANVAS -> R.string.kaithub_mode_canvas
    }

private val KaitHubChatMode.icon
    get() = when (this) {
        KaitHubChatMode.CHAT -> HugeIcons.MessageAdd01
        KaitHubChatMode.WORK -> HugeIcons.Files02
        KaitHubChatMode.CANVAS -> HugeIcons.WebDesign01
    }

@Composable
internal fun ChatModeChooser(
    mode: KaitHubChatMode,
    enabled: Boolean,
    onModeChange: (KaitHubChatMode) -> Unit,
    onConnections: () -> Unit,
    onMedia: () -> Unit,
) {
    var showModes by remember { mutableStateOf(false) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box {
            FilterChip(
                modifier = Modifier.kaitHubPanel(RoundedCornerShape(14.dp)),
                selected = mode.usesWorkTools,
                enabled = enabled,
                onClick = { showModes = true },
                label = { Text(stringResource(mode.label)) },
                leadingIcon = { Icon(mode.icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
                shape = RoundedCornerShape(14.dp),
            )
            DropdownMenu(expanded = showModes, onDismissRequest = { showModes = false }) {
                KaitHubChatMode.entries.forEach { option ->
                    DropdownMenuItem(
                        text = { Text(stringResource(option.label)) },
                        leadingIcon = { Icon(option.icon, null) },
                        enabled = enabled,
                        onClick = {
                            showModes = false
                            onModeChange(option)
                        },
                    )
                }
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.kaithub_studio_media)) },
                    leadingIcon = { Icon(HugeIcons.Image02, null) },
                    onClick = {
                        showModes = false
                        onMedia()
                    },
                )
            }
        }
        IconButton(onClick = onConnections, enabled = enabled, modifier = Modifier.size(40.dp).kaitHubPanel(RoundedCornerShape(14.dp))) {
            Icon(HugeIcons.McpServer, stringResource(R.string.kaithub_work_connections))
        }
    }
}
