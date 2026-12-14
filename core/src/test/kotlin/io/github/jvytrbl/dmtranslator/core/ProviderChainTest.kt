package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import io.github.jvytrbl.dmtranslator.core.translate.ChainResult
import io.github.jvytrbl.dmtranslator.core.translate.LlmRequest
import io.github.jvytrbl.dmtranslator.core.translate.ProviderChain
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.RequestGate
import io.github.jvytrbl.dmtranslator.core.translate.ResponseKind
import kotlinx.coroutines.delay
import io.github.jvytrbl.dmtranslator.core.translate.QuotaSink
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderChainTest {
    private val cfg = RequestConfig()
    private val req = LlmRequest("s", "u", ResponseKind.INCOMING)

    private class Env(scope: TestScope, cfg: RequestConfig, withFallback: Boolean) {
        val now: () -> Long = { scope.testScheduler.currentTime }
        val gate = RequestGate(cfg.minIntervalMs, now) { delay(it) }
        val gemini = FakeProvider(ProviderId.GEMINI, now)
        val groq = FakeProvider(ProviderId.GROQ, now)
        val chain = ProviderChain(gemini, if (withFallback) groq else null, gate, cfg, now = now, sleep = { delay(it) })
    }

    @Test fun `when every provider fails, each one's own error is kept in order`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.NOT_FOUND, 404)
        e.groq.fail(ProviderError.AUTH, 401)
        val r = e.chain.complete(req) as ChainResult.Failure
        assertEquals(listOf(ProviderId.GEMINI, ProviderId.GROQ), r.tried)
        assertEquals(listOf(ProviderError.NOT_FOUND, ProviderError.AUTH), r.errors)
        assertEquals(ProviderError.AUTH, r.error)
    }

    @Test fun `a failure only the user can fix is skipped for a while, then asked again`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.NOT_FOUND, 404)
        e.groq.succeed("a").succeed("b")
        assertEquals(ProviderId.GROQ, (e.chain.complete(req) as ChainResult.Success).provider)
        assertEquals(ProviderId.GROQ, (e.chain.complete(req) as ChainResult.Success).provider)
        assertEquals(1, e.gemini.requests.size) // skipped the second time
        advanceTimeBy(cfg.brokenSkipMs + 1)
        e.gemini.succeed("d")
        assertEquals(ProviderId.GEMINI, (e.chain.complete(req) as ChainResult.Success).provider)
        assertEquals(2, e.gemini.requests.size)
    }

    @Test fun `a skipped provider still shows its own reason when everything fails`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.NO_CREDIT, 402)
        repeat(4) { e.groq.fail(ProviderError.SERVER, 500) }
        e.chain.complete(req)
        val r = e.chain.complete(req) as ChainResult.Failure
        assertEquals(1, e.gemini.requests.size)
        assertEquals(listOf(ProviderError.NO_CREDIT, ProviderError.SERVER), r.errors)
    }

    @Test fun `a server error is not remembered as broken`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.SERVER, 500).succeed("ok")
        e.groq.succeed("a")
        e.chain.complete(req)
        assertEquals(ProviderId.GEMINI, (e.chain.complete(req) as ChainResult.Success).provider)
    }

    @Test fun `clearing remembered failures asks the provider again at once`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.AUTH, 401).succeed("ok")
        e.groq.succeed("a")
        e.chain.complete(req)
        e.gate.clearBroken()
        assertEquals(ProviderId.GEMINI, (e.chain.complete(req) as ChainResult.Success).provider)
    }

    @Test fun `primary success uses one call`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.succeed("ok")
        val r = e.chain.complete(req) as ChainResult.Success
        assertEquals(ProviderId.GEMINI, r.provider)
        assertEquals(0, e.groq.requests.size)
    }

    @Test fun `429 from Gemini falls back to Groq when configured`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 30_000)
        e.groq.succeed("ok")
        assertEquals(ProviderId.GROQ, (e.chain.complete(req) as ChainResult.Success).provider)
        assertEquals(1, e.gemini.requests.size)
    }

    @Test fun `5xx from Gemini falls back to Groq when configured`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.SERVER, 503)
        e.groq.succeed("ok")
        assertEquals(ProviderId.GROQ, (e.chain.complete(req) as ChainResult.Success).provider)
    }

    @Test fun `429 without fallback honours a short Retry-After then retries once`() = runTest {
        val e = Env(this, cfg, withFallback = false)
        e.gemini.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 3_000).succeed("ok")
        assertTrue(e.chain.complete(req) is ChainResult.Success)
        assertTrue(e.gemini.callTimes[1] - e.gemini.callTimes[0] >= 3_000)
    }

    @Test fun `429 without fallback and a long Retry-After fails fast`() = runTest {
        val e = Env(this, cfg, withFallback = false)
        e.gemini.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 60_000)
        val r = e.chain.complete(req) as ChainResult.Failure
        assertEquals(ProviderError.RATE_LIMITED, r.error)
        assertEquals(1, e.gemini.requests.size)
        assertEquals(0L, testScheduler.currentTime)
    }

    @Test fun `5xx without fallback retries once with backoff`() = runTest {
        val e = Env(this, cfg, withFallback = false)
        e.gemini.fail(ProviderError.SERVER, 500).succeed("ok")
        assertTrue(e.chain.complete(req) is ChainResult.Success)
        assertTrue(e.gemini.callTimes[1] - e.gemini.callTimes[0] >= cfg.retryBackoffMs)
    }

    @Test fun `timeout moves straight on to the next provider without a retry`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.TIMEOUT)
        e.groq.succeed("ok")
        assertEquals(ProviderId.GROQ, (e.chain.complete(req) as ChainResult.Success).provider)
        assertEquals(1, e.gemini.requests.size)
    }

    @Test fun `timeout on the last provider is retried once, then fails`() = runTest {
        val e = Env(this, cfg, withFallback = false)
        e.gemini.fail(ProviderError.TIMEOUT).fail(ProviderError.TIMEOUT)
        assertEquals(ProviderError.TIMEOUT, (e.chain.complete(req) as ChainResult.Failure).error)
        assertEquals(2, e.gemini.requests.size)
    }

    @Test fun `auth error is not retried but moves on to the next provider`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.AUTH, 401)
        e.groq.succeed("ok")
        assertEquals(ProviderId.GROQ, (e.chain.complete(req) as ChainResult.Success).provider)
        assertEquals(1, e.gemini.requests.size)
    }

    @Test fun `auth error on the only provider is not retried`() = runTest {
        val e = Env(this, cfg, withFallback = false)
        e.gemini.fail(ProviderError.AUTH, 401)
        assertEquals(ProviderError.AUTH, (e.chain.complete(req) as ChainResult.Failure).error)
        assertEquals(1, e.gemini.requests.size)
    }

    @Test fun `both providers failing returns the fallback's error`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.SERVER, 500)
        e.groq.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 60_000)
        val r = e.chain.complete(req) as ChainResult.Failure
        assertEquals(ProviderError.RATE_LIMITED, r.error)
        assertEquals(ProviderId.GROQ, r.provider)
        assertEquals(listOf(ProviderId.GEMINI, ProviderId.GROQ), r.tried)
    }

    @Test fun `minimum interval between requests to the same provider is enforced`() = runTest {
        val e = Env(this, cfg, withFallback = false)
        e.gemini.succeed("1").succeed("2")
        e.chain.complete(req)
        e.chain.complete(req)
        assertTrue(e.gemini.callTimes[1] - e.gemini.callTimes[0] >= cfg.minIntervalMs)
    }

    @Test fun `a provider blocked by Retry-After is skipped straight to the fallback on the next call`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 60_000)
        e.groq.succeed("1").succeed("2")
        e.chain.complete(req)
        e.chain.complete(req)
        assertEquals(1, e.gemini.requests.size)
        assertEquals(2, e.groq.requests.size)
    }

    private class Chain3(scope: TestScope, cfg: RequestConfig) {
        val now: () -> Long = { scope.testScheduler.currentTime }
        val gate = RequestGate(cfg.minIntervalMs, now) { delay(it) }
        val gemini = FakeProvider(ProviderId.GEMINI, now)
        val groq = FakeProvider(ProviderId.GROQ, now)
        val openrouter = FakeProvider(ProviderId.OPENROUTER, now)
        val cooldowns = mutableListOf<Pair<ProviderId, Long?>>()
        val chain = ProviderChain(
            listOf(gemini, groq, openrouter), gate, cfg, now = now, sleep = { delay(it) },
            quota = QuotaSink { id, _, cooldown -> cooldowns += id to cooldown },
        )
    }

    @Test fun `every provider is tried in turn until one answers`() = runTest {
        val e = Chain3(this, cfg)
        e.gemini.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 60_000)
        e.groq.fail(ProviderError.AUTH, 401)
        e.openrouter.succeed("ok")
        assertEquals(ProviderId.OPENROUTER, (e.chain.complete(req) as ChainResult.Success).provider)
    }

    @Test fun `when all fail a rejected key is the error shown, with every provider tried`() = runTest {
        val e = Chain3(this, cfg)
        e.gemini.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 60_000)
        e.groq.fail(ProviderError.AUTH, 401)
        e.openrouter.fail(ProviderError.SERVER, 503).fail(ProviderError.SERVER, 503)
        val r = e.chain.complete(req) as ChainResult.Failure
        assertEquals(ProviderError.AUTH, r.error)
        assertEquals(ProviderId.GROQ, r.provider)
        assertEquals(listOf(ProviderId.GEMINI, ProviderId.GROQ, ProviderId.OPENROUTER), r.tried)
    }

    @Test fun `a 429 without Retry-After cools the provider down for the default time`() = runTest {
        val e = Chain3(this, cfg)
        e.gemini.fail(ProviderError.RATE_LIMITED, 429)
        e.groq.succeed("1").succeed("2")
        e.chain.complete(req)
        assertEquals(ProviderId.GEMINI to cfg.defaultRateLimitBlockMs, e.cooldowns.first())
        advanceTimeBy(cfg.defaultRateLimitBlockMs - 5_000)
        e.chain.complete(req)
        assertEquals(1, e.gemini.requests.size)
    }

    @Test fun `a provider is used again once its cooldown is over`() = runTest {
        val e = Chain3(this, cfg)
        e.gemini.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 30_000).succeed("back")
        e.groq.succeed("1")
        e.chain.complete(req)
        advanceTimeBy(31_000)
        assertEquals(ProviderId.GEMINI, (e.chain.complete(req) as ChainResult.Success).provider)
    }

    @Test fun `providers in cooldown go to the back of the line`() = runTest {
        val e = Chain3(this, cfg)
        e.gemini.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 600_000)
        e.groq.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 600_000)
        e.openrouter.succeed("1").succeed("2")
        e.chain.complete(req)
        assertEquals(ProviderId.OPENROUTER, (e.chain.complete(req) as ChainResult.Success).provider)
        assertEquals(1, e.gemini.requests.size)
        assertEquals(1, e.groq.requests.size)
    }

    @Test fun `when every provider is cooling down nothing is sent`() = runTest {
        val e = Chain3(this, cfg)
        e.gemini.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 600_000)
        e.groq.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 600_000)
        e.openrouter.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 600_000)
        e.chain.complete(req)
        val r = e.chain.complete(req) as ChainResult.Failure
        assertEquals(ProviderError.RATE_LIMITED, r.error)
        assertEquals(3, e.gemini.requests.size + e.groq.requests.size + e.openrouter.requests.size)
    }
}
