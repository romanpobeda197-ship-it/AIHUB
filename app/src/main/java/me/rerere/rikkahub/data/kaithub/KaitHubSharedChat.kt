package me.rerere.rikkahub.data.kaithub

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import me.rerere.ai.core.ReasoningLevel
import me.rerere.ai.provider.Model
import me.rerere.ai.provider.ModelAbility
import me.rerere.ai.provider.ProviderSetting
import me.rerere.ai.provider.providers.openai.OpenAIProvider
import me.rerere.rikkahub.data.datastore.SettingsStore
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.uuid.Uuid

private val sharedProviderId = Uuid.parse("163b86c7-0572-4c49-ba50-aeb04bb6759f")
private const val chatBaseUrl = "$KAIT_HUB_CORE_ORIGIN/api/v1/models"
private val chatEndpoint = "$chatBaseUrl/chat/completions".toHttpUrl()
internal const val KAIT_HUB_AUTO_MODEL = "kaithub:auto"
internal val modelIdPattern = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,95}")

internal fun ProviderSetting.isKaitHubSharedProvider() = id == sharedProviderId

private fun sharedModelId(modelId: String): Uuid = Uuid.parse(
    UUID.nameUUIDFromBytes("KaitHUB shared chat:$modelId".toByteArray(Charsets.UTF_8)).toString()
)

internal fun Model.effectiveReasoningLevel(level: ReasoningLevel): ReasoningLevel =
    if (reasoningLevels?.contains(level) == false) ReasoningLevel.AUTO else level

@Serializable
internal data class KaitHubModelCatalog(
    @SerialName("default_id") val defaultId: String?,
    val models: List<KaitHubCatalogModel>,
    val revision: Long = 0,
    val routing: Boolean = false,
    @SerialName("work_documents") val workDocuments: Boolean = false,
    @SerialName("work_canvas") val workCanvas: Boolean = false,
    @SerialName("daily_limits") val dailyLimits: KaitHubModelLimits? = null,
    @SerialName("daily_limit_caps") val dailyLimitCaps: KaitHubModelLimits? = null,
) {
    fun chatProvider(): ProviderSetting.OpenAI? {
        val supported = models.asSequence()
            .filter { it.enabled && it.provider == "teamorouter" && it.protocol == "openai_chat" }
            .filter { modelIdPattern.matches(it.id) && it.name.isNotBlank() && it.name.length <= 80 }
            .distinctBy { it.id }
            .take(100)
            .map { entry ->
                val levels = ReasoningLevel.entries.filter { it.effort in entry.reasoningEfforts }
                Model(
                    modelId = entry.id,
                    displayName = entry.name,
                    id = sharedModelId(entry.id),
                    abilities = buildList {
                        if (entry.supportsTools) add(ModelAbility.TOOL)
                        if (levels.isNotEmpty()) add(ModelAbility.REASONING)
                    },
                    reasoningLevels = levels,
                    contextLength = 8_192,
                )
            }
            .toList()
        if (supported.isEmpty()) return null
        val backupId = models.firstOrNull { it.enabled && it.routingRole == "fallback" }?.id
        val routable = supported.filterNot { it.modelId == backupId }
        val levels = ReasoningLevel.entries.filter { level -> routable.any { level in it.reasoningLevels.orEmpty() } }
        val auto = Model(
            modelId = KAIT_HUB_AUTO_MODEL,
            displayName = "Авто",
            id = sharedModelId(KAIT_HUB_AUTO_MODEL),
            abilities = routable.flatMap { it.abilities }.distinct(),
            contextLength = 8_192,
            reasoningLevels = levels,
        )
        return ProviderSetting.OpenAI(
            id = sharedProviderId,
            name = "KaitHUB Core",
            models = if (routing && routable.isNotEmpty()) listOf(auto) + supported else supported,
            baseUrl = chatBaseUrl,
            includeHistoryReasoning = false,
        )
    }
}

@Serializable
internal data class KaitHubCatalogModel(
    val id: String,
    val name: String,
    val provider: String,
    val protocol: String,
    val enabled: Boolean,
    @SerialName("routing_role") val routingRole: String = "standard",
    @SerialName("supports_tools") val supportsTools: Boolean = true,
    @SerialName("reasoning_efforts") val reasoningEfforts: List<String> = emptyList(),
)

@Serializable
internal data class KaitHubModelLimits(
    val account: Int,
    @SerialName("global") val total: Int,
)

internal sealed interface KaitHubModelCatalogEdit {
    val id: String? get() = null

    data class Limits(val account: Int, val total: Int) : KaitHubModelCatalogEdit
    data class Add(override val id: String, val name: String) : KaitHubModelCatalogEdit
    data class Enabled(override val id: String, val enabled: Boolean) : KaitHubModelCatalogEdit
    data class Default(override val id: String) : KaitHubModelCatalogEdit
    data class Routing(
        override val id: String,
        val role: String,
        val supportsTools: Boolean,
        val reasoningEfforts: List<String>,
    ) : KaitHubModelCatalogEdit
}

/** Only the dedicated client has access to the bearer token for shared chat. */
internal class KaitHubSharedChat(
    private val api: KaitHubAccountApi,
    private val session: KaitHubSession,
    context: Context,
) {
    private val closed = AtomicBoolean()
    private val network = OkHttpClient.Builder()
        .callTimeout(100, TimeUnit.SECONDS)
        .readTimeout(95, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .addInterceptor { chain ->
            val request = chain.request()
            if (closed.get() || session.expiresAt <= System.currentTimeMillis() / 1000) {
                throw IOException("KaitHUB account session has ended")
            }
            if (session.server != KAIT_HUB_CORE_ORIGIN.toHttpUrl() ||
                request.method != "POST" || request.url != chatEndpoint
            ) {
                throw IOException("Invalid KaitHUB shared chat endpoint")
            }
            val response = chain.proceed(
                request.newBuilder()
                    .header("Authorization", "Bearer ${session.token}")
                    .build()
            )
            if (response.code == 429) {
                val limit = response.use {
                    KaitHubModelRateLimit.fromBody(it.peekBody(4096).string())
                }
                throw IOException(limit.displayMessage(context))
            }
            response
        }
        .build()
    private val provider = OpenAIProvider(network)

    fun providerFor(setting: ProviderSetting.OpenAI): OpenAIProvider? =
        provider.takeIf { setting.isKaitHubSharedProvider() }

    suspend fun refresh(settings: SettingsStore) {
        try {
            val catalog = api.modelCatalog(session)
            val provider = catalog.chatProvider()
            val auto = provider?.models?.firstOrNull { it.modelId == KAIT_HUB_AUTO_MODEL }
            val default = provider?.models?.firstOrNull { it.modelId == catalog.defaultId }
                ?: provider?.models?.firstOrNull { it.modelId != KAIT_HUB_AUTO_MODEL }
            val economy = catalog.models.firstOrNull { it.enabled && it.routingRole == "economy" }
            val fast = provider?.models?.firstOrNull { it.modelId == economy?.id } ?: default
            if (!closed.get()) {
                settings.setSharedChatProvider(
                    provider, (auto ?: default)?.id, fast?.id, catalog.workDocuments, catalog.workCanvas,
                )
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: KaitHubHttpException) {
            if (!closed.get() && error.status in listOf(401, 403, 404)) {
                settings.setSharedChatProvider(null, null)
            }
        } catch (_: IOException) {
            // Keep the last catalog for this session during a transient outage.
        }
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        network.dispatcher.cancelAll()
        network.connectionPool.evictAll()
        network.dispatcher.executorService.shutdown()
    }
}
