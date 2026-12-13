package io.github.jvytrbl.dmtranslator.core.incoming

import io.github.jvytrbl.dmtranslator.core.config.FeedConfig
import io.github.jvytrbl.dmtranslator.core.detect.SourceLang
import io.github.jvytrbl.dmtranslator.core.input.IncomingCandidate
import io.github.jvytrbl.dmtranslator.core.translate.FailureReason
import io.github.jvytrbl.dmtranslator.core.translate.IncomingOutcome
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.core.validate.ValidatedIncoming
import io.github.jvytrbl.dmtranslator.core.validate.withNotesFrom
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

sealed interface EntryState {
    data object Pending : EntryState

    /** Only validated output: [ValidatedIncoming] can't be built outside the validator. */
    class Done(
        val result: ValidatedIncoming,
        val compare: CompareState,
        val elapsedMs: Long? = null,
        val details: DetailsState = DetailsState.LOADED,
    ) : EntryState {
        override fun toString(): String = "Done($result, $compare, ${elapsedMs}ms, $details)"
    }

    data class Failed(val reason: FailureReason) : EntryState
}

/** One message on screen. [original] is the friend's sanitized text, not model output. */
class FeedEntry(
    val key: String,
    val original: String,
    val truncated: Boolean,
    val source: SourceLang,
    val state: EntryState,
) {
    override fun toString(): String = "FeedEntry(len=${original.length}, source=$source, state=$state)"
}

class CompareBatch(val providerLabel: String, val outcomes: List<IncomingOutcome>)

/**
 * Mirrors the Arabic/Chinese messages currently on screen, translating each one once.
 * Results live in a memory-only cache; one batch is in flight at a time.
 *
 * @param translate returns null when no provider is configured.
 * @param compare returns null when the other provider isn't available.
 * @param details full (non-quick) translation of one message, for its slang notes; null when unavailable.
 */
class IncomingFeed(
    private val scope: CoroutineScope,
    private val config: FeedConfig,
    private val now: () -> Long,
    private val translate: suspend (List<IncomingCandidate>) -> List<IncomingOutcome>?,
    private val compare: suspend (List<IncomingCandidate>) -> CompareBatch?,
    private val details: suspend (IncomingCandidate) -> List<IncomingOutcome>? = { null },
) {
    @Volatile
    var compareEnabled: Boolean = false

    /** Must match what [translate] does: true when it asks for no slang notes. */
    @Volatile
    var quickMode: Boolean = false

    private val lock = Any()
    private val cache = TranslationCache(config.cacheSize)
    private val inFlight = HashSet<String>()
    private var screen: List<IncomingCandidate> = emptyList()
    private var running = false

    private val _entries = MutableStateFlow<List<FeedEntry>>(emptyList())
    val entries: StateFlow<List<FeedEntry>> = _entries.asStateFlow()

    /** [candidates] in screen order (top to bottom); only the newest [FeedConfig.maxEntries] are kept. */
    fun onScreen(candidates: List<IncomingCandidate>) = synchronized(lock) {
        screen = candidates.takeLast(config.maxEntries)
        publish()
        kick()
    }

    /** Lock held. Starts the worker if anything on screen needs translating. */
    private fun kick() {
        if (!running && screen.any { needsWork(it, now()) }) {
            running = true
            scope.launch { work() }
        }
    }

    fun clearScreen() = synchronized(lock) {
        screen = emptyList()
        publish()
    }

    /** Messages on screen up to and including [key] (all of them if not found), oldest first: context for suggestions. */
    fun contextUpTo(key: String?): List<IncomingCandidate> = synchronized(lock) {
        val idx = screen.indexOfLast { it.key == key }
        if (idx < 0) screen.toList() else screen.subList(0, idx + 1).toList()
    }

    /** Reply in the language of the newest message on screen; Gulf Arabic when there is none. */
    fun suggestedReplyTarget(): TargetLang = when (_entries.value.lastOrNull()?.source) {
        SourceLang.ZH -> TargetLang.MANDARIN
        SourceLang.YUE -> TargetLang.CANTONESE
        SourceLang.KO -> TargetLang.KOREAN
        SourceLang.JA -> TargetLang.JAPANESE
        SourceLang.AR, null -> TargetLang.GULF_ARABIC
    }

    private fun needsWork(c: IncomingCandidate, t: Long): Boolean = c.key !in inFlight && when (val v = cache[c.key]) {
        null -> true
        is Cached.Failed -> t - v.at >= config.failedRetryMs
        is Cached.Done -> false
    }

    private suspend fun work() {
        while (true) {
            val batch = synchronized(lock) {
                val t = now()
                val pending = screen.filter { needsWork(it, t) }
                // Newest first: the message the user is looking at comes back sooner; the rest follow together.
                val newest = screen.lastOrNull()
                val b = if (pending.size > 1 && newest != null && pending.last() === newest) listOf(newest) else pending
                if (b.isEmpty()) running = false else b.forEach { inFlight += it.key }
                publish()
                b
            }
            if (batch.isEmpty()) return
            val startedAt = now()
            val outcomes = try {
                translate(batch)
            } catch (e: CancellationException) {
                synchronized(lock) { batch.forEach { inFlight -= it.key }; running = false }
                throw e
            } catch (_: Exception) {
                // Safety net: never leave messages stuck on "Translating…". The exception is dropped
                // without logging, since its message could contain text.
                batch.map { IncomingOutcome.Failed(it, FailureReason.Provider(ProviderError.UNEXPECTED)) }
            }
            val ambiguous = ArrayList<IncomingCandidate>()
            var progressed = false
            var failed = false
            synchronized(lock) {
                val t = now()
                val elapsed = t - startedAt
                if (outcomes == null) {
                    val reason = FailureReason.Provider(ProviderError.NOT_CONFIGURED)
                    batch.forEach { cache[it.key] = Cached.Failed(reason, t) }
                    progressed = true
                    failed = true
                } else {
                    for (o in outcomes) when (o) {
                        is IncomingOutcome.Translated -> {
                            val wantCompare = compareEnabled && o.result.ambiguous
                            cache[o.candidate.key] = Cached.Done(
                                o.result,
                                if (wantCompare) CompareState.Pending else CompareState.None,
                                elapsed,
                                if (quickMode) DetailsState.NOT_LOADED else DetailsState.LOADED,
                            )
                            if (wantCompare) ambiguous += o.candidate
                            progressed = true
                        }
                        is IncomingOutcome.Failed -> {
                            cache[o.candidate.key] = Cached.Failed(o.reason, t)
                            progressed = true
                            failed = true
                        }
                        is IncomingOutcome.Skipped -> Unit
                    }
                }
                batch.forEach { inFlight -= it.key }
                if (!progressed) running = false
                publish()
            }
            // Retry failures on their own once the cooldown ends, even if the screen doesn't change.
            if (failed) scope.launch {
                delay(config.failedRetryMs)
                synchronized(lock) { kick() }
            }
            if (ambiguous.isNotEmpty()) runCompare(ambiguous)
            if (!progressed) return
        }
    }

    /** "more" tapped: fetch slang notes for one message (quick mode), keeping its translation as shown. */
    fun requestDetails(key: String) {
        val candidate = synchronized(lock) {
            val done = cache[key] as? Cached.Done ?: return
            if (done.details != DetailsState.NOT_LOADED && done.details != DetailsState.FAILED) return
            val c = screen.firstOrNull { it.key == key } ?: return
            cache[key] = done.copy(details = DetailsState.LOADING)
            publish()
            c
        }
        scope.launch {
            val out = try {
                details(candidate)?.singleOrNull()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            synchronized(lock) {
                val done = cache[key] as? Cached.Done ?: return@synchronized
                cache[key] = when (out) {
                    is IncomingOutcome.Translated -> done.copy(result = done.result.withNotesFrom(out.result), details = DetailsState.LOADED)
                    else -> done.copy(details = DetailsState.FAILED)
                }
                publish()
            }
        }
    }

    private suspend fun runCompare(candidates: List<IncomingCandidate>) {
        val batch = try {
            compare(candidates)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        synchronized(lock) {
            val label = batch?.providerLabel
            val byKey = batch?.outcomes?.associateBy { it.candidate.key }.orEmpty()
            for (c in candidates) {
                val done = cache[c.key] as? Cached.Done ?: continue
                val state = when (val o = byKey[c.key]) {
                    is IncomingOutcome.Translated -> if (label != null) CompareState.Done(label, o.result) else CompareState.Unavailable
                    else -> CompareState.Unavailable
                }
                cache[c.key] = done.copy(compare = state)
            }
            publish()
        }
    }

    private fun publish() {
        _entries.value = screen.map { c ->
            val state = when (val v = cache[c.key]) {
                is Cached.Done -> EntryState.Done(v.result, v.compare, v.elapsedMs, v.details)
                is Cached.Failed -> if (c.key in inFlight) EntryState.Pending else EntryState.Failed(v.reason)
                null -> EntryState.Pending
            }
            FeedEntry(c.key, c.text, c.truncated, c.source, state)
        }
    }
}
