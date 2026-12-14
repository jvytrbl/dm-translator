package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.translate.FreeDailyRequests
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.ProviderResult
import io.github.jvytrbl.dmtranslator.core.translate.RateHeaders
import io.github.jvytrbl.dmtranslator.core.usage.ProviderQuota
import io.github.jvytrbl.dmtranslator.core.usage.QuotaLevel
import io.github.jvytrbl.dmtranslator.core.usage.QuotaTracker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuotaTrackerTest {
    private var now = 1_000_000L
    private val tracker = QuotaTracker { now }
    private fun q(id: ProviderId) = tracker.state.value[id] ?: ProviderQuota()
    private fun ok(rate: RateHeaders? = null) = ProviderResult.Success("x", rate)

    @Test fun `nothing reported is unknown`() {
        assertEquals(QuotaLevel.UNKNOWN, q(ProviderId.GEMINI).level(now))
    }

    @Test fun `Groq headers set the numbers and their reset times`() {
        tracker.record(ProviderId.GROQ, ok(RateHeaders(requestsLeft = 900, requestsLimit = 1000, requestsResetMs = 60_000)), null)
        val g = q(ProviderId.GROQ)
        assertEquals(900L, g.requestsLeft)
        assertEquals(now + 60_000, g.requestsResetAt)
        assertEquals(QuotaLevel.OK, g.level(now))
    }

    @Test fun `under 20 percent left is low`() {
        tracker.record(ProviderId.GROQ, ok(RateHeaders(requestsLeft = 199, requestsLimit = 1000)), null)
        assertEquals(QuotaLevel.LOW, q(ProviderId.GROQ).level(now))
        tracker.record(ProviderId.GROQ, ok(RateHeaders(requestsLeft = 200, requestsLimit = 1000)), null)
        assertEquals(QuotaLevel.OK, q(ProviderId.GROQ).level(now))
    }

    @Test fun `tokens low this minute is low too`() {
        tracker.record(ProviderId.GROQ, ok(RateHeaders(tokensLeft = 100, tokensLimit = 8000, tokensResetMs = 5_000)), null)
        assertEquals(QuotaLevel.LOW, q(ProviderId.GROQ).level(now))
        now += 6_000
        assertEquals(QuotaLevel.UNKNOWN, q(ProviderId.GROQ).level(now))
    }

    @Test fun `no requests left today is limited`() {
        tracker.record(ProviderId.GROQ, ok(RateHeaders(requestsLeft = 0, requestsLimit = 1000, requestsResetMs = 60_000)), null)
        assertEquals(QuotaLevel.LIMITED, q(ProviderId.GROQ).level(now))
    }

    @Test fun `a cooldown is limited until it ends, and a success clears it`() {
        tracker.record(ProviderId.GEMINI, ProviderResult.Failure(ProviderError.RATE_LIMITED, 429), 120_000)
        val g = q(ProviderId.GEMINI)
        assertEquals(QuotaLevel.LIMITED, g.level(now))
        assertEquals(now, g.lastLimitedAt)
        assertEquals(QuotaLevel.UNKNOWN, g.level(now + 120_001))
        tracker.record(ProviderId.GEMINI, ok(), null)
        assertNull(q(ProviderId.GEMINI).coolingUntil)
    }

    @Test fun `OpenRouter key count resets at UTC midnight and counts down per request that reached it`() {
        now = 3 * 86_400_000L + 1000
        tracker.setFreeDaily(ProviderId.OPENROUTER, FreeDailyRequests(limit = 50, remaining = 11))
        assertEquals(4 * 86_400_000L, q(ProviderId.OPENROUTER).requestsResetAt)
        tracker.record(ProviderId.OPENROUTER, ok(), null)
        tracker.record(ProviderId.OPENROUTER, ProviderResult.Failure(ProviderError.SERVER, 502), null)
        tracker.record(ProviderId.OPENROUTER, ProviderResult.Failure(ProviderError.TIMEOUT), null)
        assertEquals(9L, q(ProviderId.OPENROUTER).requestsLeft)
        assertEquals(QuotaLevel.LOW, q(ProviderId.OPENROUTER).level(now))
    }

    @Test fun `the countdown never goes below zero`() {
        tracker.setFreeDaily(ProviderId.OPENROUTER, FreeDailyRequests(limit = 50, remaining = 0))
        tracker.record(ProviderId.OPENROUTER, ok(), null)
        assertEquals(0L, q(ProviderId.OPENROUTER).requestsLeft)
    }

    @Test fun `clearing requests drops the free count and stops counting down`() {
        tracker.setFreeDaily(ProviderId.OPENROUTER, FreeDailyRequests(limit = 1000, remaining = 900))
        tracker.clearRequests(ProviderId.OPENROUTER)
        tracker.record(ProviderId.OPENROUTER, ok(), null)
        assertNull(q(ProviderId.OPENROUTER).requestsLeft)
        assertNull(q(ProviderId.OPENROUTER).requestsLimit)
        assertEquals(false, q(ProviderId.OPENROUTER).countedLocally)
    }

    @Test fun `durations in Groq's format are read`() {
        assertEquals(179_560L, RateHeaders.durationMs("2m59.56s"))
        assertEquals(7_660L, RateHeaders.durationMs("7.66s"))
        assertEquals(3_720_000L, RateHeaders.durationMs("1h2m"))
        assertEquals(450L, RateHeaders.durationMs("450ms"))
        assertEquals(12_000L, RateHeaders.durationMs("12"))
        assertNull(RateHeaders.durationMs("soon"))
        assertNull(RateHeaders.durationMs("5x"))
        assertNull(RateHeaders.durationMs(""))
    }
}
