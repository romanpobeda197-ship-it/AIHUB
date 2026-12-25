package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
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
internal val modelIdPattern = Regex("[A-Za-z0-9][A-Za-z0-9._/-]{0,95}")

internal fun ProviderSetting.isKaitHubSharedProvider() = id == sharedProviderId

@Serializable
internal data class KaitHubModelCatalog(
    @SerialName("default_id") val defaultId: String?,
    val models: List<KaitHubCatalogModel>,
    val revision: Long = 0,
) {
    fun chatProvider(): ProviderSetting.OpenAI? {
        val supported = models.asSequence()
            .filter { it.enabled && it.provider == "teamorouter" && it.protocol == "openai_chat" }
            .filter { modelIdPattern.matches(it.id) && it.name.isNotBlank() && it.name.length <= 80 }
            .distinctBy { it.id }
            .take(100)
            .map { entry ->
                val uuid = UUID.nameUUIDFromBytes("KaitHUB shared chat:${entry.id}".toByteArray(Charsets.UTF_8))
                Model(
                    modelId = entry.id,
                    displayName = entry.name,
                    id = Uuid.parse(uuid.toString()),
                    abilities = listOf(ModelAbility.TOOL),
                    contextLength = 8_192,
                )
            }
            .toList()
        if (supported.isEmpty()) return null
        return ProviderSetting.OpenAI(
            id = sharedProviderId,
            name = "KaitHUB Core",
            models = supported,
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
)

internal sealed interface KaitHubModelCatalogEdit {
    val id: String

    data class Add(override val id: String, val name: String) : KaitHubModelCatalogEdit
    data class Enabled(override val id: String, val enabled: Boolean) : KaitHubModelCatalogEdit
    data class Default(override val id: String) : KaitHubModelCatalogEdit
}

/** Only the dedicated client has access to the bearer token for shared chat. */
internal class KaitHubSharedChat(
    private val api: KaitHubAccountApi,
    private val session: KaitHubSession,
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
            chain.proceed(
                request.newBuilder()
                    .header("Authorization", "Bearer ${session.token}")
                    .build()
            )
        }
        .build()
    private val provider = OpenAIProvider(network)

    fun providerFor(setting: ProviderSetting.OpenAI): OpenAIProvider? =
        provider.takeIf { setting.isKaitHubSharedProvider() }

    suspend fun refresh(settings: SettingsStore) {
        try {
            val catalog = api.modelCatalog(session)
            val provider = catalog.chatProvider()
            val default = provider?.models?.firstOrNull { it.modelId == catalog.defaultId }
                ?: provider?.models?.firstOrNull()
            if (!closed.get()) settings.setSharedChatProvider(provider, default?.id)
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
