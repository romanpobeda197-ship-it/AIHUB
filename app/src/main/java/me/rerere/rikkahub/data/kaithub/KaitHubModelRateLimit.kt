package me.rerere.rikkahub.data.kaithub

import android.content.Context
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.rerere.rikkahub.R
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Serializable
private data class ModelErrorEnvelope(val error: KaitHubModelRateLimit)

@Serializable
internal data class KaitHubModelRateLimit(
    val message: String = "",
    val code: String? = null,
    val used: Int? = null,
    val limit: Int? = null,
    @SerialName("reset_at") val resetAt: Long? = null,
    @SerialName("retry_after") val retryAfter: Int? = null,
) {
    val source: String? get() = code ?: when (message) {
        "Daily shared chat limit reached" -> "core_daily_limit"
        "Provider is temporarily limiting requests" -> "provider_rate_limit"
        else -> null
    }

    fun displayMessage(context: Context): String = buildString {
        val headline = when (source) {
            "account_daily_limit" -> R.string.kaithub_rate_account
            "global_daily_limit" -> R.string.kaithub_rate_global
            "core_daily_limit" -> R.string.kaithub_rate_core
            "provider_rate_limit" -> R.string.kaithub_rate_provider
            else -> R.string.kaithub_rate_unknown
        }
        append(context.getString(headline))
        if (used != null && used >= 0 && limit != null && limit > 0) {
            append("\n")
            append(context.getString(R.string.kaithub_rate_used, used, limit))
        }
        val reset = resetAt?.takeIf { it in 1..4_102_444_800L }
        if (reset != null) {
            val clock = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                .format(Instant.ofEpochSecond(reset).atZone(ZoneId.systemDefault()))
            append("\n")
            append(context.getString(R.string.kaithub_rate_reset, clock))
        } else if (retryAfter != null && retryAfter > 0) {
            append("\n")
            append(context.getString(R.string.kaithub_rate_retry, retryAfter))
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        fun fromBody(body: String): KaitHubModelRateLimit =
            runCatching { json.decodeFromString<ModelErrorEnvelope>(body).error }
                .getOrElse { KaitHubModelRateLimit() }
    }
}
