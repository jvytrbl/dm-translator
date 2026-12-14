package io.github.jvytrbl.dmtranslator.core.translate

import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import io.github.jvytrbl.dmtranslator.core.log.DiagnosticsLog
import io.github.jvytrbl.dmtranslator.core.log.LogEvent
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
    private val mutex = Mutex()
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

    suspend fun awaitTurn(id: ProviderId) = mutex.withLock {
        val wait = synchronized(lock) { lastStart[id]?.let { it + minIntervalMs - now() } ?: 0L }
        if (wait > 0) sleep(wait)
        synchronized(lock) { lastStart[id] = now() }
    }
}

sealed interface ChainResult {
    /** [raw] is unvalidated model output. */
    class Success(val raw: String, val provider: ProviderId) : ChainResult {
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

    suspend fun complete(request: LlmRequest): ChainResult {
        if (!budgetAllows()) {
            log.log(LogEvent.GAVE_UP, reason = ProviderError.BUDGET_REACHED)
            return ChainResult.Failure(ProviderError.BUDGET_REACHED)
        }
        val (open, cooling) = providers.distinctBy { it.id }.partition { gate.blockedForMs(it.id) == 0L }
        val order = open + cooling
        val failures = ArrayList<Pair<ProviderId, ProviderResult.Failure>>()
        for ((i, p) in order.withIndex()) {
            if (i > 0) log.log(LogEvent.FALLBACK, p.id, reason = failures.last().second.error)
            when (val r = callWithRetry(p, request, hasNext = i < order.lastIndex)) {
                is ProviderResult.Success -> return ChainResult.Success(r.raw, p.id)
                is ProviderResult.Failure -> failures += p.id to r
            }
        }
        val (id, shown) = failures.firstOrNull { it.second.error == ProviderError.AUTH } ?: failures.lastOrNull()
            ?: return ChainResult.Failure(ProviderError.NOT_CONFIGURED)
        return ChainResult.Failure(shown.error, shown.httpStatus, id, failures.map { it.first }, failures.map { it.second.error })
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
