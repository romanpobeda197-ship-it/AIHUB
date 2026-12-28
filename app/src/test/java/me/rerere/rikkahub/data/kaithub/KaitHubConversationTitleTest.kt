package me.rerere.rikkahub.data.kaithub

import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.MessageNode
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.uuid.Uuid

class KaitHubConversationTitleTest {
    @Test
    fun chatWithNoStoredTitleUsesItsFirstUserMessage() {
        val chat = Conversation(
            assistantId = Uuid.random(),
            messageNodes = listOf(
                MessageNode.of(UIMessage.user("  Тренажёр   по математике\nдля 3 класса  ")),
                MessageNode.of(UIMessage.user("Поменяй цвет")),
            ),
        )

        assertEquals("Тренажёр по математике для 3 класса", chat.displayTitle)
        assertEquals("Мой тренажёр", chat.copy(title = "Мой тренажёр").displayTitle)
        assertEquals("", chat.copy(messageNodes = emptyList()).displayTitle)
    }
}
