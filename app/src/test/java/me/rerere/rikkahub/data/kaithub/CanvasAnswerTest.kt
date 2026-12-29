package me.rerere.rikkahub.data.kaithub

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CanvasAnswerTest {
    private val page = """<!DOCTYPE html><html lang="ru"><head><title>Тренажёр</title></head><body>2 + 2</body></html>"""

    @Test
    fun acceptsRawHtmlAndHtmlInMarkdown() {
        assertEquals(CanvasAnswer(page, false), parseCanvasAnswer(page))
        assertEquals(CanvasAnswer(page, false), parseCanvasAnswer("Вот страница.\n\n```HTML\n$page\n```\n"))
        assertEquals(CanvasAnswer(page, false), parseCanvasAnswer("~~~html\r\n$page\r\n~~~"))
    }

    @Test
    fun acceptsCompleteHtmlEvenIfTheMarkdownFenceWasCutOff() {
        assertEquals(CanvasAnswer(page, false), parseCanvasAnswer("``` html5\n$page"))
    }

    @Test
    fun keepsRevisionsAsDefaultAndRecognizesExplicitNewCanvas() {
        assertFalse(requireNotNull(parseCanvasAnswer("```html\n$page\n```")).startsNewCanvas)
        assertTrue(requireNotNull(parseCanvasAnswer("NEW_CANVAS\n\n```html\n$page\n```")).startsNewCanvas)
    }

    @Test
    fun skipsFragmentsAndTruncatedReplies() {
        assertNull(parseCanvasAnswer("```html\n<button>Test</button>\n```"))
        val truncated = "```html\n<!DOCTYPE html><html><body>2 + 2"
        assertNull(parseCanvasAnswer(truncated))
        assertTrue(looksLikeCanvasHtml(truncated))
        assertFalse(looksLikeCanvasHtml("Нажмите правильный ответ."))
    }

    @Test
    fun rejoinsSeveralChunksInTheMiddleOfCodeAndKeepsNewVersionIntent() = runBlocking {
        val prefix = "<html><body><script>const fixed = 3; " + " ".repeat(85) + "let x = Date.no"
        val first = requireNotNull(canvasDraft("NEW_CANVAS\n```html\n$prefix"))
        val chunks = listOf("w(); console.lo", "g(x)</script></body></html>")
        val finished = continueCanvasDraft(first, 4096) { tail, overlap, attempt ->
            assertTrue(tail.endsWith(overlap))
            "```html\n" + overlap + chunks[attempt - 1] + "\n```"
        }
        assertEquals(first.copy(html = prefix + chunks.joinToString("")), finished)
        assertEquals(finished.html, parseCanvasAnswer(finished.html)?.html)
        assertTrue(finished.startsNewCanvas)
    }

    @Test
    fun retainsLastVerifiedDraftOnMismatchTimeoutOrSizeLimit() = runBlocking {
        val draft = CanvasAnswer("<html><script>let n = Date.no", false)
        val extended = continueCanvasDraft(draft, 4096) { _, anchor, attempt ->
            if (attempt == 1) anchor + "w();" else null
        }
        assertEquals(draft.html + "w();", extended.html)
        assertEquals(draft, continueCanvasDraft(draft, 4096) { _, _, _ -> "<html>unrelated</html>" })
        assertEquals(draft, continueCanvasDraft(draft, 12) { _, _, _ -> error("Oversized draft") })
        assertNull(parseCanvasAnswer(extended.html))
    }

    @Test
    fun extractsTitleWithoutInvalidFileCharacters() {
        assertEquals("Тренажёр", canvasFileTitle(page))
        assertEquals("Math   exercises", canvasFileTitle("<title>../Math / exercises?</title>"))
        assertEquals("Canvas", canvasFileTitle("<title>...</title>"))
    }
}
