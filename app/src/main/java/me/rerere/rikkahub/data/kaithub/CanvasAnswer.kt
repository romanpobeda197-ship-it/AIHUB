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

internal fun canvasFileTitle(html: String): String =
    htmlTitle.find(html)?.groupValues?.get(1).orEmpty()
        .replace(invalidNameCharacters, " ")
        .trim()
        .trimStart('.')
        .trim()
        .take(48)
        .trimEnd()
        .ifBlank { "Canvas" }
