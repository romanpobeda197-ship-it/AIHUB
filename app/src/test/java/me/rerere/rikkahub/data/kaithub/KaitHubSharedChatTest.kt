package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.test.runTest
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.ai.resolveConversationMetaModel
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.model.ConversationConfig
import me.rerere.rikkahub.data.model.getChatModelOf
import me.rerere.rikkahub.data.model.withModelSelection
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

class KaitHubSharedChatTest {
    @Test
    fun `account fetches only supported shared chat models with stable IDs`() = runTest {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("$KAIT_HUB_CORE_ORIGIN/api/v1/models", request.url.toString())
            assertEquals("Bearer test-session", request.header("Authorization"))
            val body = """
                {"revision":2,"default_id":"shared","models":[
                    {"id":"shared","name":"Shared","provider":"teamorouter","protocol":"openai_chat","enabled":true},
                    {"id":"off","name":"Off","provider":"teamorouter","protocol":"openai_chat","enabled":false},
                    {"id":"native","name":"Native","provider":"teamorouter","protocol":"anthropic_messages","enabled":true}]}
            """.trimIndent()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val api = KaitHubAccountApi(client)
        val session = KaitHubSession(KAIT_HUB_CORE_ORIGIN, "test-session", Long.MAX_VALUE)
        val catalog = api.modelCatalog(session)
        val provider = requireNotNull(catalog.chatProvider())
        val model = provider.models.single()
        assertEquals(catalog.defaultId, model.modelId)
        assertEquals(catalog.chatProvider()?.models?.single()?.id, model.id)
        assertEquals("", provider.apiKey)
    }

    @Test
    fun `shared default fills empty chat but keeps configured and pinned models`() {
        val catalog = KaitHubModelCatalog("shared", listOf(
            KaitHubCatalogModel("shared", "Shared", "teamorouter", "openai_chat", enabled = true),
        ))
        val shared = requireNotNull(catalog.chatProvider())
        val coreModel = shared.models.single()
        val local = Model(modelId = "local")
        val chat = Conversation.ofId(Uuid.random())
        val empty = Settings(providers = listOf(ProviderSetting.OpenAI(models = listOf(local))))
        val connected = empty.copy(sharedChatProvider = shared, sharedChatDefaultId = coreModel.id)

        assertNull(empty.getChatModelOf(chat))
        assertEquals(coreModel, connected.getChatModelOf(chat))
        assertEquals(local, connected.copy(chatModelId = local.id).getChatModelOf(chat))
        val pinned = chat.copy(config = ConversationConfig(chatModelId = coreModel.id))
        assertEquals(coreModel, connected.copy(chatModelId = local.id).getChatModelOf(pinned))
        assertEquals(local, empty.copy(chatModelId = local.id).getChatModelOf(pinned))
    }

    @Test
    fun `auto is the default and manual Core selection survives catalog changes without substitution`() {
        val catalog = KaitHubModelCatalog("shared", listOf(
            KaitHubCatalogModel(
                "shared", "Shared", "teamorouter", "openai_chat", enabled = true,
                reasoningEfforts = listOf("low"),
            ),
        ), routing = true)
        val provider = requireNotNull(catalog.chatProvider())
        val auto = provider.models.first()
        val manual = provider.models.last()
        val settings = Settings(
            sharedChatProvider = provider,
            sharedChatDefaultId = auto.id,
            sharedChatFastId = manual.id,
        )
        val chat = Conversation.ofId(Uuid.random())
        val pinned = chat.withModelSelection(manual, settings)
        assertEquals(KAIT_HUB_AUTO_MODEL, settings.getChatModelOf(chat)?.modelId)
        assertEquals(manual, settings.getChatModelOf(pinned))
        assertEquals(manual, settings.resolveConversationMetaModel(chat))
        assertEquals(ReasoningLevel.LOW, manual.effectiveReasoningLevel(ReasoningLevel.LOW))
        assertEquals(ReasoningLevel.AUTO, manual.effectiveReasoningLevel(ReasoningLevel.HIGH))
        assertNull(settings.copy(sharedChatProvider = provider.copy(models = listOf(auto))).getChatModelOf(pinned))
        assertEquals(auto, settings.getChatModelOf(pinned.withModelSelection(auto, settings)))
    }

    @Test
    fun `automatic title and suggestions use Core only for Core chats without a fast model`() {
        val catalog = KaitHubModelCatalog("shared", listOf(
            KaitHubCatalogModel("shared", "Shared", "teamorouter", "openai_chat", enabled = true),
        ))
        val shared = requireNotNull(catalog.chatProvider())
        val coreModel = shared.models.single()
        val local = Model(modelId = "local")
        val chat = Conversation.ofId(Uuid.random())
        val connected = Settings(
            providers = listOf(ProviderSetting.OpenAI(models = listOf(local))),
            sharedChatProvider = shared,
            sharedChatDefaultId = coreModel.id,
        )

        assertEquals(coreModel, connected.resolveConversationMetaModel(chat))
        assertEquals(local, connected.copy(fastModelId = local.id).resolveConversationMetaModel(chat))
        assertNull(connected.copy(chatModelId = local.id).resolveConversationMetaModel(chat))
        val pinnedLocal = chat.copy(config = ConversationConfig(chatModelId = local.id))
        assertNull(connected.resolveConversationMetaModel(pinnedLocal))
    }
}
