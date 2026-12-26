package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import me.rerere.hugeicons.stroke.MessageAdd01
import me.rerere.rikkahub.R

@Composable
internal fun ChatModeChooser(
    workMode: Boolean,
    onModeChange: (Boolean) -> Unit,
    onAttach: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier.widthIn(max = 430.dp).fillMaxWidth().padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ModeCard(
                title = stringResource(R.string.kaithub_mode_chat),
                icon = HugeIcons.MessageAdd01,
                active = !workMode,
                onClick = { onModeChange(false) },
                modifier = Modifier.weight(1f),
            )
            ModeCard(
                title = stringResource(R.string.kaithub_mode_work),
                icon = HugeIcons.Files02,
                active = workMode,
                onClick = { onModeChange(true) },
                modifier = Modifier.weight(1f),
            )
        }
        if (workMode) {
            TextButton(onClick = onAttach) {
                Text(stringResource(R.string.kaithub_mode_attach))
            }
        }
    }
}

@Composable
private fun ModeCard(
    title: String,
    icon: ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        modifier = modifier.semantics { selected = active },
        shape = MaterialTheme.shapes.extraLarge,
        color = if (active) palette.primaryContainer else palette.surfaceContainerHigh.copy(alpha = 0.94f),
        contentColor = if (active) palette.onPrimaryContainer else palette.onSurface,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().heightIn(min = 88.dp).padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterVertically),
        ) {
            Icon(icon, contentDescription = null)
            Text(title, style = MaterialTheme.typography.titleMedium)
        }
    }
}
