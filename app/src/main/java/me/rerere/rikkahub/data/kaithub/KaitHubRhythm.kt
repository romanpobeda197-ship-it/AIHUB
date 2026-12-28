package me.rerere.rikkahub.data.kaithub

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlin.uuid.Uuid

internal const val HYDROGEN_MODEL_ID = "gemini-4-hydrogen-free"
internal val rhythmChatId = Uuid.parse("8bdf7c17-3775-450a-894a-cfa7a7f3233d")

@Serializable
internal data class RhythmInstruction(val instruction: String, val zone: String)

@Serializable
internal data class RhythmSpec(
    val title: String,
    val kind: String,
    val prompt: String,
    val minute: Int,
    val zone: String,
    val enabled: Boolean,
    val schedule: String,
)

@Serializable
internal data class RhythmTask(
    val id: String,
    val title: String,
    val kind: String,
    val prompt: String,
    val minute: Int,
    val zone: String,
    val enabled: Boolean,
    val schedule: String,
    @SerialName("next_at") val nextAt: Long,
    val finished: Boolean = false,
    val running: Boolean = false,
    val stage: String? = null,
) {
    fun spec(enabled: Boolean = this.enabled) = RhythmSpec(title, kind, prompt, minute, zone, enabled, schedule)
}

@Serializable
internal data class RhythmSource(val title: String, val url: String)

@Serializable
internal data class RhythmRun(
    val id: String,
    val title: String,
    val status: String,
    val result: String,
    val sources: List<RhythmSource>,
    @SerialName("created_at") val createdAt: Long,
    @SerialName("image_count") val imageCount: Int,
    @SerialName("task_id") val taskId: String? = null,
)

@Serializable
internal data class RhythmBoard(
    val tasks: List<RhythmTask>,
    val runs: List<RhythmRun>,
    val capabilities: Map<String, Boolean>,
)

@Serializable
internal data class RhythmEvent(
    @SerialName("event_id") val id: Long,
    val title: String,
    val status: String,
)

@Serializable
internal data class RhythmEvents(val events: List<RhythmEvent>)
