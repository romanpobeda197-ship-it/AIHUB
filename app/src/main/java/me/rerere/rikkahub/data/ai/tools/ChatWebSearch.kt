package me.rerere.rikkahub.data.ai.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.search.SearchResult
import me.rerere.search.SearchServiceOptions
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.io.IOException
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.uuid.Uuid

internal const val CHAT_WEB_SEARCH = "search_web"
internal const val CHAT_WEB_SCRAPE = "scrape_web"
private const val AI_NEWS_QUERY = "последние новости в сфере ИИ"

private val explicitSearch = Regex(
    """^(?:(?:пожалуйста|please)[,\s]+)?(?:(?:поищи|найди|проверь|посмотри)\s+(?:в\s+)?(?:интернете|интернет|сети|вебе|онлайн)|погугли|загугли|search\s+(?:the\s+)?(?:web|internet)|look\s+(?:up|online))[\s:,.—-]+""",
    RegexOption.IGNORE_CASE,
)
private val newsRequest = Regex(
    """^(?:(?:пожалуйста)[,\s]+)?(?:найди|поищи|покажи)\s+(?=(?:(?:свежие|последние|актуальные)\s+)?новости(?:\s|$))""",
    RegexOption.IGNORE_CASE,
)
private val aiNews = Regex(
    """^(?:(?:самые\s+)?(?:свежие|последние|актуальные)\s+)?новости\s+(?:в\s+сфере\s+|об?\s+|про\s+|из\s+мира\s+|по\s+теме\s+)?(?:ии|ai|искусственн(?:ый|ого|ом)\s+интеллект(?:а|е)?)\s*[.!?]?$|^(?:(?:latest|recent|fresh)\s+)?(?:ai news|news (?:about|on) ai)\s*[.!?]?$""",
    RegexOption.IGNORE_CASE,
)
private val latestAiDigest = Regex(
    """^(?:пожалуйста,?\s+)?(?:подготовь|собери|сделай|дай|покажи)\s+(?:мне\s+)?(?:\S+\s+){0,6}(?:новостей|новости)\s+(?:в\s+сфере\s+|про\s+|об?\s+)?(?:ИИ|AI|искусственного интеллекта)\s+(?:за\s+(?:последние\s+)?(?:24\s+часа|сутки)|за\s+сегодня|сегодня)(?=[.!?,;]|$)""",
    RegexOption.IGNORE_CASE,
)
private val backgroundRequest = Regex(
    """(?:ежедневно|каждый\s+день|каждое\s+утро|по\s+расписанию|в\s+фоне)""",
    RegexOption.IGNORE_CASE,
)

internal fun explicitChatSearchQuery(text: String): String? {
    val input = text.trim()
    if (aiNews.matches(input)) return input.take(400)
    val prefix = explicitSearch.find(input) ?: newsRequest.find(input) ?: return null
    return input.substring(prefix.range.last + 1).trim().take(400).ifBlank { null }
}

internal fun List<UIMessage>.initialWebSearchQuery(includeAiDigest: Boolean = false): String? {
    val message = lastOrNull()?.takeIf { it.role == MessageRole.USER && !it.isSynthetic } ?: return null
    val text = message.parts.filterIsInstance<UIMessagePart.Text>().joinToString(" ") { it.text }.trim()
    return if (includeAiDigest && latestAiDigest.containsMatchIn(text) && !backgroundRequest.containsMatchIn(text)) AI_NEWS_QUERY
        else explicitChatSearchQuery(text)
}

internal val Settings.chatSearchOptions: SearchServiceOptions
    get() = searchServices.getOrElse(searchServiceSelected) { SearchServiceOptions.DEFAULT }

internal fun Settings.initialWebSearchTool(query: String) = UIMessagePart.Tool(
    toolCallId = "call_${Uuid.random().toString().replace("-", "")}",
    toolName = CHAT_WEB_SEARCH,
    input = buildJsonObject { put("query", query) }.toString(),
    metadata = buildJsonObject { put("searchProvider", chatSearchProvider(query)) },
)

internal fun Settings.chatSearchProvider(query: String): String =
    if (useAiNewsFeeds(query)) "RSS · TechCrunch, Ars Technica, The Verge, Habr" else chatSearchOptions.displayName

internal fun Settings.useAiNewsFeeds(query: String): Boolean =
    chatSearchOptions is SearchServiceOptions.BingLocalOptions && aiNews.matches(query.trim())

private val feeds = listOf(
    "https://techcrunch.com/category/artificial-intelligence/feed/",
    "https://arstechnica.com/ai/feed/",
    "https://www.theverge.com/rss/ai-artificial-intelligence/index.xml",
    "https://habr.com/ru/rss/hubs/artificial_intelligence/articles/?fl=ru",
)

/** Fresh, dated public feed entries for a broad AI-industry news request. */
internal suspend fun searchAiNewsFeeds(resultSize: Int): SearchResult = coroutineScope {
    val now = Instant.now()
    val cutoff = now.minus(24, ChronoUnit.HOURS)
    val posts = feeds.map { feed ->
        async {
            try {
                runInterruptible(Dispatchers.IO) {
                    val xml = Jsoup.connect(feed)
                        .timeout(4_500)
                        .maxBodySize(1_048_576)
                        .ignoreContentType(true)
                        .followRedirects(false)
                        .parser(Parser.xmlParser())
                        .get()
                    xml.select("channel > item, feed > entry").mapNotNull { item ->
                        val published = item.selectFirst("pubDate, published")?.text()?.let { date ->
                            runCatching { Instant.parse(date) }.getOrNull()
                                ?: runCatching { ZonedDateTime.parse(date, DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }.getOrNull()
                        } ?: return@mapNotNull null
                        if (published < cutoff || published > now) return@mapNotNull null
                        val link = item.selectFirst("link[rel=alternate], link:not([rel])") ?: return@mapNotNull null
                        val url = link.attr("href").ifBlank { link.text() }.toHttpUrlOrNull()
                            ?.takeIf { it.username.isEmpty() && it.password.isEmpty() } ?: return@mapNotNull null
                        val title = item.selectFirst("title")?.text()?.trim()?.takeIf(String::isNotEmpty)
                            ?: return@mapNotNull null
                        val snippet = Jsoup.parse(item.selectFirst("description, summary")?.text().orEmpty()).text()
                        published to SearchResult.SearchResultItem(
                            title = title.take(200),
                            url = url.toString(),
                            text = snippet.take(600),
                            publishedDate = published.toString(),
                        )
                    }.take(8)
                }
            } catch (_: IOException) {
                emptyList()
            }
        }
    }.awaitAll().flatten().sortedByDescending { it.first }.map { it.second }
    SearchResult(items = posts.distinctBy { it.url }.take(resultSize.coerceIn(1, 10)))
}

internal fun UIMessagePart.Tool.searchPayload(): JsonObject? =
    (output.firstOrNull() as? UIMessagePart.Text)?.let {
        runCatching { Json.parseToJsonElement(it.text) as? JsonObject }.getOrNull()
    }

internal fun JsonObject.stringValue(key: String) = this[key]?.let { value ->
    (value as? JsonPrimitive)?.contentOrNull
}
