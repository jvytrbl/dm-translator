package io.github.jvytrbl.dmtranslator.core.incoming

import io.github.jvytrbl.dmtranslator.core.config.FeedConfig
import io.github.jvytrbl.dmtranslator.core.detect.SourceLang
import io.github.jvytrbl.dmtranslator.core.input.IncomingCandidate
import io.github.jvytrbl.dmtranslator.core.translate.FailureReason
import io.github.jvytrbl.dmtranslator.core.translate.IncomingOutcome
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.core.validate.ValidatedIncoming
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
    class Done(val result: ValidatedIncoming, val compare: CompareState, val elapsedMs: Long? = null) : EntryState {
        override fun toString(): String = "Done($result, $compare, ${elapsedMs}ms)"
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
 */
class IncomingFeed(
    private val scope: CoroutineScope,
    private val config: FeedConfig,
    private val now: () -> Long,
    private val translate: suspend (List<IncomingCandidate>) -> List<IncomingOutcome>?,
    private val compare: suspend (List<IncomingCandidate>) -> CompareBatch?,
) {
    @Volatile
    var compareEnabled: Boolean = false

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

    /** Reply in the language of the newest message on screen; Gulf Arabic when there is none. */
    fun suggestedReplyTarget(): TargetLang =
        if (_entries.value.lastOrNull()?.source == SourceLang.ZH) TargetLang.MANDARIN else TargetLang.GULF_ARABIC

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
                            cache[o.candidate.key] = Cached.Done(o.result, if (wantCompare) CompareState.Pending else CompareState.None, elapsed)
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

    private suspend fun runCompare(candidates: List<IncomingCandidate>) {
        val batch = compare(candidates)
        synchronized(lock) {
            val label = batch?.providerLabel
            val byKey = batch?.outcomes?.associateBy { it.candidate.key }.orEmpty()
            for (c in candidates) {
                val done = cache[c.key] as? Cached.Done ?: continue
                val state = when (val o = byKey[c.key]) {
                    is IncomingOutcome.Translated -> if (label != null) CompareState.Done(label, o.result) else CompareState.Unavailable
                    else -> CompareState.Unavailable
                }
                cache[c.key] = Cached.Done(done.result, state, done.elapsedMs)
            }
            publish()
        }
    }

    private fun publish() {
        _entries.value = screen.map { c ->
            val state = when (val v = cache[c.key]) {
                is Cached.Done -> EntryState.Done(v.result, v.compare, v.elapsedMs)
                is Cached.Failed -> if (c.key in inFlight) EntryState.Pending else EntryState.Failed(v.reason)
                null -> EntryState.Pending
            }
            FeedEntry(c.key, c.text, c.truncated, c.source, state)
        }
    }
}
