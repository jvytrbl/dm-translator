package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import io.github.jvytrbl.dmtranslator.core.translate.Attempt
import io.github.jvytrbl.dmtranslator.core.translate.ChainResult
import io.github.jvytrbl.dmtranslator.core.translate.LlmRequest
import io.github.jvytrbl.dmtranslator.core.translate.ModelListResult
import io.github.jvytrbl.dmtranslator.core.translate.ProviderChain
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.ProviderResult
import io.github.jvytrbl.dmtranslator.core.translate.RequestGate
import io.github.jvytrbl.dmtranslator.core.translate.ResponseKind
import io.github.jvytrbl.dmtranslator.core.translate.TranslationProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Fastest wins": the top two translators are asked at once; the first good answer is used. */
class RaceChainTest {
    private val cfg = RequestConfig()
    private val req = LlmRequest("s", "u", ResponseKind.INCOMING)

    /** Answers with [results] in turn, each after [ms]; notes whether a call was stopped part-way. */
    private class Slow(override val id: ProviderId, private val ms: Long, vararg results: ProviderResult) : TranslationProvider {
        private val script = ArrayDeque(results.toList())
        var calls = 0
        var cancelled = 0

        override suspend fun complete(request: LlmRequest): ProviderResult {
            calls++
            try {
                delay(ms)
            } catch (e: CancellationException) {
                cancelled++
                throw e
            }
            return script.removeFirstOrNull() ?: error("Slow ${id.name}: no scripted response left")
        }

        override suspend fun listModels(): ModelListResult = ModelListResult.Ok(emptyList())
    }

    private fun ok(raw: String) = ProviderResult.Success(raw)
    private fun fail(e: ProviderError) = ProviderResult.Failure(e)

    private fun TestScope.chain(vararg p: TranslationProvider, race: Boolean = true): Pair<ProviderChain, RequestGate> {
        val now: () -> Long = { testScheduler.currentTime }
        val gate = RequestGate(cfg.minIntervalMs, now) { delay(it) }
        return ProviderChain(p.toList(), gate, cfg, now = now, sleep = { delay(it) }, race = race) to gate
    }

    @Test fun `the faster translator wins and the slower one is stopped`() = runTest {
        val slow = Slow(ProviderId.OPENROUTER, 8_000, ok("slow"))
        val fast = Slow(ProviderId.GEMINI, 2_000, ok("fast"))
        val (c, _) = chain(slow, fast)
        val r = c.complete(req) as ChainResult.Success
        assertEquals(ProviderId.GEMINI, r.provider)
        assertEquals("fast", r.raw)
        assertEquals(2_000L, testScheduler.currentTime) // didn't wait for the slow one
        assertEquals(1, slow.cancelled)
        assertEquals(ProviderId.OPENROUTER, r.answered.beat)
        assertEquals(2_000L, r.answered.ms)
    }

    @Test fun `only the top two are raced, the third isn't asked`() = runTest {
        val a = Slow(ProviderId.OPENROUTER, 1_000, ok("a"))
        val b = Slow(ProviderId.GEMINI, 3_000, ok("b"))
        val third = Slow(ProviderId.GROQ, 100, ok("c"))
        val (c, _) = chain(a, b, third)
        assertEquals(ProviderId.OPENROUTER, (c.complete(req) as ChainResult.Success).provider)
        assertEquals(0, third.calls)
    }

    @Test fun `an answer that isn't accepted waits for the other racer`() = runTest {
        val fastBad = Slow(ProviderId.OPENROUTER, 1_000, ok("bad"))
        val slowGood = Slow(ProviderId.GEMINI, 4_000, ok("good"))
        val (c, _) = chain(fastBad, slowGood)
        val r = c.complete(req) { it == "good" } as ChainResult.Success
        assertEquals("good", r.raw)
        assertEquals(ProviderId.GEMINI, r.provider)
    }

    @Test fun `when no answer is accepted, the first one is returned for the normal checks`() = runTest {
        val a = Slow(ProviderId.OPENROUTER, 1_000, ok("x"))
        val b = Slow(ProviderId.GEMINI, 2_000, ok("y"))
        val (c, _) = chain(a, b)
        val r = c.complete(req) { false } as ChainResult.Success
        assertEquals("x", r.raw)
        assertNull(r.answered.beat)
    }

    @Test fun `a racer's failure is shown, and the other one's answer is used`() = runTest {
        val broken = Slow(ProviderId.OPENROUTER, 500, fail(ProviderError.TIMEOUT))
        val ok = Slow(ProviderId.GEMINI, 3_000, ok("ok"))
        val (c, _) = chain(broken, ok)
        val r = c.complete(req) as ChainResult.Success
        assertEquals(ProviderId.GEMINI, r.provider)
        assertEquals(listOf(Attempt(ProviderId.OPENROUTER, ProviderError.TIMEOUT, 500)), r.answered.failedFirst)
    }

    @Test fun `when both racers fail, the rest are tried in turn`() = runTest {
        val a = Slow(ProviderId.OPENROUTER, 500, fail(ProviderError.SERVER))
        val b = Slow(ProviderId.GEMINI, 700, fail(ProviderError.TIMEOUT))
        val third = Slow(ProviderId.GROQ, 1_000, ok("c"))
        val (c, _) = chain(a, b, third)
        val r = c.complete(req) as ChainResult.Success
        assertEquals(ProviderId.GROQ, r.provider)
        assertEquals(listOf(ProviderId.OPENROUTER, ProviderId.GEMINI), r.answered.failedFirst.map { it.provider })
        assertEquals(1, a.calls) // no extra retry of a racer
        assertEquals(1, b.calls)
    }

    @Test fun `when everything fails, every error is listed`() = runTest {
        val a = Slow(ProviderId.OPENROUTER, 500, fail(ProviderError.NO_CREDIT))
        val b = Slow(ProviderId.GEMINI, 700, fail(ProviderError.AUTH))
        val (c, _) = chain(a, b)
        val r = c.complete(req) as ChainResult.Failure
        assertEquals(listOf(ProviderId.OPENROUTER, ProviderId.GEMINI), r.tried)
        assertEquals(listOf(ProviderError.NO_CREDIT, ProviderError.AUTH), r.errors)
        assertEquals(ProviderError.AUTH, r.error)
    }

    @Test fun `a translator resting after a 429 isn't raced`() = runTest {
        val resting = Slow(ProviderId.OPENROUTER, 100, ok("r"))
        val a = Slow(ProviderId.GEMINI, 2_000, ok("a"))
        val b = Slow(ProviderId.GROQ, 1_000, ok("b"))
        val (c, gate) = chain(resting, a, b)
        gate.block(ProviderId.OPENROUTER, 60_000)
        assertEquals(ProviderId.GROQ, (c.complete(req) as ChainResult.Success).provider)
        assertEquals(0, resting.calls)
    }

    @Test fun `with one translator there's no race`() = runTest {
        val only = Slow(ProviderId.GEMINI, 1_000, ok("a"))
        val (c, _) = chain(only)
        val r = c.complete(req) as ChainResult.Success
        assertEquals(ProviderId.GEMINI, r.provider)
        assertNull(r.answered.beat)
    }

    @Test fun `with the setting off they are asked one after another`() = runTest {
        val a = Slow(ProviderId.OPENROUTER, 1_000, ok("a"))
        val b = Slow(ProviderId.GEMINI, 100, ok("b"))
        val (c, _) = chain(a, b, race = false)
        assertEquals(ProviderId.OPENROUTER, (c.complete(req) as ChainResult.Success).provider)
        assertEquals(0, b.calls)
    }

    @Test fun `without a race, who failed first and how long it took is reported`() = runTest {
        val a = Slow(ProviderId.OPENROUTER, 10_000, fail(ProviderError.TIMEOUT))
        val b = Slow(ProviderId.GEMINI, 1_500, ok("b"))
        val (c, _) = chain(a, b, race = false)
        val r = c.complete(req) as ChainResult.Success
        assertEquals(listOf(Attempt(ProviderId.OPENROUTER, ProviderError.TIMEOUT, 10_000)), r.answered.failedFirst)
        assertEquals(ProviderId.GEMINI, r.answered.provider)
        assertTrue(r.answered.ms >= 1_500)
    }
}
