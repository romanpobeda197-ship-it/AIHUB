package me.rerere.rikkahub.data.ai.tools

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.rerere.ai.core.MessageRole
import me.rerere.ai.core.Tool
import me.rerere.ai.ui.UIMessage
import me.rerere.ai.ui.UIMessagePart

private const val SEARCHES_PER_TURN = 3
private const val PAGE_READS_PER_TURN = 2
private const val OLD_SEARCH_RESULTS = 2
private const val OMITTED_WEB_RESULT = "Earlier web output omitted from model context."

/** Counts actual lookups, including calls batched into one model response. */
internal class ChatWebResearch(
    existingTools: List<UIMessagePart.Tool>,
    private val isAiBrief: Boolean,
) {
    private val executed = existingTools.filter {
        it.isExecuted && it.toolName.isWebLookup() && !it.output.isLookupNotice()
    }
    private var searches = executed.count { it.toolName == CHAT_WEB_SEARCH }
    private var pages = executed.count { it.toolName == CHAT_WEB_SCRAPE }
    private var briefReady = isAiBrief && executed.any { it.searchPayload()?.hasEnoughRssArticles() == true }
    private val seen = executed.mapTo(mutableSetOf()) { it.toolName to it.inputAsJson() }

    fun excludedTools(): Set<String> = buildSet {
        if (briefReady || searches >= SEARCHES_PER_TURN) add(CHAT_WEB_SEARCH)
        if (pages >= PAGE_READS_PER_TURN) add(CHAT_WEB_SCRAPE)
    }

    fun wrap(tool: Tool): Tool {
        if (!tool.name.isWebLookup()) return tool
        return tool.copy(execute = { input ->
            when {
                tool.name in excludedTools() -> webNotice("Research complete. Use the collected sources to finish the request.")
                !seen.add(tool.name to input) -> webNotice("Duplicate lookup. Use the earlier result.")
                else -> {
                    if (tool.name == CHAT_WEB_SEARCH) searches++ else pages++
                    tool.execute(input).also { result ->
                        if (isAiBrief && tool.name == CHAT_WEB_SEARCH) {
                            briefReady = result.webPayload()?.hasEnoughRssArticles() == true
                        }
                    }
                }
            }
        })
    }
}

/**
 * Keep tool-call/result pairs intact for the provider. Only the copy sent to the
 * model is compacted; the chat still displays the original trace and sources.
 */
internal fun List<UIMessage>.compactWebResearchHistory(): List<UIMessage> {
    val lastUser = indexOfLast { it.role == MessageRole.USER }
    var earlierSearches = 0
    var currentSearches = 0
    var currentPages = 0
    return asReversed().mapIndexed { offset, message ->
        val latestTurn = lastIndex - offset > lastUser
        val parts = message.parts.asReversed().map { part ->
            if (part !is UIMessagePart.Tool || !part.isExecuted || !part.toolName.isWebLookup()) return@map part
            val output = when {
                part.output.isLookupNotice() -> part.output
                part.toolName == CHAT_WEB_SEARCH && latestTurn && currentSearches++ < SEARCHES_PER_TURN ->
                    part.output.compactSearch(current = true)
                part.toolName == CHAT_WEB_SEARCH && !latestTurn && earlierSearches++ < OLD_SEARCH_RESULTS ->
                    part.output.compactSearch(current = false)
                part.toolName == CHAT_WEB_SCRAPE && latestTurn && currentPages++ < PAGE_READS_PER_TURN ->
                    part.output.compactPage()
                else -> listOf(UIMessagePart.Text(OMITTED_WEB_RESULT))
            }
            part.copy(output = output)
        }.asReversed()
        if (parts == message.parts) message else message.copy(parts = parts)
    }.asReversed()
}

private fun String.isWebLookup() = this == CHAT_WEB_SEARCH || this == CHAT_WEB_SCRAPE

private fun webNotice(message: String): List<UIMessagePart> =
    listOf(UIMessagePart.Text(buildJsonObject { put("notice", message) }.toString()))

private fun List<UIMessagePart>.isLookupNotice() =
    (firstOrNull() as? UIMessagePart.Text)?.text?.startsWith("{\"notice\":") == true

private fun List<UIMessagePart>.webPayload(): JsonObject? =
    (firstOrNull() as? UIMessagePart.Text)?.let { part ->
        runCatching { Json.parseToJsonElement(part.text) as? JsonObject }.getOrNull()
    }

private fun JsonObject.hasEnoughRssArticles() =
    stringValue("provider")?.startsWith("RSS ·") == true && (get("items") as? JsonArray).orEmpty().size >= 3

private fun List<UIMessagePart>.compactSearch(current: Boolean): List<UIMessagePart> {
    val payload = webPayload()
        ?: return listOf(UIMessagePart.Text((firstOrNull() as? UIMessagePart.Text)?.text.orEmpty().take(400)))
    val result = buildJsonObject {
        for (key in listOf("provider", "retrievedAt", "error", "notice", "answer")) {
            payload.stringValue(key)?.let { put(key, it.take(300)) }
        }
        val items = (payload["items"] as? JsonArray).orEmpty()
        put("items", buildJsonArray {
            for (row in items.take(if (current) 5 else 3).filterIsInstance<JsonObject>()) {
                val url = row.stringValue("url")?.takeIf { it.length <= 1_000 } ?: continue
                add(buildJsonObject {
                    put("url", url)
                    for (key in listOf("id", "title", "publishedDate")) {
                        row.stringValue(key)?.let { put(key, it.take(180)) }
                    }
                    if (current) row.stringValue("text")?.let { put("text", it.take(400)) }
                })
            }
        })
    }
    return listOf(UIMessagePart.Text(result.toString()))
}

private fun List<UIMessagePart>.compactPage(): List<UIMessagePart> {
    val page = (webPayload()?.get("urls") as? JsonArray)?.firstOrNull() as? JsonObject
    val excerpt = page?.stringValue("content")?.take(2_000)
        ?: (firstOrNull() as? UIMessagePart.Text)?.text.orEmpty().take(400)
    val result = buildJsonObject {
        page?.stringValue("url")?.takeIf { it.length <= 1_000 }?.let { put("url", it) }
        put("excerpt", excerpt)
    }
    return listOf(UIMessagePart.Text(result.toString()))
}
