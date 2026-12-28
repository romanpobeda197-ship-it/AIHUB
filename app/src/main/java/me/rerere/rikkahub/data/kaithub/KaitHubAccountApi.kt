package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import me.rerere.common.http.await
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.uuid.Uuid

private val telegramAvatarHost = Regex("(?:cdn[0-9]+\\.)?telesco\\.pe")

@Serializable
data class KaitHubProfile(val account: KaitHubAccount, val usage: KaitHubUsage)

@Serializable
data class KaitHubAccount(
    @SerialName("user_id") val userId: String,
    val username: String,
    val role: String,
    val scope: String,
    @SerialName("display_name") val displayName: String? = null,
    @SerialName("avatar_url") private val rawAvatarUrl: String? = null,
) {
    val avatarUrl: String?
        get() = rawAvatarUrl?.takeIf { it.length <= 2048 }?.toHttpUrlOrNull()
            ?.takeIf {
                it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
                    it.host.matches(telegramAvatarHost) &&
                    it.encodedPath.startsWith("/file/") && it.fragment == null
            }?.toString()
}

/** These are daily tool calls, not LLM tokens or a monetary balance. */
@Serializable
data class KaitHubUsage(val used: Long)

class KaitHubHttpException(val status: Int) : IOException("KaitHUB HTTP $status")

@Serializable
internal class KaitHubMcpCredential(
    @SerialName("access_token") val token: String,
    @SerialName("expires_at") val expiresAt: Long,
    val scope: String,
) {
    override fun toString(): String = "KaitHubMcpCredential([redacted])"
}

fun interface KaitHubProfileApi {
    suspend fun profile(session: KaitHubSession): KaitHubProfile
}

internal const val KAIT_HUB_CORE_ORIGIN = "https://aihub.nrtstudio.pro:9443"
internal const val KAIT_HUB_TELEGRAM_RETURN_SCHEME = "pro.nrtstudio.kaithub.auth"
internal const val KAIT_HUB_TELEGRAM_RETURN_URI = "$KAIT_HUB_TELEGRAM_RETURN_SCHEME://telegram/complete"

@Serializable
internal class TelegramLoginAttempt(
    @SerialName("authorization_url") private val rawAuthorizationUrl: String,
    @SerialName("poll_token") internal val pollToken: String,
    @SerialName("expires_at") val expiresAt: Long,
) {
    val authorizationUrl: HttpUrl
        get() = rawAuthorizationUrl.toHttpUrlOrNull()?.takeIf {
            it.isHttps && it.host == "oauth.telegram.org" && it.port == 443 &&
                it.encodedPath == "/auth" && it.username.isEmpty() && it.password.isEmpty() &&
                it.fragment == null
        } ?: throw IOException("Invalid Telegram authorization URL")
}

@Serializable
private class TelegramExchangeRequest(@SerialName("poll_token") val pollToken: String)

@Serializable
internal class TelegramLoginResult(
    private val token: String,
    @SerialName("user_id") val userId: String,
    @SerialName("expires_at") private val expiresAt: Long,
) {
    fun session(): KaitHubSession = try {
        KaitHubSession(KAIT_HUB_CORE_ORIGIN, token, expiresAt)
    } catch (_: IllegalArgumentException) {
        throw IOException("Invalid KaitHUB session response")
    }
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
    private val core = KAIT_HUB_CORE_ORIGIN.toHttpUrl()
    private val mutableCatalogRevision = MutableStateFlow(0L)
    internal val catalogUpdates = mutableCatalogRevision.asStateFlow()
    private val mutableHistoryStatus = MutableStateFlow<KaitHubHistoryStatus?>(null)
    internal val historyStatus = mutableHistoryStatus.asStateFlow()

    internal fun reportHistory(userId: String, phase: KaitHubHistoryPhase) {
        mutableHistoryStatus.value = KaitHubHistoryStatus(userId, phase)
    }

    internal fun clearHistoryStatus(userId: String) {
        mutableHistoryStatus.update { it?.takeUnless { status -> status.userId == userId } }
    }

    internal suspend fun startTelegramLogin(): TelegramLoginAttempt = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(core.newBuilder().addPathSegments("api/v1/auth/telegram/start").build())
            .header("Accept", "application/json")
            .header("X-KaitHUB-Return", "android")
            .post("".toRequestBody())
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw KaitHubHttpException(response.code)
            val attempt = decode<TelegramLoginAttempt>(response)
            if (!attempt.pollToken.matches(Regex("[A-Za-z0-9_-]{32,100}"))) {
                throw IOException("Invalid Telegram login attempt")
            }
            attempt
        }
    }

    internal suspend fun exchangeTelegramLogin(attempt: TelegramLoginAttempt): TelegramLoginResult? =
        withContext(Dispatchers.IO) {
            val body = json.encodeToString(TelegramExchangeRequest(attempt.pollToken))
            val request = Request.Builder()
                .url(core.newBuilder().addPathSegments("api/v1/auth/telegram/exchange").build())
                .header("Accept", "application/json")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(request).execute().use { response ->
                when (response.code) {
                    202 -> null
                    200 -> decode<TelegramLoginResult>(response)
                    else -> throw KaitHubHttpException(response.code)
                }
            }
        }

    override suspend fun profile(session: KaitHubSession): KaitHubProfile = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(session.server.newBuilder().addPathSegments("api/v1/me").build())
            .header("Authorization", "Bearer ${session.token}")
            .header("Accept", "application/json")
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw KaitHubHttpException(response.code)
            val result = decode<KaitHubProfile>(response)
            if (result.account.userId.isBlank() || result.account.scope != "account") {
                throw IOException("Invalid KaitHUB account scope")
            }
            result
        }
    }

    internal suspend fun modelCatalog(
        session: KaitHubSession,
        admin: Boolean = false,
    ): KaitHubModelCatalog = withContext(Dispatchers.IO) {
        require(session.server == core) { "Unexpected KaitHUB server" }
        val path = if (admin) "api/v1/admin/models" else "api/v1/models"
        val request = Request.Builder()
            .url(core.newBuilder().addPathSegments(path).build())
            .header("Authorization", "Bearer ${session.token}")
            .header("Accept", "application/json")
            .build()
        client.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw KaitHubHttpException(response.code)
            decode<KaitHubModelCatalog>(response)
        }
    }

    internal suspend fun historyPage(session: KaitHubSession, after: Long): KaitHubHistoryPage {
        val request = historyRequest(session, queryAfter = after).build()
        return historyCall<KaitHubHistoryPage>(request).also { page ->
            val versions = page.chats.map { it.revision }
            if (page.chats.size > 100 || versions.any { it <= after } ||
                versions.zipWithNext().any { (left, right) -> left >= right } ||
                page.cursor != (versions.lastOrNull() ?: after) || (page.hasMore && versions.isEmpty())
            ) {
                throw IOException("Invalid history cursor")
            }
        }
    }

    internal suspend fun historyRecord(session: KaitHubSession, id: Uuid): KaitHubHistoryRecord {
        val request = historyRequest(session, id).build()
        return historyCall<KaitHubHistoryRecord>(request).also { record ->
            if (record.id != id || record.revision <= 0 ||
                record.conversation?.let { it.id != id || !it.isPortable() } == true
            ) {
                throw IOException("Invalid history record")
            }
        }
    }

    internal suspend fun writeHistory(
        session: KaitHubSession,
        id: Uuid,
        data: KaitHubHistoryWrite,
    ): KaitHubHistoryReceipt {
        val content = historyJson.encodeToString(KaitHubHistoryWrite.serializer(), data).encodeToByteArray()
        if (content.size.toLong() > HISTORY_MAX_BODY_BYTES) throw KaitHubHttpException(413)
        val request = historyRequest(session, id)
            .put(content.toRequestBody("application/json".toMediaType()))
            .build()
        return historyCall<KaitHubHistoryReceipt>(request).also { receipt ->
            if (receipt.id != id || receipt.revision <= 0 || receipt.revision < data.expectedRevision) {
                throw IOException("Invalid history write receipt")
            }
        }
    }

    private fun historyRequest(
        session: KaitHubSession,
        id: Uuid? = null,
        queryAfter: Long? = null,
    ): Request.Builder {
        require(session.server == core) { "Unexpected KaitHUB server" }
        val url = core.newBuilder().addPathSegments("api/v1/chats").apply {
            if (id != null) addPathSegment(id.toString())
            if (queryAfter != null) addQueryParameter("after", queryAfter.toString())
        }.build()
        return Request.Builder().url(url)
            .header("Authorization", "Bearer ${session.token}")
            .header("Accept", "application/json")
    }

    private suspend inline fun <reified T> historyCall(request: Request): T = withContext(Dispatchers.IO) {
        client.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw KaitHubHttpException(response.code)
            decode<T>(response, HISTORY_MAX_BODY_BYTES + 4096L)
        }
    }

    internal suspend fun createWorkDocument(
        session: KaitHubSession,
        chatId: Uuid,
        content: JsonObject,
    ): WorkDocumentResult = workJson<WorkDocumentResult>(
        workRoute(session, "chats/$chatId/documents").post(content.toString().toRequestBody(jsonMime)),
    ).also { checkWorkDocument(chatId, it) }

    internal suspend fun workDocument(session: KaitHubSession, ref: WorkDocumentRef): WorkDocumentResult =
        workJson<WorkDocumentResult>(workRoute(session, "chats/${ref.chatId}/documents/${ref.id}")).also {
            checkWorkDocument(ref.chatId, it)
            if (it.id != ref.id || it.spec == null) throw IOException("Invalid document source")
        }

    internal suspend fun workDocumentVersions(session: KaitHubSession, ref: WorkDocumentRef): List<WorkDocumentResult> {
        val route = "chats/${ref.chatId}/documents/${ref.id}/versions"
        val history = workJson<WorkDocumentHistory>(workRoute(session, route)).versions
        val seen = mutableSetOf<Uuid>()
        history.forEachIndexed { index, version ->
            checkWorkDocument(ref.chatId, version)
            val parent = version.previousId
            val validParent = if (index == 0) parent == null else parent != null && parent in seen
            if (!validParent || !seen.add(version.id)) throw IOException("Invalid document version history")
        }
        if (ref.id !in seen) throw IOException("Missing document version")
        return history
    }

    internal suspend fun downloadWorkDocument(
        session: KaitHubSession,
        ref: WorkDocumentRef,
        expectedMime: String,
    ): ByteArray = downloadWorkFile(
        session, "chats/${ref.chatId}/documents/${ref.id}/file", expectedMime,
    )

    internal suspend fun downloadRhythmResult(session: KaitHubSession, runId: Uuid, format: String): ByteArray =
        downloadWorkFile(session, "rhythm/runs/$runId/export/$format", workDocumentTypes.getValue(format))

    private suspend fun downloadWorkFile(
        session: KaitHubSession,
        route: String,
        expectedMime: String,
    ): ByteArray = withContext(Dispatchers.IO) {
        require(expectedMime in workDocumentTypes.values)
        client.newCall(workRoute(session, route).build()).await().use { response ->
            if (!response.isSuccessful) throw KaitHubHttpException(response.code)
            if (response.header("Content-Type")?.substringBefore(';')?.trim() != expectedMime) {
                throw IOException("Invalid document format")
            }
            val source = response.body?.source() ?: throw IOException("Missing document")
            if (source.request(workExportBytes + 1)) throw IOException("Document too large")
            source.readByteArray()
        }
    }

    internal suspend fun calculateWorkExpression(session: KaitHubSession, content: JsonObject): String =
        workJson<JsonObject>(
            workRoute(session, "work/calculate").post(content.toString().toRequestBody(jsonMime)),
        )["result"]?.jsonPrimitive?.contentOrNull ?: throw IOException("Missing calculation result")

    internal suspend fun checkRhythmAccess(session: KaitHubSession) {
        rhythmJson<JsonObject>(workRoute(session, "rhythm/access"))
    }

    internal suspend fun rhythmBoard(session: KaitHubSession): RhythmBoard =
        rhythmJson(workRoute(session, "rhythm"))

    internal suspend fun planRhythm(session: KaitHubSession, instruction: String, zone: String): RhythmSpec =
        rhythmJson(
            workRoute(session, "rhythm/plan").post(
                json.encodeToString(RhythmInstruction(instruction, zone)).toRequestBody(jsonMime),
            ),
            requester = rhythmPlanner,
        )

    internal suspend fun delegateMoxyTask(
        session: KaitHubSession,
        requestId: Uuid,
        instruction: String,
        zone: String,
    ): JsonObject = rhythmJson(
        workRoute(session, "rhythm/delegate/$requestId").post(
            json.encodeToString(RhythmInstruction(instruction, zone)).toRequestBody(jsonMime),
        ),
        requester = rhythmPlanner,
    )

    internal suspend fun saveRhythm(session: KaitHubSession, id: Uuid, spec: RhythmSpec) {
        rhythmJson<JsonObject>(
            workRoute(session, "rhythm/tasks/$id").put(json.encodeToString(spec).toRequestBody(jsonMime)),
        )
    }

    internal suspend fun rhythmEvents(session: KaitHubSession, after: Long): RhythmEvents {
        val url = core.newBuilder().addPathSegments("api/v1/rhythm/events")
            .addQueryParameter("after", after.toString()).build()
        return rhythmJson(workRoute(session, "rhythm/events").url(url))
    }

    internal suspend fun rhythmImage(session: KaitHubSession, runId: Uuid, index: Int): ByteArray =
        withContext(Dispatchers.IO) {
            require(index in 0..3)
            val request = workRoute(session, "rhythm/runs/$runId/images/$index").build()
            client.newCall(request).await().use { response ->
                if (!response.isSuccessful) throw KaitHubHttpException(response.code)
                val responseBody = response.body ?: throw IOException("Missing Rhythm image")
                if (responseBody.contentType()?.toString() != "image/webp") throw IOException("Invalid Rhythm image")
                val source = responseBody.source()
                if (source.request(2L * 1024 * 1024 + 1)) throw IOException("Rhythm image too large")
                source.readByteArray()
            }
        }

    private val rhythmPlanner by lazy { client.newBuilder()
        .callTimeout(100, TimeUnit.SECONDS)
        .readTimeout(95, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build() }

    private suspend inline fun <reified T> rhythmJson(
        request: Request.Builder,
        requester: OkHttpClient = client,
    ): T = withContext(Dispatchers.IO) {
        requester.newCall(request.build()).await().use { response ->
            if (!response.isSuccessful) throw KaitHubHttpException(response.code)
            decode<T>(response, 1024 * 1024L)
        }
    }

    private val jsonMime = "application/json".toMediaType()

    private fun workRoute(session: KaitHubSession, path: String): Request.Builder {
        require(session.server == core) { "Unexpected KaitHUB server" }
        val url = core.newBuilder().addPathSegments("api/v1/$path").build()
        return Request.Builder().url(url).header("Authorization", "Bearer ${session.token}")
    }

    private suspend inline fun <reified T> workJson(request: Request.Builder): T = withContext(Dispatchers.IO) {
        client.newCall(request.build()).await().use { response ->
            if (!response.isSuccessful) throw KaitHubHttpException(response.code)
            decode<T>(response, workSpecBytes)
        }
    }

    private fun checkWorkDocument(chatId: Uuid, document: WorkDocumentResult) {
        if (document.mime != workDocumentTypes[document.format] || document.asPart(chatId).workDocumentRef() == null) {
            throw IOException("Invalid document details")
        }
    }

    internal suspend fun updateModelCatalog(
        session: KaitHubSession,
        expectedRevision: Long,
        edit: KaitHubModelCatalogEdit,
    ): Unit = withContext(Dispatchers.IO) {
        require(session.server == core) { "Unexpected KaitHUB server" }
        val body = buildJsonObject {
            edit.id?.let { put("id", it) }
            put("expected_revision", expectedRevision)
            when (edit) {
                is KaitHubModelCatalogEdit.Add -> {
                    put("action", "model_upsert")
                    put("name", edit.name)
                    put("protocol", "openai_chat")
                    put("enabled", false)
                }
                is KaitHubModelCatalogEdit.Enabled -> {
                    put("action", "model_enabled")
                    put("enabled", edit.enabled)
                }
                is KaitHubModelCatalogEdit.Default -> put("action", "model_default")
                is KaitHubModelCatalogEdit.Routing -> {
                    put("action", "model_routing")
                    put("routing_role", edit.role)
                    put("supports_tools", edit.supportsTools)
                    put("reasoning_efforts", buildJsonArray {
                        edit.reasoningEfforts.forEach { add(JsonPrimitive(it)) }
                    })
                }
            }
        }
        val request = Request.Builder()
            .url(core.newBuilder().addPathSegments("api/v1/admin/control").build())
            .header("Authorization", "Bearer ${session.token}")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw KaitHubHttpException(response.code)
        }
        mutableCatalogRevision.update { it + 1 }
    }

    internal suspend fun issueMcpCredential(session: KaitHubSession): KaitHubMcpCredential =
        withContext(Dispatchers.IO) {
            require(session.server == core) { "Unexpected KaitHUB server" }
            val request = Request.Builder()
                .url(core.newBuilder().addPathSegments("api/v1/auth/mcp-token").build())
                .header("Authorization", "Bearer ${session.token}")
                .header("Accept", "application/json")
                .post("".toRequestBody())
                .build()
            client.newCall(request).await().use { response ->
                if (!response.isSuccessful) throw KaitHubHttpException(response.code)
                val result = decode<KaitHubMcpCredential>(response)
                val now = System.currentTimeMillis() / 1000
                if (result.scope != "mcp" || !result.token.matches(Regex("mcp_[0-9a-f]{64}")) ||
                    result.expiresAt <= now || result.expiresAt > session.expiresAt
                ) {
                    throw IOException("Invalid KaitHUB MCP credential")
                }
                result
            }
        }

    internal suspend fun revokeSession(session: KaitHubSession) = withContext(Dispatchers.IO) {
        val request = Request.Builder()
            .url(session.server.newBuilder().addPathSegments("api/v1/auth/logout").build())
            .header("Authorization", "Bearer ${session.token}")
            .post("".toRequestBody())
            .build()
        client.newCall(request).execute().use { response ->
            when (response.code) {
                204, 401 -> Unit
                else -> throw KaitHubHttpException(response.code)
            }
        }
    }

    private inline fun <reified T> decode(response: Response, maxBytes: Long = 64 * 1024L): T {
        val source = response.body?.source() ?: throw IOException("Missing KaitHUB response")
        if (source.request(maxBytes + 1)) throw IOException("KaitHUB response too large")
        return try {
            json.decodeFromString<T>(source.readUtf8())
        } catch (_: IllegalArgumentException) {
            throw IOException("Invalid KaitHUB response")
        }
    }
}

/** Account session returned by Core after verified login. */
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
