package me.rerere.rikkahub.ui.components.canvas

private const val canvasCsp = "default-src 'none'; script-src 'unsafe-inline'; " +
    "style-src 'unsafe-inline'; img-src data: blob:; font-src data:; " +
    "connect-src 'none'; frame-src 'none'; form-action 'none'; base-uri 'none'"

internal fun canvasSandboxHtml(source: String): String {
    val document = "<!doctype html><meta charset=\"utf-8\">" +
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
        "<meta http-equiv=\"Content-Security-Policy\" content=\"$canvasCsp\">" + source
    val escaped = buildString(document.length) {
        for (char in document) {
            when (char) {
                '&' -> append("&amp;")
                '"' -> append("&quot;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                else -> append(char)
            }
        }
    }
    return """
        <!doctype html>
        <meta name="viewport" content="width=device-width, initial-scale=1">
        <style>html,body,iframe{border:0;margin:0;width:100%;height:100%;display:block} body{background:white}</style>
        <iframe title="Canvas" sandbox="allow-scripts" referrerpolicy="no-referrer" srcdoc="$escaped"></iframe>
    """.trimIndent()
}
