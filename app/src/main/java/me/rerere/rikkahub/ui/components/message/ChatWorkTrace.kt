package me.rerere.rikkahub.ui.components.message

import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import me.rerere.rikkahub.ui.modifier.kaitHubGloss
import me.rerere.rikkahub.ui.moxy.animation.moxyMotionEnabled
import me.rerere.rikkahub.ui.moxy.animation.rememberMoxyPhase
import me.rerere.rikkahub.ui.moxy.model.MoxyVisualState
import me.rerere.rikkahub.ui.moxy.theme.colors
import me.rerere.rikkahub.ui.theme.LocalDarkMode
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import me.rerere.ai.ui.ServerToolStatus
import me.rerere.ai.ui.ToolApprovalState
import me.rerere.ai.ui.UIMessagePart
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.AiMagic
import me.rerere.hugeicons.stroke.Cancel01
import me.rerere.hugeicons.stroke.ComputerTerminal01
import me.rerere.hugeicons.stroke.FolderCode
import me.rerere.hugeicons.stroke.Github
import me.rerere.hugeicons.stroke.Search01
import me.rerere.rikkahub.R
import me.rerere.rikkahub.data.ai.tools.CHAT_WEB_SEARCH
import me.rerere.rikkahub.data.ai.tools.chatSearchProvider
import me.rerere.rikkahub.data.ai.tools.searchPayload
import me.rerere.rikkahub.data.ai.tools.stringValue
import me.rerere.rikkahub.data.kaithub.workActivityLabel
import me.rerere.rikkahub.ui.context.LocalSettings
import me.rerere.rikkahub.utils.openUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun Modifier.chatActivityPanel(state: MoxyVisualState): Modifier {
    val shape = RoundedCornerShape(16.dp)
    val motion = state != MoxyVisualState.IDLE && moxyMotionEnabled()
    val phase = rememberMoxyPhase(state, motion)
    return clip(shape)
        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .kaitHubGloss(shape, state.colors().first(), LocalDarkMode.current, phase.takeIf { motion })
}

@Composable
internal fun ChatWorkTrace(steps: List<ThinkingStep>) {
    val actions = remember(steps) {
        steps.filter { step ->
            when (step) {
                is ThinkingStep.ToolStep -> step.tool.startedAt != null || step.tool.isExecuted
                is ThinkingStep.ServerToolStep -> true
                else -> false
            }
        }.takeLast(4)
    }
    if (actions.isEmpty()) return
    Column(
        modifier = Modifier.chatActivityPanel(MoxyVisualState.WORKING).padding(horizontal = 10.dp, vertical = 5.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        actions.forEach { step ->
            when (step) {
                is ThinkingStep.ToolStep -> ChatLocalToolAction(step.tool)
                is ThinkingStep.ServerToolStep -> {
                    val tool = step.tool
                    val action = workActivityLabel(tool.toolName)
                    val title = stringResource(action).trimEnd('…')
                    val failed = tool.status == ServerToolStatus.FAILED
                    val status = when {
                        failed -> R.string.kaithub_chat_action_failed
                        tool.isFinished -> R.string.kaithub_chat_action_finished
                        else -> R.string.kaithub_chat_action_running
                    }
                    WorkTraceRow(action, stringResource(status, title), failed)
                }
                else -> Unit
            }
        }
    }
}

@Composable
private fun ChatLocalToolAction(tool: UIMessagePart.Tool) {
    val action = workActivityLabel(tool.toolName)
    val payload = remember(tool.output) { tool.searchPayload() }
    val failed = tool.approvalState is ToolApprovalState.Denied || payload?.get("error") != null
    val args = remember(tool.input) { tool.inputAsJson() as? JsonObject }
    val query = args?.stringValue("query").orEmpty()
    val destination = when (tool.toolName) {
        "scrape_web" -> args?.stringValue("url") ?: (args?.get("urls") as? JsonArray)
            ?.firstOrNull()?.toString()?.trim('"')
        "read_work_document", "workspace_read_file", "workspace_write_file", "workspace_edit_file" ->
            args?.stringValue("path") ?: args?.stringValue("title")
        else -> null
    }
    val line = if (tool.toolName == CHAT_WEB_SEARCH) {
        val provider = payload?.stringValue("provider") ?: tool.metadata?.stringValue("searchProvider")
            ?: LocalSettings.current.chatSearchProvider(query)
        when {
            failed -> stringResource(R.string.kaithub_chat_search_unavailable) + " · " + provider
            !tool.isExecuted -> stringResource(R.string.kaithub_chat_search_running, provider, query)
            else -> {
                val count = (payload?.get("items") as? JsonArray)?.size ?: 0
                val result = if (count > 0) stringResource(R.string.chat_message_tool_search_results_count, count)
                    else stringResource(R.string.kaithub_chat_search_no_results)
                "$provider · $result"
            }
        }
    } else {
        val title = stringResource(action).trimEnd('…')
        val label = when {
            failed -> R.string.kaithub_chat_action_failed
            tool.isExecuted -> R.string.kaithub_chat_action_finished
            else -> R.string.kaithub_chat_action_running
        }
        listOfNotNull(stringResource(label, title), destination?.take(100)).joinToString(" · ")
    }
    WorkTraceRow(action, line, failed)
}

@Composable
private fun WorkTraceRow(action: Int, line: String, failed: Boolean = false) {
    val icon = when {
        failed -> HugeIcons.Cancel01
        action == R.string.kaithub_work_activity_web -> HugeIcons.Search01
        action == R.string.kaithub_work_activity_github -> HugeIcons.Github
        action == R.string.kaithub_work_activity_terminal -> HugeIcons.ComputerTerminal01
        action == R.string.kaithub_work_activity_read_source || action == R.string.kaithub_work_activity_read_file ->
            HugeIcons.FolderCode
        else -> HugeIcons.AiMagic
    }
    val color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp), tint = color)
        Text(line, color = color, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ChatSearchSources(tools: List<UIMessagePart.Tool>) {
    val searches = remember(tools) {
        tools.asReversed().filter { it.toolName == CHAT_WEB_SEARCH }.mapNotNull { it.searchPayload() }
    }
    val sources = remember(searches) {
        searches.flatMap { payload ->
            (payload["items"] as? JsonArray).orEmpty().mapNotNull { item ->
                val row = item as? JsonObject ?: return@mapNotNull null
                val url = row.stringValue("url")?.toHttpUrlOrNull() ?: return@mapNotNull null
                if (url.username.isNotEmpty() || url.password.isNotEmpty()) return@mapNotNull null
                val title = row.stringValue("title")?.takeIf { it.isNotBlank() } ?: url.host
                url.toString() to title
            }
        }.distinctBy { it.first }.take(5)
    }
    if (sources.isEmpty()) {
        val latest = searches.firstOrNull() ?: return
        val message = if (latest["error"] != null) R.string.kaithub_chat_search_unavailable
            else R.string.kaithub_chat_search_no_results
        Text(
            stringResource(message),
            modifier = Modifier.padding(horizontal = 8.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.bodySmall,
        )
        return
    }
    val context = LocalContext.current
    Column(Modifier.padding(horizontal = 8.dp)) {
        Text(stringResource(R.string.kaithub_chat_search_sources), style = MaterialTheme.typography.titleSmall)
        for ((url, title) in sources) {
            TextButton(onClick = { context.openUrl(url) }) {
                Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
