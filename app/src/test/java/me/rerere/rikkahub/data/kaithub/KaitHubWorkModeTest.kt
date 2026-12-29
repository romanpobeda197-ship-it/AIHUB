package me.rerere.rikkahub.data.kaithub

import kotlin.uuid.Uuid
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.data.ai.forCanvasTransport
import me.rerere.rikkahub.data.ai.mcp.KAIT_HUB_GITHUB_MCP_URL
import me.rerere.rikkahub.data.ai.mcp.githubWorkHeaders
import me.rerere.rikkahub.data.ai.mcp.githubWriteTools
import me.rerere.rikkahub.data.ai.mcp.kaitHubGitHubMcp
import me.rerere.rikkahub.data.ai.mcp.kaitHubGitHubMcpId
import me.rerere.rikkahub.data.ai.tools.local.LocalToolOption
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.getCurrentAssistant
import me.rerere.rikkahub.data.model.Assistant
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.KaitHubChatMode
import me.rerere.rikkahub.data.model.getAssistantOf
import me.rerere.rikkahub.data.model.kaitHubMode
import me.rerere.rikkahub.data.model.withKaitHubMode
import me.rerere.rikkahub.data.model.withAssistantUpdate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class KaitHubWorkModeTest {
    @Test
    fun builtInChatsDefaultToSearchAndKeepExplicitOptOuts() {
        val settings = Settings()
        val assistant = settings.getCurrentAssistant()
        val chat = Conversation(
            assistantId = assistant.id,
            messageNodes = emptyList(),
            config = Json.decodeFromString(ConversationConfig.serializer(), """{"enableWebSearch":false}"""),
        )
        val moxy = chat.copy(id = rhythmChatId)
        assertTrue(settings.getAssistantOf(chat.copy(config = null)).enableWebSearch)
        assertTrue(settings.getAssistantOf(chat).enableWebSearch)
        assertTrue(settings.getAssistantOf(moxy).enableWebSearch)
        val custom = Assistant(enableWebSearch = false)
        val customSettings = settings.copy(assistants = settings.assistants + custom)
        assertFalse(customSettings.getAssistantOf(chat.copy(assistantId = custom.id)).enableWebSearch)
        val disabled = chat.copy(config = checkNotNull(chat.config).copy(defaultSearchDisabled = true))
            .withAssistantUpdate(assistant.copy(enableWebSearch = true), settings)
        val persisted = Json.decodeFromString(
            ConversationConfig.serializer(),
            Json.encodeToString(ConversationConfig.serializer(), checkNotNull(disabled.config)),
        )
        assertFalse(settings.getAssistantOf(disabled.copy(config = persisted)).enableWebSearch)
        val legacyMoxy = Json.decodeFromString(ConversationConfig.serializer(), """{"moxySearchDisabled":true}""")
        assertFalse(settings.getAssistantOf(moxy.copy(config = legacyMoxy)).enableWebSearch)
    }

    @Test
    fun `Canvas persists per conversation and survives assistant edits`() {
        val settings = Settings()
        val assistant = settings.getCurrentAssistant()
        val chat = Conversation(assistantId = assistant.id, messageNodes = emptyList())

        val canvas = chat.withKaitHubMode(settings, KaitHubChatMode.CANVAS)
            .withAssistantUpdate(assistant.copy(enableWebSearch = true), settings)
        val roundTrip = Json.decodeFromString(
            ConversationConfig.serializer(),
            Json.encodeToString(ConversationConfig.serializer(), checkNotNull(canvas.config)),
        )

        assertEquals(KaitHubChatMode.CHAT, chat.config.kaitHubMode)
        assertEquals(KaitHubChatMode.WORK, ConversationConfig(workMode = true).kaitHubMode)
        assertTrue(roundTrip.workMode)
        assertEquals(KaitHubChatMode.CANVAS, roundTrip.kaitHubMode)
        assertEquals(KaitHubChatMode.WORK, canvas.withKaitHubMode(settings, KaitHubChatMode.WORK).config.kaitHubMode)
        assertEquals(KaitHubChatMode.CHAT, canvas.withKaitHubMode(settings, KaitHubChatMode.CHAT).config.kaitHubMode)
    }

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

    @Test
    fun `chat retains configured tools while plain HTML generation omits connections`() {
        val configured = Assistant(
            workspaceId = Uuid.random(),
            mcpServers = setOf(kaitHubGitHubMcpId, Uuid.random()),
            enabledSkills = setOf("review"),
            localTools = listOf(LocalToolOption.TimeInfo, LocalToolOption.JavascriptEngine),
            enableWebSearch = true,
            enableMemory = true,
        )
        val chat = configured.forCanvasTransport(textOnly = true)
        assertNull(chat.workspaceId)
        assertTrue(chat.mcpServers.isEmpty())
        assertTrue(chat.enabledSkills.isEmpty())
        assertEquals(listOf(LocalToolOption.TimeInfo), chat.localTools)
        assertTrue(chat.enableWebSearch)
        assertTrue(chat.enableMemory)
        assertSame(configured, configured.forCanvasTransport(textOnly = false))
    }

    @Test
    fun `GitHub preset sends only selected tools to the fixed endpoint`() {
        val config = kaitHubGitHubMcp("encrypted-fixture")
        assertEquals(KAIT_HUB_GITHUB_MCP_URL, config.url)
        assertTrue(config.commonOptions.headers.isEmpty())
        val headers = config.githubWorkHeaders {
            assertEquals("encrypted-fixture", it)
            "fixture"
        }.toMap()
        assertEquals("Bearer fixture", headers["Authorization"])
        val tools = headers.getValue("X-MCP-Tools").split(",")
        assertTrue("get_file_contents" in tools)
        assertTrue(tools.containsAll(githubWriteTools))
        assertFalse("merge_pull_request" in tools)
        assertTrue(runCatching {
            config.copy(url = "https://example.com/mcp/").githubWorkHeaders {
                error("Must not decrypt credentials for a replacement server")
            }
        }.exceptionOrNull() is IllegalArgumentException)
    }
}
