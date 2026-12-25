package me.rerere.rikkahub.data.kaithub

import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.sse.SSE
import io.ktor.serialization.kotlinx.json.json
import io.modelcontextprotocol.kotlin.sdk.client.Client
import io.modelcontextprotocol.kotlin.sdk.client.StreamableHttpClientTransport
import io.modelcontextprotocol.kotlin.sdk.shared.RequestOptions
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequest
import io.modelcontextprotocol.kotlin.sdk.types.CallToolRequestParams
import io.modelcontextprotocol.kotlin.sdk.types.Implementation
import io.modelcontextprotocol.kotlin.sdk.types.TextContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.InputSchema
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessagePart
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration.Companion.seconds

/**
 * This client belongs to one verified session. Its delegated credential is only
 * used for the fixed Core MCP endpoint and never stored in editable settings.
 */
class KaitHubCoreMemory internal constructor(
    private val api: KaitHubAccountApi,
    private val session: KaitHubSession,
) {
    private val mutex = Mutex()
    private val autoSaveMutex = Mutex()
    private val closed = AtomicBoolean()
    private val network = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()
    private val http = HttpClient(OkHttp) {
        followRedirects = false
        engine { preconfigured = network }
        install(ContentNegotiation) { json() }
        install(SSE)
    }

    internal fun tools(): List<Tool> = listOf(
        Tool(
            name = "kaithub_memory_search",
            description = "Search this signed-in account's server-side KaitHUB Core memory. Use for explicit server, Core, or cross-device memory requests; local memory_read is a different store.",
            systemPrompt = { _, _ ->
                """
                KaitHUB has separate local Markdown memory and server-side Core memory.
                If the user explicitly asks to save, search, or recall server/Core/cross-device memory,
                use kaithub_memory_save or kaithub_memory_search, never substitute local memory_* tools.
                Only report a server memory result after the Core tool succeeds. If it fails, say so.
                """.trimIndent()
            },
            parameters = { inputSchema("query") },
            execute = { call("memory_search", it.jsonObject) },
        ),
        Tool(
            name = "kaithub_memory_save",
            description = "Save a note in this signed-in account's server-side KaitHUB Core memory when explicitly asked for server, Core, or cross-device memory. Local memory_write is a different store.",
            parameters = { inputSchema("content") },
            needsApproval = { true },
            execute = { call("memory_save", it.jsonObject) },
        ),
    )

    internal suspend fun saveAutomaticFact(fact: String, allowed: () -> Boolean) = autoSaveMutex.withLock {
        if (!allowed()) return@withLock
        val search = call("memory_search", buildJsonObject { put("query", fact) }).jsonResult()
        val records = search["records"] as? JsonArray
            ?: throw IOException("Core memory search failed")
        if (records.any { record ->
                ((record as? JsonObject)?.get("content") as? JsonPrimitive)?.contentOrNull == fact
            } || !allowed()
        ) return@withLock
        val saved = call("memory_save", buildJsonObject {
            put("content", fact)
            put("category", "automatic")
        }).jsonResult()
        if ((saved["status"] as? JsonPrimitive)?.contentOrNull != "saved") {
            throw IOException("Core automatic memory save failed")
        }
    }

    private fun List<UIMessagePart>.jsonResult(): JsonObject {
        val text = filterIsInstance<UIMessagePart.Text>().joinToString("\n") { it.text }
        return try {
            Json.parseToJsonElement(text) as? JsonObject ?: throw IOException("Invalid Core memory result")
        } catch (_: IllegalArgumentException) {
            throw IOException("Invalid Core memory result")
        }
    }

    private fun inputSchema(field: String) = InputSchema.Obj(
        properties = buildJsonObject { put(field, buildJsonObject { put("type", "string") }) },
        required = listOf(field),
    )

    private suspend fun call(name: String, args: JsonObject): List<UIMessagePart> = try {
        withTimeoutOrNull(35_000) {
            mutex.withLock {
                if (closed.get()) return@withLock message("The KaitHUB account was closed.")
                val credential = api.issueMcpCredential(session)
                if (closed.get()) return@withLock message("The KaitHUB account was closed.")
                val transport = StreamableHttpClientTransport(
                    url = "$KAIT_HUB_CORE_ORIGIN/mcp",
                    client = http,
                    requestBuilder = { headers.set("Authorization", "Bearer ${credential.token}") },
                )
                val client = Client(clientInfo = Implementation(name = "KaitHUB", version = "0.4.0"))
                try {
                    client.connect(transport)
                    val result = client.callTool(
                        request = CallToolRequest(params = CallToolRequestParams(name = name, arguments = args)),
                        options = RequestOptions(timeout = 20.seconds),
                    )
                    val text = result.content.filterIsInstance<TextContent>().joinToString("\n") { it.text }
                    message(text.ifBlank { "Core returned no memory result." })
                } finally {
                    withContext(NonCancellable) {
                        withTimeoutOrNull(2_000) { runCatching { client.close() } }
                    }
                }
            }
        } ?: message("KaitHUB Core memory timed out. Check before repeating a save.")
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: KaitHubHttpException) {
        message(when (error.status) {
            401, 403 -> "KaitHUB could not authorize personal memory. Verify the account session."
            404 -> "KaitHUB Core needs the account memory update."
            else -> "KaitHUB Core memory is unavailable (HTTP ${error.status})."
        })
    } catch (_: Exception) {
        message("KaitHUB Core memory is unavailable. Check before repeating a save.")
    }

    private fun message(text: String): List<UIMessagePart> = listOf(UIMessagePart.Text(text))

    internal fun close() {
        if (!closed.compareAndSet(false, true)) return
        network.dispatcher.cancelAll()
        http.close()
        network.connectionPool.evictAll()
        network.dispatcher.executorService.shutdown()
    }
}
