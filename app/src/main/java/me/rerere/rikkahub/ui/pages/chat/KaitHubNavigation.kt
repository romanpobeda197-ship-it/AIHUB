package me.rerere.rikkahub.ui.pages.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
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
import androidx.compose.ui.graphics.Color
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
import me.rerere.rikkahub.ui.modifier.kaitHubPanel
import me.rerere.rikkahub.ui.moxy.components.MoxyAvatar
import me.rerere.rikkahub.ui.moxy.model.MoxyVisualState
import me.rerere.rikkahub.ui.moxy.theme.MoxyNight
import me.rerere.rikkahub.ui.moxy.theme.MoxyViolet

internal enum class KaitHubTab(val label: Int, val icon: ImageVector, val route: Screen?) {
    CHAT(R.string.kaithub_mode_chat, HugeIcons.BubbleChat, null),
    RHYTHM(R.string.kaithub_nav_rhythm, HugeIcons.AiMagic, Screen.Rhythm),
    STUDIO(R.string.kaithub_nav_studio, HugeIcons.GridView, Screen.Studio),
}

@Composable
internal fun KaitHubNavigation(
    selected: KaitHubTab,
    modifier: Modifier = Modifier,
    moxyState: MoxyVisualState = MoxyVisualState.IDLE,
) {
    val navigator = LocalNavController.current
    val barShape = RoundedCornerShape(20.dp)
    val tabShape = RoundedCornerShape(16.dp)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = barShape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Row(
            Modifier.fillMaxWidth().kaitHubPanel(barShape, strength = 0.6f)
                .selectableGroup().padding(horizontal = 4.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KaitHubTab.entries.forEach { tab ->
                val active = tab == selected
                val moxy = tab == KaitHubTab.RHYTHM
                Surface(
                    modifier = Modifier.weight(if (moxy) 1.35f else 1f),
                    shape = tabShape,
                    color = when {
                        moxy -> MoxyNight
                        active -> MaterialTheme.colorScheme.primaryContainer
                        else -> Color.Transparent
                    },
                    contentColor = when {
                        moxy -> Color(0xFFE9E6FF)
                        active -> MaterialTheme.colorScheme.onPrimaryContainer
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                ) {
                    Column(
                        modifier = Modifier
                            .then(
                                when {
                                    moxy -> Modifier.kaitHubPanel(tabShape, MoxyViolet, if (active) 1f else 0.78f, dark = true)
                                    active -> Modifier.kaitHubPanel(tabShape)
                                    else -> Modifier
                                },
                            )
                            .selectable(active, role = Role.Tab) {
                                if (!active) navigator.showPrimaryTab(tab.route)
                            }
                            .heightIn(min = if (moxy) 65.dp else 48.dp)
                            .padding(vertical = 5.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
                    ) {
                        if (moxy) MoxyAvatar(32.dp, state = moxyState)
                        else Icon(tab.icon, contentDescription = null, modifier = Modifier.size(24.dp))
                        Text(stringResource(tab.label), style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
        }
    }
}
