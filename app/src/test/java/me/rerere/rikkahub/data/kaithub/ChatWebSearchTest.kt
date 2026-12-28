package me.rerere.rikkahub.data.kaithub

import me.rerere.ai.ui.UIMessage
import me.rerere.rikkahub.data.ai.tools.explicitChatSearchQuery
import me.rerere.rikkahub.data.ai.tools.initialWebSearchQuery
import me.rerere.rikkahub.data.ai.tools.useAiNewsFeeds
import me.rerere.rikkahub.data.datastore.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatWebSearchTest {
    @Test
    fun `explicit internet request seeds a fresh query without a search switch`() {
        val history = listOf(UIMessage.user("Поищи в интернете последние новости в сфере ии"))
        val query = requireNotNull(history.initialWebSearchQuery())

        assertEquals("последние новости в сфере ии", query)
        assertTrue(Settings().useAiNewsFeeds(query))
        assertEquals("обновления Kotlin", explicitChatSearchQuery("Поищи в сети обновления Kotlin"))
        assertEquals("свежие новости про космос", explicitChatSearchQuery("Найди свежие новости про космос"))
        assertFalse(Settings().useAiNewsFeeds("последние новости в сфере ИИ в Китае"))
    }

    @Test
    fun `regular chat and synthetic messages do not start an external search`() {
        assertNull(explicitChatSearchQuery("Объясни, как работает поиск в интернете"))
        assertNull(explicitChatSearchQuery("Найди производную функции"))
        assertNull(explicitChatSearchQuery("Поищи в интернете"))
        val internal = UIMessage.user("Поищи в интернете новости").copy(isSynthetic = true)
        assertNull(listOf(internal).initialWebSearchQuery())
    }
}
