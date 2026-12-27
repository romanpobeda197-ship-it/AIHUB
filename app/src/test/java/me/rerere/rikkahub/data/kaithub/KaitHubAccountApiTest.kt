package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.test.runTest
import me.rerere.rikkahub.data.datastore.DisplaySetting
import me.rerere.rikkahub.data.model.Avatar
import me.rerere.rikkahub.ui.context.withKaitHubProfile
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import java.io.IOException

class KaitHubAccountApiTest {
    private val session = KaitHubSession("https://core.example.com", "test-token", 200)
    private val accountJson = """{"user_id":"a","username":"roman","role":"user","scope":"account"}"""
    private val body = """{"account":$accountJson,"usage":{"limit":0,"used":2,"remaining":0,"reset_at":0}}"""

    private fun api(status: Int = 200, text: String = body) = KaitHubAccountApi(
        OkHttpClient.Builder().addInterceptor { chain ->
            assertEquals("https://core.example.com/api/v1/me", chain.request().url.toString())
            assertEquals("Bearer test-token", chain.request().header("Authorization"))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                .code(status).message("Test").body(text.toResponseBody()).build()
        }.build()
    )

    @Test
    fun `profile reads tool usage from Core without daily quotas`() = runTest {
        val result = api().profile(session)
        assertEquals("a", result.account.userId)
        assertEquals(2L, result.usage.used)
    }

    @Test
    fun `profile reads tool usage from older Core with daily quotas`() = runTest {
        val legacy = """{"account":$accountJson,"usage":{"limit":100,"used":5,"remaining":95,"reset_at":86400}}"""
        assertEquals(5L, api(text = legacy).profile(session).usage.used)
    }

    @Test
    fun `Telegram profile fills only unset display preferences`() = runTest {
        val picture = "https://cdn4.telesco.pe/file/photo.jpg"
        val response = body.replace("\"scope\":\"account\"", """
            "scope":"account","display_name":"Test Name","avatar_url":"$picture"
        """.trimIndent())
        val account = api(text = response).profile(session).account
        val profileDisplay = DisplaySetting().withKaitHubProfile(account)
        assertEquals("Test Name", profileDisplay.userNickname)
        assertEquals(Avatar.Image(picture), profileDisplay.userAvatar)

        val manual = DisplaySetting(userNickname = "Manual name", userAvatar = Avatar.Emoji("🙂"))
        assertEquals(manual, manual.withKaitHubProfile(account))

        val unexpected = api(text = response.replace(picture, "https://other.example/file/photo"))
            .profile(session).account
        assertEquals(Avatar.Dummy, DisplaySetting().withKaitHubProfile(unexpected).userAvatar)
    }

    @Test
    fun `Telegram start and exchange use Core contract`() = runTest {
        val pollToken = "p".repeat(43)
        var exchangeCount = 0
        val api = KaitHubAccountApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(KAIT_HUB_CORE_ORIGIN, request.url.toString().substringBefore("/api/"))
            assertEquals("POST", request.method)
            assertNull(request.header("Authorization"))
            val (code, response) = when (request.url.encodedPath) {
                "/api/v1/auth/telegram/start" -> {
                    assertEquals("android", request.header("X-KaitHUB-Return"))
                    200 to """{"authorization_url":"https://oauth.telegram.org/auth?state=sample","poll_token":"$pollToken","expires_at":300}"""
                }
                "/api/v1/auth/telegram/exchange" -> {
                    val buffer = Buffer()
                    checkNotNull(request.body).writeTo(buffer)
                    assertEquals("""{"poll_token":"$pollToken"}""", buffer.readUtf8())
                    if (exchangeCount++ == 0) 202 to """{"status":"pending"}"""
                    else 200 to """{"token":"test-token","user_id":"a","expires_at":500}"""
                }
                else -> error("Unexpected URL")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(code).message("Test").body(response.toResponseBody()).build()
        }.build())

        val attempt = api.startTelegramLogin()
        assertEquals("oauth.telegram.org", attempt.authorizationUrl.host)
        assertNull(api.exchangeTelegramLogin(attempt))
        val login = checkNotNull(api.exchangeTelegramLogin(attempt))
        assertEquals("a", login.userId)
        assertEquals("test-token", login.session().token)
    }

    @Test
    fun `Telegram launch rejects a different browser origin`() {
        val attempt = TelegramLoginAttempt("https://oauth.telegram.org.example.com/auth", "p".repeat(43), 300)
        try {
            attempt.authorizationUrl
            fail("Expected invalid browser URL")
        } catch (_: IOException) {
            // Expected.
        }
    }

    @Test
    fun `Core MCP token is scoped and expires with its parent`() = runTest {
        val now = System.currentTimeMillis() / 1000
        val parent = KaitHubSession(KAIT_HUB_CORE_ORIGIN, "parent-test-token", now + 300)
        val child = "mcp_" + "a".repeat(64)
        val api = KaitHubAccountApi(OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("$KAIT_HUB_CORE_ORIGIN/api/v1/auth/mcp-token", request.url.toString())
            assertEquals("POST", request.method)
            assertEquals("Bearer parent-test-token", request.header("Authorization"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(200).message("Test")
                .body("""{"access_token":"$child","expires_at":${now + 60},"scope":"mcp"}""".toResponseBody())
                .build()
        }.build())
        val issued = api.issueMcpCredential(parent)
        assertEquals(child, issued.token)
        assertEquals(now + 60, issued.expiresAt)
        assertFalse(issued.toString().contains(child))
        try {
            api.issueMcpCredential(KaitHubSession(KAIT_HUB_CORE_ORIGIN, "parent-test-token", now + 30))
            fail("Expected credential expiry rejection")
        } catch (_: IOException) {
            // A delegated token must not outlive its parent.
        }
    }

    @Test
    fun `logout accepts revocation or an already invalid session`() = runTest {
        for (status in listOf(204, 401, 404)) {
            val api = KaitHubAccountApi(OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                assertEquals("https://core.example.com/api/v1/auth/logout", request.url.toString())
                assertEquals("POST", request.method)
                assertEquals("Bearer test-token", request.header("Authorization"))
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                    .code(status).message("Test").body("".toResponseBody()).build()
            }.build())

            if (status == 404) {
                try {
                    api.revokeSession(session)
                    fail("Missing logout route must not count as revocation")
                } catch (error: KaitHubHttpException) {
                    assertEquals(404, error.status)
                }
            } else {
                api.revokeSession(session)
            }
        }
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

    @Test
    fun `model management carries the observed revision and surfaces conflicts`() = runTest {
        val adminSession = KaitHubSession(KAIT_HUB_CORE_ORIGIN, "test-admin-session", Long.MAX_VALUE)
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("Bearer test-admin-session", request.header("Authorization"))
            val body: String
            val status: Int
            when (request.method) {
                "GET" -> {
                    assertEquals("/api/v1/admin/models", request.url.encodedPath)
                    body = """{"revision":7,"default_id":null,"models":[]}"""
                    status = 200
                }
                "POST" -> {
                    assertEquals("/api/v1/admin/control", request.url.encodedPath)
                    val requestBody = Buffer().also { request.body?.writeTo(it) }.readUtf8()
                    assertEquals(
                        """{"id":"test-model","expected_revision":7,"action":"model_upsert","name":"Test","protocol":"openai_chat","enabled":false}""",
                        requestBody,
                    )
                    body = """{"error":"Catalog changed"}"""
                    status = 409
                }
                else -> error("Unexpected request method")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
                .code(status).message("Test").body(body.toResponseBody()).build()
        }.build()
        val accountApi = KaitHubAccountApi(client)
        val revision = accountApi.modelCatalog(adminSession, admin = true).revision
        assertEquals(7L, revision)
        try {
            accountApi.updateModelCatalog(adminSession, revision, KaitHubModelCatalogEdit.Add("test-model", "Test"))
            fail("Expected revision conflict")
        } catch (error: KaitHubHttpException) {
            assertEquals(409, error.status)
        }
        assertEquals(0L, accountApi.catalogUpdates.value)
    }
}
