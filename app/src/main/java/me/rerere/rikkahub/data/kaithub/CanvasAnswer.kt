package me.rerere.rikkahub.data.kaithub

private val htmlDocument = Regex(
    """(?:<!doctype\s+html\s*>\s*)?<html(?=\s|>)[^>]*>.*</html\s*>""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
)
private val htmlFence = Regex(
    """^[ \t]{0,3}(`{3,}|~{3,})[ \t]*(?:html5?|htm)?[ \t]*\r?\n(.*?)(?:\r?\n[ \t]{0,3}\1[ \t]*(?=\r?$)|\z)""",
    setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE, RegexOption.DOT_MATCHES_ALL),
)
private val htmlStart = Regex("""^\s*(?:<!doctype\s+html\b|<html\b|`{3,}html\b|~{3,}html\b)""", RegexOption.IGNORE_CASE)
private val htmlTitle = Regex("""<title(?:\s[^>]*)?>([^<]*)</title\s*>""", RegexOption.IGNORE_CASE)
private val invalidNameCharacters = Regex("""[<>:"/\\|?*\p{Cntrl}]""")

internal data class CanvasAnswer(val html: String, val startsNewCanvas: Boolean)

internal fun parseCanvasAnswer(text: String): CanvasAnswer? {
    val startsNewCanvas = text.trimStart().lineSequence().firstOrNull()?.trim() == "NEW_CANVAS"
    val body = if (startsNewCanvas) text.trimStart().substringAfter('\n', "").trim() else text.trim()
    val html = htmlFence.findAll(body)
        .map { it.groupValues[2].trim() }
        .firstOrNull(htmlDocument::matches)
        ?: body.takeIf(htmlDocument::matches)
        ?: return null
    return CanvasAnswer(html, startsNewCanvas)
}

internal fun looksLikeCanvasHtml(text: String): Boolean =
    text.lineSequence().any(htmlStart::containsMatchIn)

private val documentOpening = Regex(
    """^[ \t]*(?:<!doctype\s+html\b|<html(?=\s|>))""",
    setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE),
)
private val continuationFence = Regex("""^\s*(?:`{3,}|~{3,})[a-zA-Z0-9]*[ \t]*\r?\n""")
private val closingFence = Regex("""\r?\n[ \t]*(?:`{3,}|~{3,})[ \t]*\s*\z""")

internal fun canvasDraft(text: String): CanvasAnswer? {
    val opening = documentOpening.find(text) ?: return null
    val html = text.substring(opening.range.first).replace(closingFence, "")
    val separate = text.trimStart().lineSequence().firstOrNull()?.trim() == "NEW_CANVAS"
    return CanvasAnswer(html, separate)
}

/** The repeated suffix anchors even a cut in the middle of a JavaScript token.
 * An unanchored reply could silently corrupt the page, so keep the last verified draft.
 */
internal suspend fun continueCanvasDraft(
    initial: CanvasAnswer,
    maxBytes: Int,
    requestChunk: suspend (tail: String, anchor: String, attempt: Int) -> String?,
): CanvasAnswer {
    var draft = initial
    repeat(4) { index ->
        if (draft.html.encodeToByteArray().size >= maxBytes) return draft
        val tail = draft.html.takeLast(6000)
        val anchor = tail.takeLast(80).trimStart()
        if (anchor.isBlank()) return draft
        val response = requestChunk(tail, anchor, index + 1) ?: return draft
        val code = response.replaceFirst(continuationFence, "").replace(closingFence, "").trimStart()
        val suffix = when {
            code.startsWith(draft.html) -> code.removePrefix(draft.html)
            code.startsWith(anchor) -> code.removePrefix(anchor)
            else -> return draft
        }
        if (suffix.isBlank()) return draft
        draft = draft.copy(html = draft.html + suffix)
        if (parseCanvasAnswer(draft.html) != null) return draft
    }
    return draft
}

internal fun canvasFileTitle(html: String): String =
    htmlTitle.find(html)?.groupValues?.get(1).orEmpty()
        .replace(invalidNameCharacters, " ")
        .trim()
        .trimStart('.')
        .trim()
        .take(48)
        .trimEnd()
        .ifBlank { "Canvas" }
