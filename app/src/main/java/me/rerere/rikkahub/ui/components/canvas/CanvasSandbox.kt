package me.rerere.rikkahub.ui.components.canvas

private const val canvasCsp = "default-src 'none'; script-src 'unsafe-inline'; " +
    "style-src 'unsafe-inline'; img-src data: blob:; font-src data:; " +
    "connect-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'"

private val htmlCodeBlock = Regex(
    """^\s*\x60{3}(?:html)?[ \t]*\r?\n([\s\S]*?)\r?\n\x60{3}\s*$""",
    RegexOption.IGNORE_CASE,
)
private val htmlDoctype = Regex("""^<!doctype\s+html\s*>""", RegexOption.IGNORE_CASE)

internal fun canvasSandboxHtml(source: String): String {
    val clean = source.removePrefix("\uFEFF").trim()
    val html = (htmlCodeBlock.matchEntire(clean)?.groupValues?.get(1) ?: clean).trimStart()
    val content = html.replaceFirst(htmlDoctype, "")
    // Load this directly as a data: document. Its opaque origin has no app origin or storage.
    return "<!doctype html><meta charset=\"utf-8\">" +
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
        "<meta http-equiv=\"Content-Security-Policy\" content=\"$canvasCsp\">" + content
}
