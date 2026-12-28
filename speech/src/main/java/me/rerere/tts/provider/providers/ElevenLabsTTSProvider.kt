package me.rerere.tts.provider.providers

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import me.rerere.common.http.await
import me.rerere.tts.model.AudioChunk
import me.rerere.tts.model.AudioFormat
import me.rerere.tts.model.TTSRequest
import me.rerere.tts.provider.TTSProvider
import me.rerere.tts.provider.TTSProviderException
import me.rerere.tts.provider.TTSProviderSetting
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

private const val TAG = "ElevenLabsTTSProvider"

class ElevenLabsTTSProvider : TTSProvider<TTSProviderSetting.ElevenLabs> {
    private val httpClient = OkHttpClient.Builder()
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    data class Voice(val id: String, val name: String)

    suspend fun listVoices(setting: TTSProviderSetting.ElevenLabs): List<Voice> =
        withContext(Dispatchers.IO) {
            val voices = mutableListOf<Voice>()
            var pageToken: String? = null
            val seenTokens = mutableSetOf<String>()
            do {
                val url = setting.baseUrl.trimEnd('/').toHttpUrl().newBuilder()
                    .addPathSegments("v2/voices")
                    .addQueryParameter("page_size", "100")
                    .addQueryParameter("include_total_count", "false")
                    .apply { pageToken?.let { addQueryParameter("next_page_token", it) } }
                    .build()
                val request = Request.Builder()
                    .url(url)
                    .header("xi-api-key", setting.apiKey.trim())
                    .build()

                pageToken = httpClient.newCall(request).await().use { response ->
                    if (!response.isSuccessful) {
                        throw TTSProviderException(
                            message = "ElevenLabs voice list request failed",
                            statusCode = response.code,
                        )
                    }
                    val result = JSONObject(response.body.string())
                    val page = result.getJSONArray("voices")
                    for (index in 0 until page.length()) {
                        val voice = page.getJSONObject(index)
                        val id = voice.getString("voice_id")
                        voices += Voice(id, voice.optString("name", id).ifBlank { id })
                    }
                    if (result.optBoolean("has_more") && !result.isNull("next_page_token")) {
                        result.optString("next_page_token").takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                }
            } while (pageToken?.let(seenTokens::add) == true)

            voices.distinctBy { it.id }.sortedBy { it.name.lowercase() }
        }

    override fun generateSpeech(
        context: Context,
        providerSetting: TTSProviderSetting.ElevenLabs,
        request: TTSRequest
    ): Flow<AudioChunk> = flow {
        val requestBody = JSONObject().apply {
            put("text", request.text)
            put("model_id", providerSetting.model)
            put("voice_settings", JSONObject().apply {
                put("stability", providerSetting.stability.toDouble())
                put("similarity_boost", providerSetting.similarityBoost.toDouble())
            })
        }

        Log.i(TAG, "generateSpeech: model=${providerSetting.model}, voiceId=${providerSetting.voiceId}")

        val httpRequest = Request.Builder()
            .url(
                providerSetting.baseUrl.trimEnd('/').toHttpUrl().newBuilder()
                    .addPathSegments("v1/text-to-speech")
                    .addPathSegment(providerSetting.voiceId.trim())
                    .addQueryParameter("output_format", "mp3_44100_128")
                    .build()
            )
            .addHeader("xi-api-key", providerSetting.apiKey.trim())
            .addHeader("Content-Type", "application/json")
            .post(requestBody.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val audioData = httpClient.newCall(httpRequest).await().use { response ->
            if (!response.isSuccessful) {
                throw TTSProviderException(
                    message = "ElevenLabs TTS request failed: ${response.code} ${response.message}",
                    statusCode = response.code,
                )
            }
            response.body.bytes()
        }

        emit(
            AudioChunk(
                data = audioData,
                format = AudioFormat.MP3,
                isLast = true,
                metadata = mapOf(
                    "provider" to "elevenlabs",
                    "model" to providerSetting.model,
                    "voiceId" to providerSetting.voiceId
                )
            )
        )
    }
}
