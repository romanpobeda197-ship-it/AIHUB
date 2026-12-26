package me.rerere.rikkahub.data.kaithub

import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.coreAutoMemoryConsent
import me.rerere.rikkahub.data.datastore.normalized
import me.rerere.rikkahub.data.datastore.withCoreAutoMemory
import me.rerere.rikkahub.data.model.Assistant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CoreAutoMemorySettingsTest {
    @Test
    fun `account choice enables Core memory even with local memory off`() {
        val assistant = Assistant(enableMemory = false)
        val initial = Settings(assistants = listOf(assistant))
        assertNull(initial.coreAutoMemoryConsent(assistant))
        val enabled = initial.withCoreAutoMemory(enabled = true, now = 123L).normalized()
        assertEquals(123L, enabled.coreAutoMemoryConsent(assistant))
        assertEquals(123L, enabled.withCoreAutoMemory(enabled = true, now = 456L).coreAutoMemoryConsent(assistant))
        assertNull(enabled.withCoreAutoMemory(enabled = false, now = 456L).coreAutoMemoryConsent(assistant))
    }

    @Test
    fun `an existing assistant choice does not implicitly opt in other assistants`() {
        val legacy = Assistant(enableMemory = true)
        val other = Assistant(enableMemory = false)
        val initial = Settings(
            assistants = listOf(legacy, other),
            coreAutoMemorySince = mapOf(legacy.id.toString() to 123L),
        ).normalized()
        assertEquals(123L, initial.coreAutoMemoryConsent(legacy))
        assertNull(initial.coreAutoMemoryConsent(other))

        val enabled = initial.withCoreAutoMemory(enabled = true, now = 456L)
        assertEquals(456L, enabled.coreAutoMemoryConsent(legacy))
        assertEquals(456L, enabled.coreAutoMemoryConsent(other))
        assertNull(initial.withCoreAutoMemory(enabled = false, now = 456L).coreAutoMemoryConsent(legacy))
    }
}
