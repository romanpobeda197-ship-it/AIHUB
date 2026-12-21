package me.rerere.rikkahub.data.kaithub

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.rerere.rikkahub.data.repository.MemoryWriteResult
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID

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

        try {
            assertNull(stores.activeAccess.value)
            stores.activate(server, accountA) {}
            val firstA = checkNotNull(stores.activeAccess.value)
            stores.withChatData(firstA) { data ->
                assertTrue(data.memory.writeFile(assistant, path, "A") is MemoryWriteResult.Success)
            }
            stores.deactivate()
            assertNull(stores.activeAccess.value)

            stores.activate(server, accountB) {}
            val handleB = checkNotNull(stores.activeAccess.value)
            stores.withChatData(handleB) { data ->
                assertNull(data.memory.getFile(assistant, path))
                assertTrue(data.memory.writeFile(assistant, path, "B") is MemoryWriteResult.Success)
            }

            stores.activate(server, accountA) {}
            try {
                stores.withChatData(firstA) { fail("Closed account access was reused") }
                fail("Expected stale account access rejection")
            } catch (_: IllegalStateException) {}
            val secondA = checkNotNull(stores.activeAccess.value)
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
