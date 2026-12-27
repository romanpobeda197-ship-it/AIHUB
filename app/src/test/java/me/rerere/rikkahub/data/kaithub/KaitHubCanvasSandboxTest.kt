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
    fun pageCodeIsQuotedInsideAnIsolatedInlineFrame() {
        val content = """<button onclick="calculate()">НДС & сумма</button>"""
        val envelope = canvasSandboxHtml(content)
        assertTrue(envelope.contains("sandbox=\"allow-scripts\""))
        assertTrue(envelope.contains("connect-src 'none'"))
        assertTrue(envelope.contains("form-action 'none'"))
        assertTrue(envelope.contains("&lt;button onclick=&quot;calculate()&quot;&gt;НДС &amp; сумма"))
        assertFalse(envelope.contains("allow-same-origin"))
        assertFalse(envelope.contains(content))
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
