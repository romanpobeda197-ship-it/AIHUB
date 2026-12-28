package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.ai.tools.CHAT_WEB_SEARCH
import me.rerere.rikkahub.data.ai.tools.ChatWebResearch
import me.rerere.rikkahub.data.ai.tools.compactWebResearchHistory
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
    fun `built-in assistants can start a fresh AI digest without a search command`() {
        val request = "Подготовь сводку из трёх важных новостей ИИ за последние 24 часа."
        val history = listOf(UIMessage.user("$request Собери сводку в PDF."))
        val query = requireNotNull(history.initialWebSearchQuery(includeAiDigest = true))
        assertTrue(Settings().useAiNewsFeeds(query))
        assertNull(history.initialWebSearchQuery())
        assertNull(listOf(UIMessage.user("$request Делай это каждый день.")).initialWebSearchQuery(includeAiDigest = true))
    }

    @Test
    fun `large previous web output cannot bloat the next request`() {
        val previousResults = List(25) { index ->
            val article = "Новость ".repeat(1_500)
            val output = """{"items":[{"id":"news","url":"https://example.com/news","title":"Article","text":"$article"}]}"""
            UIMessagePart.Tool("search-$index", CHAT_WEB_SEARCH, "{}", listOf(UIMessagePart.Text(output)))
        }
        val savedFile = UIMessagePart.Tool("save", "create_work_document", "{}", listOf(UIMessagePart.Text("PDF saved")))
        val previousReply = UIMessage(role = MessageRole.ASSISTANT, parts = previousResults + savedFile)
        val history = listOf(UIMessage.user("Summarize"), previousReply, UIMessage.user("Why did you stop?"))

        val context = history.compactWebResearchHistory()
        val outputs = context[1].getTools()
        assertEquals(previousResults.size + 1, outputs.size)
        assertTrue(outputs.take(25).sumOf { (it.output.single() as UIMessagePart.Text).text.length } < 4_000)
        assertTrue((outputs[24].output.single() as UIMessagePart.Text).text.contains("https://example.com/news"))
        assertEquals(savedFile, outputs.last())
        assertTrue((history[1].getTools()[0].output.single() as UIMessagePart.Text).text.length > 10_000)
    }

    @Test
    fun `batched lookups share a budget and duplicate queries cost no lookup`() = runTest {
        var lookups = 0
        val research = ChatWebResearch(emptyList(), isAiBrief = false)
        val search = research.wrap(Tool(CHAT_WEB_SEARCH, "Search", execute = {
            lookups++
            listOf(UIMessagePart.Text("""{"items":[]}"""))
        }))
        for (query in listOf("one", "one", "two", "three", "four")) {
            search.execute(JsonPrimitive(query))
        }
        assertEquals(3, lookups)
        assertTrue(CHAT_WEB_SEARCH in research.excludedTools())
    }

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
