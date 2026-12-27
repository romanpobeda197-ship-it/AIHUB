package me.rerere.rikkahub.data.kaithub

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.ai.util.InstantSerializer
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import java.security.MessageDigest
import java.time.Instant
import kotlin.uuid.Uuid

internal const val HISTORY_MAX_BODY_BYTES = 2 * 1024 * 1024L
internal val historyJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

internal enum class KaitHubHistoryPhase { SYNCING, CURRENT, PENDING, OFFLINE }

internal data class KaitHubHistoryStatus(val userId: String, val phase: KaitHubHistoryPhase)

@Serializable
internal data class KaitHubHistoryPage(
    val chats: List<KaitHubHistoryEntry>,
    val cursor: Long,
    @SerialName("has_more") val hasMore: Boolean,
)

@Serializable
internal data class KaitHubHistoryEntry(val id: Uuid, val revision: Long, val deleted: Boolean)

@Serializable
internal data class KaitHubHistoryRecord(
    val id: Uuid,
    val revision: Long,
    val conversation: KaitHubHistoryConversation?,
)

@Serializable
internal data class KaitHubHistoryWrite(
    @SerialName("expected_revision") val expectedRevision: Long,
    val conversation: KaitHubHistoryConversation?,
)

@Serializable
internal data class KaitHubHistoryReceipt(val id: Uuid, val revision: Long)

@Serializable
internal data class KaitHubHistoryConversation(
    val id: Uuid,
    val title: String,
    val messageNodes: List<MessageNode>,
    @Serializable(with = InstantSerializer::class) val createAt: Instant,
    @Serializable(with = InstantSerializer::class) val updateAt: Instant,
    val isPinned: Boolean = false,
) {
    fun isPortable(): Boolean {
        val nodeIds = mutableSetOf<Uuid>()
        val messageIds = mutableSetOf<Uuid>()
        return messageNodes.all { node ->
            nodeIds.add(node.id) && node.selectIndex in node.messages.indices && node.messages.all { message ->
                messageIds.add(message.id) && message == message.portableHistoryMessage()
            }
        }
    }

    fun fingerprint(): String = MessageDigest.getInstance("SHA-256")
        .digest(historyJson.encodeToString(serializer(), this).encodeToByteArray())
        .joinToString("") { "%02x".format(it) }

    fun restore(original: Conversation?, defaultAssistantId: Uuid): Conversation {
        val localMessages = original?.messageNodes.orEmpty()
            .flatMap { it.messages }.associateBy { it.id }
        val nodes = messageNodes.map { node ->
            node.copy(messages = node.messages.map { incoming ->
                localMessages[incoming.id]?.takeIf { it.portableHistoryMessage() == incoming } ?: incoming
            })
        }
        return (original ?: Conversation(id = id, assistantId = defaultAssistantId, messageNodes = emptyList()))
            .copy(title = title, messageNodes = nodes, createAt = createAt, updateAt = updateAt, isPinned = isPinned)
    }
}

internal fun Conversation.toHistoryConversation(): KaitHubHistoryConversation {
    val nodes = messageNodes.mapNotNull { node ->
        val retained = node.messages.mapIndexedNotNull { index, message ->
            message.portableHistoryMessage()?.let { index to it }
        }
        if (retained.isEmpty()) return@mapNotNull null
        val selected = retained.indexOfFirst { it.first == node.selectIndex }.coerceAtLeast(0)
        MessageNode(id = node.id, messages = retained.map { it.second }, selectIndex = selected)
    }
    return KaitHubHistoryConversation(id, title, nodes, createAt, updateAt, isPinned)
}

// Archive visible conversation text. Provider/tool metadata and device paths cannot be replayed on another device.
private fun UIMessage.portableHistoryMessage(): UIMessage? {
    if (role != MessageRole.USER && role != MessageRole.ASSISTANT) return null
    val visible = parts.flatMap { part ->
        when (part) {
            is UIMessagePart.Text -> listOf(UIMessagePart.Text(part.text))
            is UIMessagePart.Document -> {
                if (part.workDocumentRef() != null) {
                    listOf(part.copy(metadata = null))
                } else {
                    val fileName = part.fileName.substringAfterLast('/').substringAfterLast('\\')
                    listOf(UIMessagePart.Text("[Файл: $fileName]"))
                }
            }
            is UIMessagePart.Tool -> part.output.filterIsInstance<UIMessagePart.Document>()
                .filter { it.workDocumentRef() != null }
                .map { it.copy(metadata = null) }
            is UIMessagePart.Image -> listOf(UIMessagePart.Text("[Изображение]"))
            is UIMessagePart.Video -> listOf(UIMessagePart.Text("[Видео]"))
            is UIMessagePart.Audio -> listOf(UIMessagePart.Text("[Аудио]"))
            else -> emptyList()
        }
    }
    if (visible.isEmpty()) return null
    return UIMessage(
        id = id,
        role = role,
        parts = visible,
        createdAt = createdAt,
        finishedAt = finishedAt,
        modelSnapshot = modelSnapshot,
        translation = translation,
    )
}

@Serializable
internal data class KaitHubHistoryCheckpoint(val revision: Long, val fingerprint: String?)

internal enum class HistoryIncoming { ACKNOWLEDGE, APPLY, CONFLICT }

internal fun reconcileHistory(
    base: String?,
    local: String?,
    incoming: String?,
): HistoryIncoming = when {
    local == incoming -> HistoryIncoming.ACKNOWLEDGE
    local == base -> HistoryIncoming.APPLY
    else -> HistoryIncoming.CONFLICT
}
