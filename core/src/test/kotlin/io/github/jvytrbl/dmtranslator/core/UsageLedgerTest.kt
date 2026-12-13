package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.TokenUsage
import io.github.jvytrbl.dmtranslator.core.usage.DayUsage
import io.github.jvytrbl.dmtranslator.core.usage.UsageLedger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UsageLedgerTest {
    @Test fun `add creates a day and then accumulates into it`() {
        var days = UsageLedger.add(emptyList(), "2026-12-13", ProviderId.GROQ, TokenUsage(100, 20, 5))
        days = UsageLedger.add(days, "2026-12-13", ProviderId.GROQ, TokenUsage(50, 10, 0))
        assertEquals(listOf(DayUsage("2026-12-13", ProviderId.GROQ, 2, 150, 30, 5)), days)
        assertEquals(185L, days.single().total)
    }

    @Test fun `a request without reported usage still counts as a request`() {
        val days = UsageLedger.add(emptyList(), "2026-12-13", ProviderId.GEMINI, null)
        assertEquals(DayUsage("2026-12-13", ProviderId.GEMINI, 1, 0, 0, 0), days.single())
    }

    @Test fun `providers are kept apart on the same day`() {
        var days = UsageLedger.add(emptyList(), "2026-12-13", ProviderId.GROQ, TokenUsage(1, 1, 1))
        days = UsageLedger.add(days, "2026-12-13", ProviderId.GEMINI, TokenUsage(2, 2, 2))
        assertEquals(listOf(ProviderId.GEMINI, ProviderId.GROQ), days.map { it.provider })
    }

    @Test fun `only the newest seven days are kept, newest first`() {
        var days = emptyList<DayUsage>()
        for (d in 1..9) days = UsageLedger.add(days, "2026-12-%02d".format(d), ProviderId.GROQ, null)
        assertEquals((9 downTo 3).map { "2026-12-%02d".format(it) }, days.map { it.day })
    }

    @Test fun `encode then decode round-trips`() {
        var days = UsageLedger.add(emptyList(), "2026-12-12", ProviderId.GROQ, TokenUsage(900, 110, 40))
        days = UsageLedger.add(days, "2026-12-13", ProviderId.GEMINI, TokenUsage(820, 95, 30))
        assertEquals(days, UsageLedger.decode(UsageLedger.encode(days)))
    }

    @Test fun `decode drops malformed, negative and unknown lines`() {
        val text = listOf(
            "2026-12-13,GROQ,1,2,3,4",
            "garbage",
            "2026-12-13,OPENAI,1,2,3,4",
            "2026-12-13,GEMINI,-1,2,3,4",
            "13/12/2026,GEMINI,1,2,3,4",
            "2026-12-13,GEMINI,1,2,3",
        ).joinToString("\n")
        assertEquals(listOf(DayUsage("2026-12-13", ProviderId.GROQ, 1, 2, 3, 4)), UsageLedger.decode(text))
        assertTrue(UsageLedger.decode(null).isEmpty())
    }

    @Test(expected = IllegalArgumentException::class)
    fun `add rejects a malformed day`() {
        UsageLedger.add(emptyList(), "13/12/2026", ProviderId.GROQ, null)
    }
}
