package me.rerere.rikkahub.data.kaithub

import me.rerere.ai.ui.UIMessagePart
import me.rerere.rikkahub.ui.components.canvas.canvasSandboxHtml
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.uuid.Uuid

class KaitHubCanvasSandboxTest {
    @Test
    fun fencedHtmlLoadsDirectlyWithPolicyBeforePageCode() {
        val content = """<button onclick="calculate()">НДС & сумма</button>"""
        val fence = "\u0060".repeat(3)
        val envelope = canvasSandboxHtml("${fence}html\n<!DOCTYPE html><html><body>$content</body></html>\n$fence")
        assertTrue(envelope.contains("script-src 'unsafe-inline'"))
        assertTrue(envelope.contains("connect-src 'none'"))
        assertTrue(envelope.contains("frame-src 'none'"))
        assertTrue(envelope.contains("form-action 'none'"))
        assertTrue(envelope.contains(content))
        assertTrue(envelope.indexOf("Content-Security-Policy") in 0 until envelope.indexOf(content))
        assertEquals(1, Regex("<!doctype", RegexOption.IGNORE_CASE).findAll(envelope).count())
        assertFalse(envelope.contains(fence))
        assertFalse(envelope.contains("<iframe"))
    }

    @Test
    fun canvasAcceptsOnlyAnAccountWorkDocumentReference() {
        val ref = WorkDocumentRef(Uuid.random(), Uuid.random())
        val valid = UIMessagePart.Document(ref.url, "Калькулятор.html", workCanvasMime)
        assertEquals(ref, valid.workCanvasRef())
        assertNull(valid.copy(url = "https://example.com/preview.html").workCanvasRef())
        assertNull(valid.copy(fileName = "Калькулятор.pdf").workCanvasRef())
    }
}
