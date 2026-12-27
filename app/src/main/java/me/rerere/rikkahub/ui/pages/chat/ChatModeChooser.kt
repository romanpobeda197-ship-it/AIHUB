package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
    var showModes by remember { mutableStateOf(false) }
    val chat = stringResource(R.string.kaithub_mode_chat)
    val work = stringResource(R.string.kaithub_mode_work)

    Row(verticalAlignment = Alignment.CenterVertically) {
        Box {
            FilterChip(
                selected = workMode,
                enabled = enabled,
                onClick = { showModes = true },
                label = { Text(if (workMode) work else chat) },
                leadingIcon = {
                    Icon(
                        if (workMode) HugeIcons.Files02 else HugeIcons.MessageAdd01,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                shape = CircleShape,
            )
            DropdownMenu(expanded = showModes, onDismissRequest = { showModes = false }) {
                DropdownMenuItem(
                    text = { Text(chat) },
                    leadingIcon = { Icon(HugeIcons.MessageAdd01, null) },
                    enabled = enabled,
                    onClick = {
                        showModes = false
                        onModeChange(false)
                    },
                )
                DropdownMenuItem(
                    text = { Text(work) },
                    leadingIcon = { Icon(HugeIcons.Files02, null) },
                    enabled = enabled,
                    onClick = {
                        showModes = false
                        onModeChange(true)
                    },
                )
            }
        }
        if (workMode) {
            IconButton(onClick = onConnections, enabled = enabled, modifier = Modifier.size(40.dp)) {
                Icon(HugeIcons.McpServer, stringResource(R.string.kaithub_work_connections))
            }
        }
    }
}
