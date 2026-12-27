package me.rerere.rikkahub.data.kaithub

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class KaitHubModelRateLimitTest {
    @Test
    fun parsesAccountUsageAndReset() {
        val rateLimit = KaitHubModelRateLimit.fromBody(
            """{"error":{"code":"account_daily_limit","used":20,"limit":20,"reset_at":1800000000}}""",
        )
        assertEquals("account_daily_limit", rateLimit.source)
        assertEquals(20, rateLimit.used)
        assertEquals(20, rateLimit.limit)
        assertEquals(1800000000L, rateLimit.resetAt)
    }

    @Test
    fun identifiesOldCoreAndProviderResponses() {
        val core = KaitHubModelRateLimit.fromBody(
            """{"error":{"message":"Daily shared chat limit reached"}}""",
        )
        val provider = KaitHubModelRateLimit.fromBody(
            """{"error":{"message":"Provider is temporarily limiting requests","retry_after":45}}""",
        )
        assertEquals("core_daily_limit", core.source)
        assertEquals("provider_rate_limit", provider.source)
        assertEquals(45, provider.retryAfter)
        assertNull(KaitHubModelRateLimit.fromBody("Rate limited").source)
    }
}
