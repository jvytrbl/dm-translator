package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import io.github.jvytrbl.dmtranslator.core.translate.ChainResult
import io.github.jvytrbl.dmtranslator.core.translate.LlmRequest
import io.github.jvytrbl.dmtranslator.core.translate.ProviderChain
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.RequestGate
import io.github.jvytrbl.dmtranslator.core.translate.ResponseKind
import io.github.jvytrbl.dmtranslator.core.usage.Budget
import io.github.jvytrbl.dmtranslator.core.usage.BudgetState
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BudgetTest {
    @Test fun `no limit is Off`() {
        assertEquals(BudgetState.Off, Budget.state(usedToday = 999_999, limit = 0, overriddenToday = false))
    }

    @Test fun `under 80 percent is Ok, from 80 percent it warns`() {
        assertEquals(BudgetState.Ok(159_999, 200_000), Budget.state(159_999, 200_000, false))
        assertEquals(BudgetState.Warning(160_000, 200_000), Budget.state(160_000, 200_000, false))
    }

    @Test fun `at the limit it stops, unless overridden for today`() {
        val reached = Budget.state(200_000, 200_000, overriddenToday = false)
        assertEquals(BudgetState.Reached(200_000, 200_000), reached)
        assertFalse(reached.allowsRequests)
        val overridden = Budget.state(250_000, 200_000, overriddenToday = true)
        assertEquals(BudgetState.Overridden(250_000, 200_000), overridden)
        assertTrue(overridden.allowsRequests)
    }

    @Test fun `chain sends nothing once the budget is used up`() = runTest {
        val now: () -> Long = { testScheduler.currentTime }
        val gemini = FakeProvider(ProviderId.GEMINI, now)
        val groq = FakeProvider(ProviderId.GROQ, now)
        val chain = ProviderChain(
            gemini, groq, RequestGate(0, now) { delay(it) }, RequestConfig(),
            now = now, sleep = { delay(it) }, budgetAllows = { false },
        )
        val r = chain.complete(LlmRequest("s", "u", ResponseKind.INCOMING))
        assertEquals(ChainResult.Failure(ProviderError.BUDGET_REACHED), r)
        assertTrue(gemini.requests.isEmpty() && groq.requests.isEmpty())
    }

    @Test fun `chain works normally while the budget allows`() = runTest {
        val gemini = FakeProvider(ProviderId.GEMINI).succeed("ok")
        val chain = ProviderChain(gemini, null, RequestGate(0) { delay(it) }, RequestConfig(), sleep = { delay(it) }, budgetAllows = { true })
        assertTrue(chain.complete(LlmRequest("s", "u", ResponseKind.INCOMING)) is ChainResult.Success)
    }
}
