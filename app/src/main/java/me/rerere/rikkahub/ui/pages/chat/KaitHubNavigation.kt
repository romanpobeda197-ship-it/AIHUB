package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.hugeicons.stroke.BubbleChat
import me.rerere.hugeicons.stroke.GridView
import me.rerere.rikkahub.R
import me.rerere.rikkahub.Screen
import me.rerere.rikkahub.ui.context.LocalNavController
import kotlin.uuid.Uuid

internal val rhythmChatId = Uuid.parse("8bdf7c17-3775-450a-894a-cfa7a7f3233d")

internal enum class KaitHubTab(val label: Int, val icon: ImageVector, val route: Screen?) {
    CHAT(R.string.kaithub_mode_chat, HugeIcons.BubbleChat, null),
    RHYTHM(R.string.kaithub_nav_rhythm, HugeIcons.AiMagic, Screen.Rhythm),
    STUDIO(R.string.kaithub_nav_studio, HugeIcons.GridView, Screen.Studio),
}

@Composable
internal fun KaitHubNavigation(selected: KaitHubTab, modifier: Modifier = Modifier) {
    val navigator = LocalNavController.current
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.selectableGroup().padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            KaitHubTab.entries.forEach { tab ->
                val active = tab == selected
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(16.dp),
                    color = if (active) MaterialTheme.colorScheme.primaryContainer
                        else MaterialTheme.colorScheme.surfaceContainerLow,
                    contentColor = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Column(
                        modifier = Modifier.selectable(active, role = Role.Tab) {
                            if (!active) navigator.showPrimaryTab(tab.route)
                        }.padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(1.dp),
                    ) {
                        Icon(tab.icon, contentDescription = null, modifier = Modifier.size(19.dp))
                        Text(stringResource(tab.label), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
    }
}
