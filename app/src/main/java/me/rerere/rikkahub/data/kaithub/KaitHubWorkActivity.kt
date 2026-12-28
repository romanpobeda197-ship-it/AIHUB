package me.rerere.rikkahub.data.kaithub

import androidx.annotation.StringRes
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.R

@StringRes
internal fun UIMessage.runningWorkAction(): Int? {
    val name = parts.asReversed().firstNotNullOfOrNull { part ->
        when (part) {
            is UIMessagePart.Tool -> part.toolName.takeIf {
                part.startedAt != null && part.finishedAt == null && !part.isExecuted && !part.isPending
            }
            is UIMessagePart.ServerTool -> part.toolName.takeUnless { part.isFinished }
            else -> null
        }
    } ?: return null
    return workActivityLabel(name)
}

@StringRes
internal fun workActivityLabel(toolName: String): Int =
    when (toolName) {
        MOXY_TASK_INFO_TOOL -> R.string.kaithub_moxy_check_capabilities
        MOXY_DELEGATE_TASK_TOOL -> R.string.kaithub_moxy_delegate_task
        MOXY_TASK_BOARD_TOOL -> R.string.kaithub_moxy_check_results
        "read_work_document" -> R.string.kaithub_work_activity_read_source
        "open_work_document_version" -> R.string.kaithub_work_activity_open_version
        "create_work_canvas" -> R.string.kaithub_work_activity_save_canvas
        "create_work_document" -> R.string.kaithub_work_activity_save_document
        "calculate_work_expression" -> R.string.kaithub_work_activity_calculate
        "search_web", "scrape_web" -> R.string.kaithub_work_activity_web
        "workspace_read_file" -> R.string.kaithub_work_activity_read_file
        "workspace_write_file", "workspace_edit_file" -> R.string.kaithub_work_activity_edit_file
        "workspace_shell", "workspace_shell_kill", "workspace_shell_output" -> R.string.kaithub_work_activity_terminal
        else -> when {
            toolName.startsWith("mcp__GitHub__", ignoreCase = true) -> R.string.kaithub_work_activity_github
            toolName.contains("search", ignoreCase = true) -> R.string.kaithub_work_activity_web
            else -> R.string.kaithub_work_activity_tool
        }
    }
