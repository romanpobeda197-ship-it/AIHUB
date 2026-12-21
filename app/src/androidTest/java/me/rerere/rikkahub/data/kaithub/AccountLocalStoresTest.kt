package me.rerere.rikkahub.data.kaithub

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.model.Conversation
import me.rerere.rikkahub.data.repository.ConversationRepository
import me.rerere.rikkahub.data.repository.MemoryWriteResult
import me.rerere.rikkahub.service.ChatService
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import kotlin.uuid.Uuid

@RunWith(AndroidJUnit4::class)
class AccountLocalStoresTest {
    @Test
    fun keepsAccountDataSeparateWhenReturningToTheFirstAccount() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val server = "https://core.example.com".toHttpUrl()
        val stores = AccountLocalStores(context, server.toString())
        val accountA = UUID.randomUUID().toString()
        val accountB = UUID.randomUUID().toString()
        val path = "/test.md"
        val assistant = "assistant"
        val conversationId = Uuid.random()
        val api = KaitHubAccountApi()
        val sessions = KaitHubSessionRepository(api, object : KaitHubSessionStore {
            override suspend fun read(): KaitHubSession? = null
            override suspend fun write(session: KaitHubSession) = error("Unexpected session write")
            override suspend fun clear() = Unit
        }, stores)

        try {
            assertNull(stores.activeAccess.value)
            stores.activate(server, accountA) {}
            val firstA = checkNotNull(stores.activeAccess.value)
            stores.withChatData(firstA) { data ->
                assertTrue(data.memory.writeFile(assistant, path, "A") is MemoryWriteResult.Success)
            }
            val graphA = stores.chatGraph(firstA, sessions, api)
            graphA.application.koin.get<ConversationRepository>()
                .insertConversation(Conversation.ofId(conversationId).copy(title = "Chat A"))
            val chatA = graphA.application.koin.get<ChatService>()
            assertEquals("Chat A", chatA.getConversation(conversationId)?.title)
            stores.deactivate()
            assertNull(stores.activeAccess.value)

            stores.activate(server, accountB) {}
            val handleB = checkNotNull(stores.activeAccess.value)
            stores.withChatData(handleB) { data ->
                assertNull(data.memory.getFile(assistant, path))
                assertTrue(data.memory.writeFile(assistant, path, "B") is MemoryWriteResult.Success)
            }

            val graphB = stores.chatGraph(handleB, sessions, api)
            val chatB = graphB.application.koin.get<ChatService>()
            assertNull(chatB.getConversation(conversationId))
            graphB.application.koin.get<ConversationRepository>()
                .insertConversation(Conversation.ofId(conversationId).copy(title = "Chat B"))

            stores.activate(server, accountA) {}
            try {
                stores.withChatData(firstA) { fail("Closed account access was reused") }
                fail("Expected stale account access rejection")
            } catch (_: IllegalStateException) {}
            val secondA = checkNotNull(stores.activeAccess.value)
            val secondChatA = stores.chatGraph(secondA, sessions, api).application.koin.get<ChatService>()
            assertNotSame(chatA, secondChatA)
            assertEquals("Chat A", secondChatA.getConversation(conversationId)?.title)
            stores.withChatData(secondA) { data ->
                assertEquals("A", data.memory.getFile(assistant, path)?.content)
            }
        } finally {
            stores.deactivate()
            for (id in listOf(accountA, accountB)) {
                val namespace = AccountStorageNamespace.account(server.toString(), id)
                context.deleteDatabase(namespace.databaseName)
                File(context.filesDir, checkNotNull(namespace.filesDirectoryName)).deleteRecursively()
            }
        }
    }
}
