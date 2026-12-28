package me.rerere.rikkahub.data.kaithub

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
    fun extractsTitleWithoutInvalidFileCharacters() {
        assertEquals("Тренажёр", canvasFileTitle(page))
        assertEquals("Math   exercises", canvasFileTitle("<title>../Math / exercises?</title>"))
        assertEquals("Canvas", canvasFileTitle("<title>...</title>"))
    }
}
