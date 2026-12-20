package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class KaitHubAccountApiTest {
    private val session = KaitHubSession("https://core.example.com", "test-token", 200)
    private val body = """{"account":{"user_id":"a","username":"roman","role":"user","scope":"account"},"usage":{"limit":100,"used":2,"remaining":98,"reset_at":86400}}"""

    private fun api(status: Int = 200, text: String = body) = KaitHubAccountApi(
        OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("https://core.example.com/api/v1/me", chain.request().url.toString())
            assertEquals("Bearer test-token", chain.request().header("Authorization"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("Test").body(text.toResponseBody()).build()
        }.build()
    )

    @Test
    fun `profile matches backend archive contract`() = runTest {
        val result = api().profile(session)
        assertEquals("a", result.account.userId)
        assertEquals(98L, result.usage.remaining)
        assertEquals(86400L, result.usage.resetAt)
    }

    @Test
    fun `error body never leaks into exception`() = runTest {
        try {
            api(401, "secret-server-data").profile(session)
            fail("Expected HTTP failure")
        } catch (error: KaitHubHttpException) {
            assertEquals(401, error.status)
            assertFalse(error.toString().contains("secret-server-data"))
        }
    }

    @Test
    fun `malformed oversized and mcp scoped profiles are rejected`() = runTest {
        for (text in listOf("bad-json", "x".repeat(65537), body.replace("\"account\"}", "\"mcp\"}"))) {
            try {
                api(text = text).profile(session)
                fail("Expected invalid profile")
            } catch (_: IOException) {
                // Expected.
            }
        }
    }
}
