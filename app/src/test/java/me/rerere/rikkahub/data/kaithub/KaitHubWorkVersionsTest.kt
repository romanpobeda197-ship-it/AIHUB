package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.ui.UIMessagePart
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.uuid.Uuid

class KaitHubWorkVersionsTest {
    private val first = WorkDocumentResult(Uuid.random(), "Plan.txt", "txt", "text/plain")
    private val second = first.copy(id = Uuid.random(), previousId = first.id)
    private val alternative = first.copy(id = Uuid.random(), previousId = first.id)

    @Test
    fun previousVersionFollowsTheParentOfTheOpenBranch() {
        val history = listOf(first, second, alternative)
        assertEquals(first, history.selectWorkVersion(alternative.id, "previous"))
        assertEquals(second, history.selectWorkVersion(alternative.id, "2"))
        assertEquals(alternative, history.selectWorkVersion(first.id, "latest"))
        assertNull(history.selectWorkVersion(first.id, "previous"))
        assertNull(history.selectWorkVersion(first.id, "0"))
        assertNull(history.selectWorkVersion(Uuid.random(), "first"))
    }

    @Test
    fun agentOpensSavedVersionWithOnlyAnAuthenticatedGet() = runTest {
        val chatId = Uuid.random()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("GET", request.method)
            assertEquals("/api/v1/chats/$chatId/documents/${second.id}/versions", request.url.encodedPath)
            assertEquals("Bearer test-token", request.header("Authorization"))
            val body = """
                {"versions":[
                    {"id":"${first.id}","name":"Plan.txt","format":"txt","mime":"text/plain"},
                    {"id":"${second.id}","name":"Plan.txt","format":"txt","mime":"text/plain","previous_id":"${first.id}"}
                ]}
            """.trimIndent()
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val files = KaitHubWorkFiles(
            KaitHubAccountApi(client),
            KaitHubSession(KAIT_HUB_CORE_ORIGIN, "test-token", 200),
        )
        val tools = files.tools(chatId, canvasAvailable = true, versionsAvailable = true)
        val open = tools.single { it.name == "open_work_document_version" }
        val parts = open.execute(buildJsonObject {
            put("id", second.id.toString())
            put("version", "first")
        })
        assertEquals(first.asPart(chatId), parts.filterIsInstance<UIMessagePart.Document>().single())
    }
}
