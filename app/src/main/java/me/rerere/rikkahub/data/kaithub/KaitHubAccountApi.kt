package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

@Serializable
data class KaitHubProfile(val account: KaitHubAccount, val usage: KaitHubUsage)

@Serializable
data class KaitHubAccount(
    @SerialName("user_id") val userId: String,
    val username: String,
    val role: String,
    val scope: String,
)

/** These are daily tool calls, not LLM tokens or a monetary balance. */
@Serializable
data class KaitHubUsage(
    val limit: Long,
    val used: Long,
    val remaining: Long,
    @SerialName("reset_at") val resetAt: Long,
)

class KaitHubHttpException(val status: Int) : IOException("KaitHUB HTTP $status")

fun interface KaitHubProfileApi {
    suspend fun profile(session: KaitHubSession): KaitHubProfile
}

/** Dedicated client: never inherit provider credentials, logging, cookies or redirect behaviour. */
class KaitHubAccountApi internal constructor(private val client: OkHttpClient) : KaitHubProfileApi {
    constructor() : this(
        OkHttpClient.Builder()
            .followRedirects(false)
            .followSslRedirects(false)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    )

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun profile(session: KaitHubSession): KaitHubProfile = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(session.server.newBuilder().addPathSegments("api/v1/me").build())
            .header("Authorization", "Bearer ${session.token}")
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw KaitHubHttpException(response.code)
            val body = response.body ?: throw IOException("Missing KaitHUB profile")
            // Bound even chunked responses. Never include a server response in an exception/log.
            val source = body.source()
            if (source.request(64 * 1024L + 1)) throw IOException("KaitHUB profile too large")
            val result = try {
                json.decodeFromString<KaitHubProfile>(source.readUtf8())
            } catch (_: IllegalArgumentException) {
                throw IOException("Invalid KaitHUB profile")
            }
            if (result.account.userId.isBlank() || result.account.scope != "account") {
                throw IOException("Invalid KaitHUB account scope")
            }
            result
        }
    }
}

/** Constructed only from a future verified login response, never from a phone number. */
class KaitHubSession(serverUrl: String, internal val token: String, val expiresAt: Long) {
    val server: HttpUrl = serverUrl.toHttpUrl().also {
        require(it.isHttps && it.username.isEmpty() && it.password.isEmpty()) { "HTTPS origin required" }
        require(it.encodedPath == "/" && it.query == null && it.fragment == null) { "Server origin required" }
    }

    init {
        require(token.isNotBlank() && token.length <= 512 && token.all { it.code in 33..126 }) {
            "Invalid session token"
        }
        require(expiresAt > 0) { "Session expiry required" }
    }

    override fun toString(): String = "KaitHubSession([redacted])"
}
