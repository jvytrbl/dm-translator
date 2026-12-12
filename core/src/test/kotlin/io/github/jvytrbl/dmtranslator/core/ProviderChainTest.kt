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
import kotlinx.coroutines.test.TestScope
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

    @Test fun `timeout is retried once on the same provider, then fails without fallback`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.TIMEOUT).fail(ProviderError.TIMEOUT)
        assertEquals(ProviderError.TIMEOUT, (e.chain.complete(req) as ChainResult.Failure).error)
        assertEquals(2, e.gemini.requests.size)
        assertEquals(0, e.groq.requests.size)
    }

    @Test fun `auth error is neither retried nor sent to the fallback`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.AUTH, 401)
        assertEquals(ProviderError.AUTH, (e.chain.complete(req) as ChainResult.Failure).error)
        assertEquals(1, e.gemini.requests.size)
        assertEquals(0, e.groq.requests.size)
    }

    @Test fun `both providers failing returns the fallback's error`() = runTest {
        val e = Env(this, cfg, withFallback = true)
        e.gemini.fail(ProviderError.SERVER, 500)
        e.groq.fail(ProviderError.RATE_LIMITED, 429, retryAfterMs = 60_000)
        assertEquals(ProviderError.RATE_LIMITED, (e.chain.complete(req) as ChainResult.Failure).error)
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
}
