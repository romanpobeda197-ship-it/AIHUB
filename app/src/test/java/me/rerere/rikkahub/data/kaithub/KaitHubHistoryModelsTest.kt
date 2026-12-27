package me.rerere.rikkahub.data.kaithub

import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class KaitHubHistoryModelsTest {
    @Test
    fun historyRestoresTextAndBranchesWithoutCopyingDevicePaths() {
        val question = UIMessage(
            role = MessageRole.USER,
            parts = listOf(
                UIMessagePart.Text("Привет"),
                UIMessagePart.Document("file:///private/one.pdf", "one.pdf"),
            ),
        )
        val replies = listOf("Один", "Два").map {
            UIMessage(role = MessageRole.ASSISTANT, parts = listOf(UIMessagePart.Text(it)))
        }
        val original = Conversation(
            assistantId = Uuid.random(),
            title = "Проверка истории",
            messageNodes = listOf(MessageNode.of(question), MessageNode(messages = replies, selectIndex = 1)),
        )
        val snapshot = original.toHistoryConversation()
        val encoded = historyJson.encodeToString(KaitHubHistoryConversation.serializer(), snapshot)
        assertFalse(encoded.contains("/private/"))
        assertTrue(snapshot.isPortable())
        val fromCore = historyJson.decodeFromString(KaitHubHistoryConversation.serializer(), encoded)
        val assistant = Uuid.random()
        val restored = fromCore.restore(null, assistant)
        assertEquals(assistant, restored.assistantId)
        assertEquals(snapshot, restored.toHistoryConversation())
        assertEquals("Два", (restored.currentMessages.last().parts.single() as UIMessagePart.Text).text)
        assertEquals(question, fromCore.restore(original, assistant).currentMessages.first())
    }

    @Test
    fun workDocumentResultsSurviveHistoryWithoutToolArgumentsOrLocalPaths() {
        val chatId = Uuid.random()
        val document = UIMessagePart.Document(
            WorkDocumentRef(chatId, Uuid.random()).url,
            "Отчёт.pdf",
            "application/pdf",
        )
        val toolOutput = UIMessagePart.Tool(
            toolCallId = "test-call",
            toolName = "create_work_document",
            input = "{\"text\":\"raw tool arguments\"}",
            output = listOf(document, UIMessagePart.Document("file:///private/one.pdf", "one.pdf")),
        )
        val message = UIMessage(role = MessageRole.ASSISTANT, parts = listOf(toolOutput))
        val chat = Conversation(id = chatId, assistantId = Uuid.random(), messageNodes = listOf(MessageNode.of(message)))
        val snapshot = chat.toHistoryConversation()
        assertTrue(snapshot.isPortable())
        val encoded = historyJson.encodeToString(KaitHubHistoryConversation.serializer(), snapshot)
        assertFalse(encoded.contains("/private/"))
        assertFalse(encoded.contains("raw tool arguments"))
        val restored = historyJson.decodeFromString(KaitHubHistoryConversation.serializer(), encoded)
            .restore(null, Uuid.random())
        assertEquals(document, restored.currentMessages.single().parts.single())
    }

    @Test
    fun anOfflineEditIsNotOverwrittenByAnotherSession() {
        assertEquals(HistoryIncoming.APPLY, reconcileHistory(null, null, "from-server"))
        assertEquals(HistoryIncoming.APPLY, reconcileHistory("base", "base", null))
        assertEquals(HistoryIncoming.ACKNOWLEDGE, reconcileHistory("base", "from-server", "from-server"))
        assertEquals(HistoryIncoming.CONFLICT, reconcileHistory("base", "local-edit", "remote-edit"))
        assertEquals(HistoryIncoming.CONFLICT, reconcileHistory("base", "local-edit", null))
        assertEquals(HistoryIncoming.CONFLICT, reconcileHistory("base", null, "remote-edit"))
    }
}
