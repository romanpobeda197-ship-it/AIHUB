package me.rerere.rikkahub.data.kaithub

import me.rerere.ai.provider.ProviderSetting
import me.rerere.rikkahub.data.datastore.Settings
import me.rerere.rikkahub.data.datastore.normalized
import me.rerere.rikkahub.data.datastore.retiredProviderPresets
import me.rerere.rikkahub.data.datastore.withBuiltInDefaults
import me.rerere.search.SearchServiceOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KaitHubProviderCleanupTest {
    @Test
    fun dropsUntouchedPresetsAndKeepsConfiguredProviders() {
        val preset = retiredProviderPresets.values.filterIsInstance<ProviderSetting.OpenAI>()
            .first { it.name == "APIMart" }
        val unused = preset.copy(builtIn = false)
        val keysAndEndpoints = listOf(
            unused.copy(apiKey = "test-key"),
            unused.copy(baseUrl = "https://provider.example/v1"),
        )

        assertTrue(Settings(providers = listOf(unused)).withBuiltInDefaults().providers.none { it.id == preset.id })
        for (configured in keysAndEndpoints) {
            val saved = Settings(providers = listOf(configured)).withBuiltInDefaults().providers
                .filterIsInstance<ProviderSetting.OpenAI>().single { it.id == configured.id }
            assertEquals(configured.apiKey, saved.apiKey)
            assertEquals(configured.baseUrl, saved.baseUrl)
            assertFalse(saved.builtIn)
        }
    }

    @Test
    fun keepsTheSelectedSearchServiceWhenAnOldEntryIsRemoved() {
        val bing = SearchServiceOptions.BingLocalOptions()
        val brave = SearchServiceOptions.BraveOptions()
        val settings = Settings(
            searchServices = listOf(SearchServiceOptions.RikkaHubOptions(), bing, brave),
            searchServiceSelected = 2,
        ).normalized()

        assertEquals(listOf(bing, brave), settings.searchServices)
        assertEquals(1, settings.searchServiceSelected)
    }
}
