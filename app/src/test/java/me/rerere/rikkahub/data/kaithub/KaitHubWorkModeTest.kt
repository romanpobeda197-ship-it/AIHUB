package me.rerere.rikkahub.data.kaithub

import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.withAssistantUpdate
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KaitHubWorkModeTest {
    @Test
    fun existingChatConfigurationDefaultsToChat() {
        val config = Json.decodeFromString(ConversationConfig.serializer(), "{}")
        assertFalse(config.workMode)
    }

    @Test
    fun changingAnAssistantSettingKeepsWorkModeForTheConversation() {
        val settings = Settings()
        val assistant = settings.getCurrentAssistant()
        val conversation = Conversation(
            assistantId = assistant.id,
            messageNodes = emptyList(),
            config = ConversationConfig(workMode = true),
        )
        val updated = conversation.withAssistantUpdate(assistant.copy(enableWebSearch = true), settings)
        assertTrue(checkNotNull(updated.config).workMode)
        assertTrue(checkNotNull(updated.config).enableWebSearch)
    }
}
