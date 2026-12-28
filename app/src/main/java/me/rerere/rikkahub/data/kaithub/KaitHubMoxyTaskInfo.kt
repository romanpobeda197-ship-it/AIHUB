package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import java.io.IOException
import java.time.ZoneId
import kotlin.uuid.Uuid

internal const val MOXY_TASK_INFO_TOOL = "moxy_task_capabilities"
internal const val MOXY_DELEGATE_TASK_TOOL = "moxy_delegate_task"
internal const val MOXY_TASK_BOARD_TOOL = "moxy_task_board"

/** Moxy's background tools always run with the current account's Core session. */
class KaitHubMoxyTaskInfo internal constructor(
    private val api: KaitHubAccountApi,
    private val session: KaitHubSession,
    private val onTaskAccepted: () -> Unit,
) {
    internal fun tool() = Tool(
        name = MOXY_TASK_INFO_TOOL,
        description = "Check which scheduled task types this account can use on KaitHUB Core. " +
            "This read-only call does not create, confirm, run, or edit a schedule.",
        parameters = { InputSchema.Obj(JsonObject(emptyMap())) },
        execute = {
            coreResult {
                val capabilities = withTimeoutOrNull(5_000) { api.rhythmBoard(session).capabilities }
                buildJsonObject {
                    put("status", if (capabilities == null) "unavailable" else "ok")
                    if (capabilities == null) return@buildJsonObject
                    put("planner", capabilities["text"] == true)
                    put("news_digest", capabilities["news"] == true)
                    put("web_search", capabilities["web"] == true)
                    put("calculate", capabilities["calculate"] == true)
                    put("vk_drafts", capabilities["vk"] == true)
                    put("images", capabilities["images"] == true)
                    put("result_files", capabilities["result_files"] == true)
                }
            }
        },
    )

    internal fun delegateTool(requestId: Uuid, instruction: String) = Tool(
        name = MOXY_DELEGATE_TASK_TOOL,
        description = "Assign the latest user request to the Core worker for background or scheduled execution. " +
            "The original request is passed automatically. Use only if the user actually delegated a task. " +
            "Supports text deliverables, research, calculations, and VK drafts. Returns a saved task or a blocker.",
        parameters = { InputSchema.Obj(JsonObject(emptyMap())) },
        execute = {
            coreResult {
                api.delegateMoxyTask(session, requestId, instruction, ZoneId.systemDefault().id).also {
                    if (it["status"]?.jsonPrimitive?.contentOrNull == "accepted") onTaskAccepted()
                }
            }
        },
    )

    internal fun boardTool() = Tool(
        name = MOXY_TASK_BOARD_TOOL,
        description = "Read the current account's background tasks and latest completed results. " +
            "Use for requests about task progress or previous results.",
        parameters = { InputSchema.Obj(JsonObject(emptyMap())) },
        execute = { coreResult {
            val board = api.rhythmBoard(session)
            buildJsonObject {
                put("status", "ok")
                put("tasks", buildJsonArray {
                    board.tasks.take(12).forEach { task ->
                        addJsonObject {
                            put("title", task.title)
                            put("schedule", task.schedule)
                            put("enabled", task.enabled)
                            put("running", task.running)
                            put("finished", task.finished)
                            task.stage?.let { put("stage", it) }
                            if (task.enabled) put("next_at", task.nextAt)
                        }
                    }
                })
                put("runs", buildJsonArray {
                    board.runs.take(3).forEach { run ->
                        addJsonObject {
                            put("title", run.title)
                            put("status", run.status)
                            put("created_at", run.createdAt)
                            put("result", run.result.take(4_000))
                            put("images", run.imageCount)
                            put("sources", buildJsonArray {
                                run.sources.take(8).forEach { source ->
                                    addJsonObject {
                                        put("title", source.title)
                                        put("url", source.url)
                                    }
                                }
                            })
                        }
                    }
                })
            }
        } },
    )

    private suspend fun coreResult(action: suspend () -> JsonObject): List<UIMessagePart> {
        val result = try {
            action()
        } catch (error: KaitHubHttpException) {
            errorStatus(when (error.status) {
                400 -> "invalid_request"
                401, 403 -> "access_required"
                404 -> "core_update_required"
                else -> "unavailable"
            })
        } catch (_: IOException) {
            errorStatus("unavailable")
        }
        return listOf(UIMessagePart.Text(result.toString()))
    }

    private fun errorStatus(status: String) = buildJsonObject { put("status", status) }
}
