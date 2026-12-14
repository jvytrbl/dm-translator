package io.github.jvytrbl.dmtranslator.core

import io.github.jvytrbl.dmtranslator.core.config.FeedConfig
import io.github.jvytrbl.dmtranslator.core.config.ValidationConfig
import io.github.jvytrbl.dmtranslator.core.incoming.Cached
import io.github.jvytrbl.dmtranslator.core.incoming.CompareBatch
import io.github.jvytrbl.dmtranslator.core.incoming.CompareState
import io.github.jvytrbl.dmtranslator.core.incoming.DetailsState
import io.github.jvytrbl.dmtranslator.core.incoming.EntryState
import io.github.jvytrbl.dmtranslator.core.incoming.IncomingFeed
import io.github.jvytrbl.dmtranslator.core.incoming.TranslationCache
import io.github.jvytrbl.dmtranslator.core.input.IncomingCandidate
import io.github.jvytrbl.dmtranslator.core.input.InputPipeline
import io.github.jvytrbl.dmtranslator.core.translate.FailureReason
import io.github.jvytrbl.dmtranslator.core.translate.IncomingOutcome
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.core.validate.ValidatedIncoming
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingFeedTest {
    private val pipeline = InputPipeline(ValidationConfig())

    private fun cands(vararg t: String) = pipeline.prepareIncoming(t.toList(), arabiziEnabled = false)

    private fun ok(c: IncomingCandidate, translation: String = "T:" + c.text.length, alt: String? = null) =
        IncomingOutcome.Translated(c, ValidatedIncoming("m", translation, emptyList(), "neutral", alt, emptySet()))

    /** One request per burst unless a test turns [FeedConfig.newestFirst] on; those tests are at the end. */
    private inner class Env(scope: TestScope, cfg: FeedConfig = FeedConfig(newestFirst = false)) {
        val calls = mutableListOf<List<String>>()
        val contexts = mutableListOf<List<String>>()
        val compareCalls = mutableListOf<List<String>>()
        var respond: (List<IncomingCandidate>) -> List<IncomingOutcome>? = { b -> b.map { ok(it) } }
        var gate: CompletableDeferred<Unit>? = null
        var compareRespond: (List<IncomingCandidate>) -> CompareBatch? = { b -> CompareBatch("Groq", b.map { ok(it, "other") }) }
        val detailCalls = mutableListOf<String>()
        var detailRespond: (IncomingCandidate) -> List<IncomingOutcome>? = { c ->
            listOf(IncomingOutcome.Translated(c, ValidatedIncoming("m", "DIFFERENT WORDING", listOf("note: slang"), "neutral", null, emptySet())))
        }
        val feed = IncomingFeed(
            scope.backgroundScope, cfg, now = { scope.testScheduler.currentTime },
            translate = { b, ctx -> calls += b.map { it.text }; contexts += ctx; gate?.await(); respond(b) },
            compare = { b, _ -> compareCalls += b.map { it.text }; compareRespond(b) },
            details = { c, _ -> detailCalls += c.text; detailRespond(c) },
        )
    }

    @Test fun `new messages are translated once and shown in screen order`() = runTest {
        val e = Env(this)
        e.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD))
        runCurrent()
        val entries = e.feed.entries.value
        assertEquals(listOf(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD), entries.map { it.original })
        assertTrue(entries.all { it.state is EntryState.Done })
        e.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD))
        runCurrent()
        // Both in one request; nothing is sent again on the second scan.
        assertEquals(listOf(listOf(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD)), e.calls)
    }

    @Test fun `only messages not yet translated are sent`() = runTest {
        val e = Env(this)
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        e.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.LEARN_ARABIC))
        runCurrent()
        assertEquals(listOf(listOf(Fixtures.KHAYES), listOf(Fixtures.LEARN_ARABIC)), e.calls)
    }

    @Test fun `messages arriving during a request are not sent twice and are picked up after`() = runTest {
        val e = Env(this)
        e.gate = CompletableDeferred()
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertTrue(e.feed.entries.value.single().state is EntryState.Pending)
        e.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.CHINESE))
        e.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.CHINESE))
        runCurrent()
        assertEquals(1, e.calls.size)
        e.gate!!.complete(Unit)
        runCurrent()
        assertEquals(listOf(listOf(Fixtures.KHAYES), listOf(Fixtures.CHINESE)), e.calls)
        assertTrue(e.feed.entries.value.all { it.state is EntryState.Done })
    }

    @Test fun `keeps only the newest ten on screen`() = runTest {
        val e = Env(this)
        e.feed.onScreen(cands(*(1..14).map { "رسالة رقم $it" }.toTypedArray()))
        runCurrent()
        val shown = e.feed.entries.value.map { it.original }
        assertEquals(10, shown.size)
        assertEquals("رسالة رقم 5", shown.first())
        assertEquals("رسالة رقم 14", shown.last())
        assertEquals(listOf((5..14).map { "رسالة رقم $it" }), e.calls)
    }

    @Test fun `a burst goes in one request without messages already translated`() = runTest {
        val e = Env(this)
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        e.feed.onScreen(cands(Fixtures.TRANSLATOR_BAD, Fixtures.LEARN_ARABIC, Fixtures.KHAYES))
        runCurrent()
        assertEquals(listOf(listOf(Fixtures.KHAYES), listOf(Fixtures.TRANSLATOR_BAD, Fixtures.LEARN_ARABIC)), e.calls)
    }

    @Test fun `a failure is retried automatically after the cooldown without a new scan`() = runTest {
        val e = Env(this, FeedConfig(failedRetryMs = 30_000))
        e.respond = { b -> b.map { IncomingOutcome.Failed(it, FailureReason.Provider(ProviderError.TIMEOUT)) } }
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        e.respond = { b -> b.map { ok(it) } }
        advanceTimeBy(29_000)
        assertEquals(1, e.calls.size)
        advanceTimeBy(2_000)
        assertEquals(2, e.calls.size)
        assertTrue(e.feed.entries.value.single().state is EntryState.Done)
    }

    @Test fun `the time each translation took is recorded`() = runTest {
        val e = Env(this)
        e.gate = CompletableDeferred()
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        advanceTimeBy(1_800)
        e.gate!!.complete(Unit)
        runCurrent()
        assertEquals(1_800L, (e.feed.entries.value.single().state as EntryState.Done).elapsedMs)
    }

    @Test fun `a failure is shown and retried only after the cooldown`() = runTest {
        val e = Env(this, FeedConfig(failedRetryMs = 30_000))
        e.respond = { b -> b.map { IncomingOutcome.Failed(it, FailureReason.Provider(ProviderError.RATE_LIMITED)) } }
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(EntryState.Failed(FailureReason.Provider(ProviderError.RATE_LIMITED)), e.feed.entries.value.single().state)
        e.respond = { b -> b.map { ok(it) } }
        advanceTimeBy(10_000)
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(1, e.calls.size)
        advanceTimeBy(25_000)
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(2, e.calls.size)
        assertTrue(e.feed.entries.value.single().state is EntryState.Done)
    }

    @Test fun `retry now retries a failure before the cooldown ends`() = runTest {
        val e = Env(this, FeedConfig(failedRetryMs = 30_000))
        e.respond = { b -> b.map { IncomingOutcome.Failed(it, FailureReason.Provider(ProviderError.RATE_LIMITED)) } }
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        e.respond = { b -> b.map { ok(it) } }
        advanceTimeBy(1_000)
        e.feed.retryNow()
        runCurrent()
        assertEquals(2, e.calls.size)
        assertTrue(e.feed.entries.value.single().state is EntryState.Done)
    }

    @Test fun `retry now with a key retries only that message`() = runTest {
        val e = Env(this, FeedConfig(failedRetryMs = 30_000))
        e.respond = { b -> b.map { IncomingOutcome.Failed(it, FailureReason.Provider(ProviderError.TIMEOUT)) } }
        e.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD))
        runCurrent()
        e.respond = { b -> b.map { ok(it) } }
        val first = e.feed.entries.value.first().key
        e.feed.retryNow(first)
        runCurrent()
        assertEquals(listOf(Fixtures.KHAYES), e.calls.last())
        assertTrue(e.feed.entries.value[0].state is EntryState.Done)
        assertTrue(e.feed.entries.value[1].state is EntryState.Failed)
    }

    @Test fun `retry now leaves translated messages alone`() = runTest {
        val e = Env(this)
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        e.feed.retryNow()
        runCurrent()
        assertEquals(1, e.calls.size)
    }

    @Test fun `retryAt is when the next automatic retry happens, and clears after success`() = runTest {
        val e = Env(this, FeedConfig(failedRetryMs = 30_000))
        assertEquals(null, e.feed.retryAt.value)
        e.respond = { b -> b.map { IncomingOutcome.Failed(it, FailureReason.Provider(ProviderError.RATE_LIMITED)) } }
        advanceTimeBy(5_000)
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(testScheduler.currentTime + 30_000, e.feed.retryAt.value)
        e.respond = { b -> b.map { ok(it) } }
        e.feed.retryNow()
        runCurrent()
        assertEquals(null, e.feed.retryAt.value)
    }

    @Test fun `no provider configured shows not-configured failure`() = runTest {
        val e = Env(this)
        e.respond = { null }
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(EntryState.Failed(FailureReason.Provider(ProviderError.NOT_CONFIGURED)), e.feed.entries.value.single().state)
    }

    @Test fun `compare runs only for ambiguous messages and only when enabled`() = runTest {
        val e = Env(this)
        e.respond = { b -> b.map { if (it.text == Fixtures.KHAYES) ok(it, alt = "It's boring here") else ok(it) } }
        e.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD))
        runCurrent()
        assertTrue(e.compareCalls.isEmpty())

        val e2 = Env(this)
        e2.feed.compareEnabled = true
        e2.respond = e.respond
        e2.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD))
        runCurrent()
        assertEquals(listOf(listOf(Fixtures.KHAYES)), e2.compareCalls)
        val states = e2.feed.entries.value.map { (it.state as EntryState.Done).compare }
        assertEquals("Groq", (states[0] as CompareState.Done).providerLabel)
        assertEquals(CompareState.None, states[1])
    }

    @Test fun `compare with no other provider is marked unavailable`() = runTest {
        val e = Env(this)
        e.feed.compareEnabled = true
        e.respond = { b -> b.map { ok(it, alt = "maybe") } }
        e.compareRespond = { null }
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(CompareState.Unavailable, (e.feed.entries.value.single().state as EntryState.Done).compare)
    }

    @Test fun `leaving the chat clears the entries but keeps the cache`() = runTest {
        val e = Env(this)
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        e.feed.clearScreen()
        assertTrue(e.feed.entries.value.isEmpty())
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(1, e.calls.size)
    }

    @Test fun `reply target follows the newest message's language`() = runTest {
        val e = Env(this)
        assertEquals(TargetLang.GULF_ARABIC, e.feed.suggestedReplyTarget())
        e.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.CHINESE))
        assertEquals(TargetLang.MANDARIN, e.feed.suggestedReplyTarget())
        e.feed.onScreen(cands(Fixtures.CHINESE, Fixtures.KHAYES))
        assertEquals(TargetLang.GULF_ARABIC, e.feed.suggestedReplyTarget())
    }

    @Test fun `cache evicts the least recently used entry`() {
        val c = TranslationCache(2)
        val f = Cached.Failed(FailureReason.Provider(ProviderError.SERVER), 0)
        c["a"] = f
        c["b"] = f
        c["a"]
        c["c"] = f
        assertNull(c["b"])
        assertEquals(2, c.size)
        assertTrue(c["a"] != null && c["c"] != null)
    }

    // --- quick mode, details, safety net ---

    @Test fun `quick mode marks notes as not loaded and full mode as loaded`() = runTest {
        val e = Env(this)
        e.feed.quickMode = true
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(DetailsState.NOT_LOADED, (e.feed.entries.value.single().state as EntryState.Done).details)
        val f = Env(this)
        f.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(DetailsState.LOADED, (f.feed.entries.value.single().state as EntryState.Done).details)
    }

    @Test fun `details add the notes but keep the translation that was shown`() = runTest {
        val e = Env(this)
        e.feed.quickMode = true
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        val key = e.feed.entries.value.single().key
        val before = (e.feed.entries.value.single().state as EntryState.Done).result.translation
        e.feed.requestDetails(key)
        e.feed.requestDetails(key)
        runCurrent()
        val done = e.feed.entries.value.single().state as EntryState.Done
        assertEquals(DetailsState.LOADED, done.details)
        assertEquals(before, done.result.translation)
        assertEquals(listOf("note: slang"), done.result.slangNotes)
        assertEquals(1, e.detailCalls.size)
    }

    @Test fun `failed details can be requested again`() = runTest {
        val e = Env(this)
        e.feed.quickMode = true
        e.detailRespond = { null }
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        val key = e.feed.entries.value.single().key
        e.feed.requestDetails(key)
        runCurrent()
        assertEquals(DetailsState.FAILED, (e.feed.entries.value.single().state as EntryState.Done).details)
        e.detailRespond = { c -> listOf(ok(c)) }
        e.feed.requestDetails(key)
        runCurrent()
        assertEquals(DetailsState.LOADED, (e.feed.entries.value.single().state as EntryState.Done).details)
    }

    @Test fun `an unexpected error never leaves messages stuck translating`() = runTest {
        val e = Env(this, FeedConfig(failedRetryMs = 30_000))
        e.respond = { error("boom") }
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(EntryState.Failed(FailureReason.Provider(ProviderError.UNEXPECTED)), e.feed.entries.value.single().state)
        e.respond = { b -> b.map { ok(it) } }
        advanceTimeBy(31_000)
        assertTrue(e.feed.entries.value.single().state is EntryState.Done)
    }

    @Test fun `each request carries the lines just before it as background, never the batch itself`() = runTest {
        val e = Env(this, FeedConfig(contextMessages = 2, newestFirst = false))
        val lines = pipeline.prepareContext(listOf("re1emy", "I see", "It's pretty comfy right?", Fixtures.KHAYES, "Ahaaa", Fixtures.TRANSLATOR_BAD))
        e.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD), lines)
        runCurrent()
        assertEquals(listOf(listOf(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD)), e.calls)
        assertEquals(listOf(listOf("I see", "It's pretty comfy right?")), e.contexts)
    }

    @Test fun `background lines are cut to the configured length`() = runTest {
        val e = Env(this, FeedConfig(contextMaxChars = 5))
        e.feed.onScreen(cands(Fixtures.KHAYES), pipeline.prepareContext(listOf("a long English line", Fixtures.KHAYES)))
        runCurrent()
        assertEquals(listOf(listOf("a lon")), e.contexts)
    }

    @Test fun `no lines means no background`() = runTest {
        val e = Env(this)
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(listOf(emptyList<String>()), e.contexts)
    }

    @Test fun `a translation not seen for the expiry time is redone when it comes back`() = runTest {
        val e = Env(this, FeedConfig(unusedExpiryMs = 120_000))
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        e.feed.onScreen(cands(Fixtures.CHINESE))
        runCurrent()
        advanceTimeBy(130_000)
        e.feed.onScreen(cands(Fixtures.CHINESE))
        runCurrent()
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(listOf(listOf(Fixtures.KHAYES), listOf(Fixtures.CHINESE), listOf(Fixtures.KHAYES)), e.calls)
    }

    @Test fun `a translation kept on screen does not expire`() = runTest {
        val e = Env(this, FeedConfig(unusedExpiryMs = 120_000))
        repeat(4) {
            e.feed.onScreen(cands(Fixtures.KHAYES))
            runCurrent()
            advanceTimeBy(60_000)
        }
        assertEquals(listOf(listOf(Fixtures.KHAYES)), e.calls)
    }

    @Test fun `clear memory empties the card and the next scan translates again`() = runTest {
        val e = Env(this)
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        e.feed.clearMemory()
        assertTrue(e.feed.entries.value.isEmpty())
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(listOf(listOf(Fixtures.KHAYES), listOf(Fixtures.KHAYES)), e.calls)
    }

    @Test fun `newest first - the newest message goes alone first, then the rest together`() = runTest {
        val e = Env(this, FeedConfig())
        e.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD, Fixtures.LEARN_ARABIC))
        runCurrent()
        assertEquals(listOf(listOf(Fixtures.LEARN_ARABIC), listOf(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD)), e.calls)
        assertTrue(e.feed.entries.value.all { it.state is EntryState.Done })
    }

    @Test fun `newest first - the newest gets the older messages as background`() = runTest {
        val e = Env(this, FeedConfig())
        val lines = pipeline.prepareContext(listOf("hi", Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD))
        e.feed.onScreen(cands(Fixtures.KHAYES, Fixtures.TRANSLATOR_BAD), lines)
        runCurrent()
        assertEquals(lines.take(2), e.contexts.first())
    }

    @Test fun `newest first - a single message is one request`() = runTest {
        val e = Env(this, FeedConfig())
        e.feed.onScreen(cands(Fixtures.KHAYES))
        runCurrent()
        assertEquals(listOf(listOf(Fixtures.KHAYES)), e.calls)
    }
}
