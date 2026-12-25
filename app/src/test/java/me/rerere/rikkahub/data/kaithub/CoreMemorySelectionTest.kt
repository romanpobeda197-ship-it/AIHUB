package me.rerere.rikkahub.data.kaithub

import me.rerere.rikkahub.data.ai.coreMemorySnippet
import me.rerere.rikkahub.data.ai.selectCoreMemoryFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoreMemorySelectionTest {
    @Test
    fun `automatic memory accepts only supported quotes and filters likely secrets`() {
        val fact = "В проекте Atlas мы выбрали Kotlin."
        val response = """["$fact","$fact","В проекте Atlas мы выбрали Python.","Мой пароль очень секретный."]"""
        assertEquals(
            listOf(fact),
            selectCoreMemoryFacts(response, listOf(fact, "Мой пароль очень секретный.")),
        )
        assertNull(coreMemorySnippet("Мой API key: test_credential"))
        assertNull(coreMemorySnippet("Моя почта test@example.com"))
        assertEquals(emptyList<String>(), selectCoreMemoryFacts("[]", listOf(fact)))
    }
}
