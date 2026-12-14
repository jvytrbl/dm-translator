package io.github.jvytrbl.dmtranslator.core.translate

import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import io.github.jvytrbl.dmtranslator.core.log.DiagnosticsLog
import io.github.jvytrbl.dmtranslator.core.log.LogEvent
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Enforces a minimum interval between requests to each provider, Retry-After blocks, and remembers
 * failures only the user can fix (per provider setup) so they're skipped for a while.
 */
class RequestGate(
    private val minIntervalMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    /** One lock per provider, so two translators racing don't wait for each other. */
    private val mutexes = HashMap<ProviderId, Mutex>()
    private val lock = Any()
    private val lastStart = HashMap<ProviderId, Long>()
    private val blockedUntil = HashMap<ProviderId, Long>()
    private class Broken(val setup: String, val until: Long, val error: ProviderError)
    private val broken = HashMap<ProviderId, Broken>()

    /** The error [id] last failed with in a way only the user can fix, if that was with [setup] and recent. */
    fun brokenError(id: ProviderId, setup: String): ProviderError? = synchronized(lock) {
        broken[id]?.takeIf { it.setup == setup && it.until > now() }?.error
    }

    fun markBroken(id: ProviderId, setup: String, error: ProviderError, durationMs: Long) = synchronized(lock) {
        broken[id] = Broken(setup, now() + durationMs, error)
    }

    /** Forgets remembered failures: [id]'s, or every provider's. */
    fun clearBroken(id: ProviderId? = null) = synchronized(lock) {
        if (id == null) broken.clear() else broken.remove(id)
    }

    fun blockedForMs(id: ProviderId): Long = synchronized(lock) {
        ((blockedUntil[id] ?: 0L) - now()).coerceAtLeast(0L)
    }

    fun block(id: ProviderId, durationMs: Long) = synchronized(lock) {
        val until = now() + durationMs
        if (until > (blockedUntil[id] ?: 0L)) blockedUntil[id] = until
    }

    suspend fun awaitTurn(id: ProviderId) = synchronized(lock) { mutexes.getOrPut(id) { Mutex() } }.withLock {
        val wait = synchronized(lock) { lastStart[id]?.let { it + minIntervalMs - now() } ?: 0L }
        if (wait > 0) sleep(wait)
        synchronized(lock) { lastStart[id] = now() }
    }
}

/** A translator that was asked and failed, and how long that took. */
data class Attempt(val provider: ProviderId, val error: ProviderError, val ms: Long)

/**
 * Who produced an answer: [provider] answered after [ms]; [failedFirst] were asked before it (or
 * alongside it) and failed; [beat] was racing it and was still working, so it was stopped.
 */
data class Answered(
    val provider: ProviderId,
    val ms: Long,
    val failedFirst: List<Attempt> = emptyList(),
    val beat: ProviderId? = null,
)

sealed interface ChainResult {
    /** [raw] is unvalidated model output. */
    class Success(val raw: String, val provider: ProviderId, val answered: Answered = Answered(provider, 0)) : ChainResult {
        override fun toString(): String = "Success(provider=$provider, len=${raw.length})"
    }

    /**
     * Every provider failed. [error] and [provider] are the one to show (a rejected key first, since
     * only the user can fix it; otherwise the last one tried); [tried] lists each provider tried, in order,
     * and [errors] what each of them failed with, in the same order.
     */
    data class Failure(
        val error: ProviderError,
        val httpStatus: Int? = null,
        val provider: ProviderId? = null,
        val tried: List<ProviderId> = emptyList(),
        val errors: List<ProviderError> = emptyList(),
    ) : ChainResult
}

/**
 * Tries each provider in turn until one answers: the primary first, then the others in order.
 * - Any failure moves on to the next provider; a provider in cooldown after a 429 goes to the back.
 * - On the last provider only: timeout / network / 5xx get one retry after backoff, and a 429 with a
 *   short Retry-After is waited out and retried once; a long one fails fast.
 * - A 429 puts that provider in cooldown for its Retry-After, or [RequestConfig.defaultRateLimitBlockMs].
 * - [race] ("Fastest wins"): the first two translators that aren't cooling down or broken are asked at
 *   the same time; the first answer that [complete]'s `accept` likes wins and the other is stopped.
 *   If neither answers, the rest are tried in turn as above.
 */
class ProviderChain(
    private val providers: List<TranslationProvider>,
    private val gate: RequestGate,
    private val config: RequestConfig,
    private val log: DiagnosticsLog = DiagnosticsLog.NONE,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    /** False once the daily token budget is used up: then nothing is sent to any provider. */
    private val budgetAllows: suspend () -> Boolean = { true },
    private val quota: QuotaSink = QuotaSink.None,
    /** False for Check connection: always really asks, and a success clears a remembered failure. */
    private val skipBroken: Boolean = true,
    private val race: Boolean = false,
) {
    constructor(
        primary: TranslationProvider,
        fallback: TranslationProvider?,
        gate: RequestGate,
        config: RequestConfig,
        log: DiagnosticsLog = DiagnosticsLog.NONE,
        now: () -> Long = { System.nanoTime() / 1_000_000 },
        sleep: suspend (Long) -> Unit = { delay(it) },
        budgetAllows: suspend () -> Boolean = { true },
        quota: QuotaSink = QuotaSink.None,
        skipBroken: Boolean = true,
    ) : this(listOfNotNull(primary, fallback), gate, config, log, now, sleep, budgetAllows, quota, skipBroken)

    /**
     * [accept] says whether an answer is good enough to win a race (e.g. it passes validation). When no
     * racer's answer is accepted, the first answer is returned anyway, so the caller's own checks still run.
     */
    suspend fun complete(request: LlmRequest, accept: (String) -> Boolean = { true }): ChainResult {
        if (!budgetAllows()) {
            log.log(LogEvent.GAVE_UP, reason = ProviderError.BUDGET_REACHED)
            return ChainResult.Failure(ProviderError.BUDGET_REACHED)
        }
        val (open, cooling) = providers.distinctBy { it.id }.partition { gate.blockedForMs(it.id) == 0L }
        val failures = ArrayList<Pair<ProviderId, ProviderResult.Failure>>()
        val attempts = ArrayList<Attempt>()
        var order = open + cooling

        val racers = if (race) open.filter { !skipBroken || gate.brokenError(it.id, it.setup) == null }.take(2) else emptyList()
        if (racers.size == 2) {
            val outcome = race(racers, request, accept)
            outcome.won?.let { return it.copyWith(attempts = outcome.failed) }
            for (a in outcome.failed) {
                failures += a.provider to ProviderResult.Failure(a.error, a.httpStatus)
                attempts += Attempt(a.provider, a.error, a.ms)
            }
            order = order.filter { p -> racers.none { it.id == p.id } }
        }

        for ((i, p) in order.withIndex()) {
            if (failures.isNotEmpty()) log.log(LogEvent.FALLBACK, p.id, reason = failures.last().second.error)
            val started = now()
            when (val r = callWithRetry(p, request, hasNext = i < order.lastIndex)) {
                is ProviderResult.Success -> return ChainResult.Success(r.raw, p.id, Answered(p.id, now() - started, attempts.toList()))
                is ProviderResult.Failure -> {
                    failures += p.id to r
                    attempts += Attempt(p.id, r.error, now() - started)
                }
            }
        }
        val (id, shown) = failures.firstOrNull { it.second.error == ProviderError.AUTH } ?: failures.lastOrNull()
            ?: return ChainResult.Failure(ProviderError.NOT_CONFIGURED)
        return ChainResult.Failure(shown.error, shown.httpStatus, id, failures.map { it.first }, failures.map { it.second.error })
    }

    private class RaceFailure(val provider: ProviderId, val error: ProviderError, val httpStatus: Int?, val ms: Long)
    private class RaceOutcome(val won: ChainResult.Success?, val failed: List<RaceFailure>)

    private fun ChainResult.Success.copyWith(attempts: List<RaceFailure>) =
        ChainResult.Success(raw, provider, answered.copy(failedFirst = attempts.map { Attempt(it.provider, it.error, it.ms) }))

    /** Asks every racer at once (no retries); the first accepted answer wins and the others are cancelled. */
    private suspend fun race(racers: List<TranslationProvider>, request: LlmRequest, accept: (String) -> Boolean): RaceOutcome = coroutineScope {
        val started = now()
        val results = Channel<Pair<TranslationProvider, ProviderResult>>(racers.size)
        val jobs = racers.map { p -> async { results.send(p to callWithRetry(p, request, hasNext = true)) } }
        val failed = ArrayList<RaceFailure>()
        var fallback: ChainResult.Success? = null
        val pending = racers.map { it.id }.toMutableSet()
        repeat(racers.size) {
            val (p, r) = results.receive()
            pending -= p.id
            val ms = now() - started
            when (r) {
                is ProviderResult.Failure -> failed += RaceFailure(p.id, r.error, r.httpStatus, ms)
                is ProviderResult.Success -> {
                    val beat = pending.firstOrNull()
                    val success = ChainResult.Success(r.raw, p.id, Answered(p.id, ms, beat = beat))
                    if (accept(r.raw)) {
                        jobs.forEach { it.cancel() }
                        if (beat != null) log.log(LogEvent.RACE_WON, p.id)
                        return@coroutineScope RaceOutcome(success, failed)
                    }
                    if (fallback == null) fallback = success
                }
            }
        }
        // No racer's answer passed `accept`: hand back the first one so the caller's checks (and retry) run.
        RaceOutcome(fallback?.let { ChainResult.Success(it.raw, it.provider, it.answered.copy(beat = null)) }, failed)
    }

    private suspend fun callWithRetry(p: TranslationProvider, request: LlmRequest, hasNext: Boolean): ProviderResult {
        if (skipBroken) gate.brokenError(p.id, p.setup)?.let { return ProviderResult.Failure(it) }
        val blocked = gate.blockedForMs(p.id)
        if (blocked > 0) {
            if (hasNext || blocked > config.maxRetryAfterWaitMs) return ProviderResult.Failure(ProviderError.RATE_LIMITED)
            sleep(blocked)
        }
        val r = once(p, request)
        if (r !is ProviderResult.Failure || hasNext) return r
        return when (r.error) {
            ProviderError.TIMEOUT, ProviderError.NETWORK, ProviderError.SERVER -> retryAfter(p, request, config.retryBackoffMs, r)
            ProviderError.RATE_LIMITED -> {
                val wait = r.retryAfterMs ?: config.defaultRateLimitBlockMs
                if (wait <= config.maxRetryAfterWaitMs) retryAfter(p, request, wait, r) else r
            }
            else -> r
        }
    }

    private suspend fun retryAfter(p: TranslationProvider, request: LlmRequest, waitMs: Long, previous: ProviderResult.Failure): ProviderResult {
        log.log(LogEvent.RETRY, p.id, reason = previous.error, httpStatus = previous.httpStatus)
        sleep(waitMs)
        return once(p, request)
    }

    private suspend fun once(p: TranslationProvider, request: LlmRequest): ProviderResult {
        gate.awaitTurn(p.id)
        log.log(LogEvent.REQUEST, p.id, reason = request.kind)
        val r = p.complete(request)
        var cooldown: Long? = null
        if (r is ProviderResult.Failure) {
            log.log(LogEvent.REQUEST_FAILED, p.id, reason = r.error, httpStatus = r.httpStatus)
            if (r.error in USER_FIXABLE) gate.markBroken(p.id, p.setup, r.error, config.brokenSkipMs)
            if (r.error == ProviderError.RATE_LIMITED) {
                cooldown = r.retryAfterMs ?: config.defaultRateLimitBlockMs
                gate.block(p.id, cooldown)
                log.log(LogEvent.RATE_LIMIT_BLOCK, p.id, httpStatus = r.httpStatus)
            }
        }
        if (r is ProviderResult.Success) gate.clearBroken(p.id)
        quota.record(p.id, r, cooldown)
        return r
    }

    private companion object {
        /** Failures that won't go away until the user changes something (key, model, credit). */
        val USER_FIXABLE = setOf(ProviderError.AUTH, ProviderError.NOT_FOUND, ProviderError.NO_CREDIT)
    }
}
