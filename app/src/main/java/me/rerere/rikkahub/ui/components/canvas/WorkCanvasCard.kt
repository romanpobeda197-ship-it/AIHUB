package me.rerere.rikkahub.ui.components.canvas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R
import me.rerere.rikkahub.ui.context.LocalKaitHubProfile
import me.rerere.rikkahub.ui.modifier.kaitHubPanel

internal val LocalWorkCanvasOpener = compositionLocalOf<((UIMessagePart.Document) -> Unit)?> { null }

@Composable
internal fun WorkCanvasCard(document: UIMessagePart.Document) {
    val openCanvas = LocalWorkCanvasOpener.current
    var showPreview by remember(document.url) { mutableStateOf(false) }
    val signedIn = LocalKaitHubProfile.current != null
    val shape = MaterialTheme.shapes.large
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(
            modifier = Modifier.kaitHubPanel(shape).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(document.fileName.removeSuffix(".html"), style = MaterialTheme.typography.titleMedium)
            TextButton(
                onClick = {
                    if (openCanvas == null) showPreview = true else openCanvas(document)
                },
                enabled = signedIn,
                modifier = Modifier.align(Alignment.End),
            ) {
                Text(stringResource(R.string.kaithub_canvas_open))
            }
        }
    }
    if (showPreview && signedIn) {
        WorkCanvasDialog(document, onDismiss = { showPreview = false })
    }
}
