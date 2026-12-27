package me.rerere.rikkahub.data.kaithub

import androidx.annotation.StringRes
import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.R

@StringRes
internal fun UIMessage.runningWorkAction(): Int? {
    val tool = getTools().lastOrNull {
        it.startedAt != null && it.finishedAt == null && !it.isExecuted && !it.isPending
    } ?: return null
    return when (tool.toolName) {
        "read_work_document" -> R.string.kaithub_work_activity_read_source
        "open_work_document_version" -> R.string.kaithub_work_activity_open_version
        "create_work_canvas" -> R.string.kaithub_work_activity_save_canvas
        "create_work_document" -> R.string.kaithub_work_activity_save_document
        "calculate_work_expression" -> R.string.kaithub_work_activity_calculate
        "search_web", "scrape_web" -> R.string.kaithub_work_activity_web
        "workspace_read_file" -> R.string.kaithub_work_activity_read_file
        "workspace_write_file", "workspace_edit_file" -> R.string.kaithub_work_activity_edit_file
        "workspace_shell", "workspace_shell_kill", "workspace_shell_output" -> R.string.kaithub_work_activity_terminal
        else -> if (tool.toolName.startsWith("mcp__GitHub__", ignoreCase = true)) {
            R.string.kaithub_work_activity_github
        } else {
            R.string.kaithub_work_activity_tool
        }
    }
}
