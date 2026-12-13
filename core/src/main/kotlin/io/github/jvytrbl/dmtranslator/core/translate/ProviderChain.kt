package io.github.jvytrbl.dmtranslator.core.translate

import io.github.jvytrbl.dmtranslator.core.config.RequestConfig
import io.github.jvytrbl.dmtranslator.core.log.DiagnosticsLog
import io.github.jvytrbl.dmtranslator.core.log.LogEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Enforces a minimum interval between requests to each provider, and Retry-After blocks. */
class RequestGate(
    private val minIntervalMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {
    private val mutex = Mutex()
    private val lock = Any()
    private val lastStart = HashMap<ProviderId, Long>()
    private val blockedUntil = HashMap<ProviderId, Long>()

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

    data class Failure(val error: ProviderError, val httpStatus: Int? = null) : ChainResult
}

/**
 * Primary provider with an optional fallback.
 * - 429 / 5xx on the primary: go to the fallback if there is one.
 * - Timeout / network / 5xx without fallback: one retry after backoff.
 * - 429 without fallback: honour Retry-After if it is short, then one retry; otherwise fail fast.
 */
class ProviderChain(
    private val primary: TranslationProvider,
    private val fallback: TranslationProvider?,
    private val gate: RequestGate,
    private val config: RequestConfig,
    private val log: DiagnosticsLog = DiagnosticsLog.NONE,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    /** False once the daily token budget is used up: then nothing is sent to any provider. */
    private val budgetAllows: suspend () -> Boolean = { true },
) {
    suspend fun complete(request: LlmRequest): ChainResult {
        if (!budgetAllows()) {
            log.log(LogEvent.GAVE_UP, reason = ProviderError.BUDGET_REACHED)
            return ChainResult.Failure(ProviderError.BUDGET_REACHED)
        }
        val fb = fallback
        if (fb != null && gate.blockedForMs(primary.id) > 0) {
            log.log(LogEvent.FALLBACK, fb.id, reason = ProviderError.RATE_LIMITED)
            return callFallback(fb, request)
        }
        return when (val first = callWithRetry(primary, request, hasFallback = fb != null)) {
            is ProviderResult.Success -> ChainResult.Success(first.raw, primary.id)
            is ProviderResult.Failure ->
                if (fb != null && first.error in FALLBACK_ON) {
                    log.log(LogEvent.FALLBACK, fb.id, reason = first.error)
                    callFallback(fb, request)
                } else {
                    ChainResult.Failure(first.error, first.httpStatus)
                }
        }
    }

    private suspend fun callFallback(fb: TranslationProvider, request: LlmRequest): ChainResult =
        when (val r = callWithRetry(fb, request, hasFallback = false)) {
            is ProviderResult.Success -> ChainResult.Success(r.raw, fb.id)
            is ProviderResult.Failure -> ChainResult.Failure(r.error, r.httpStatus)
        }

    private suspend fun callWithRetry(p: TranslationProvider, request: LlmRequest, hasFallback: Boolean): ProviderResult {
        val blocked = gate.blockedForMs(p.id)
        if (blocked > 0) {
            if (blocked > config.maxRetryAfterWaitMs) return ProviderResult.Failure(ProviderError.RATE_LIMITED)
            sleep(blocked)
        }
        val r = once(p, request)
        if (r !is ProviderResult.Failure) return r
        return when (r.error) {
            ProviderError.TIMEOUT, ProviderError.NETWORK -> retryAfter(p, request, config.retryBackoffMs, r)
            ProviderError.SERVER -> if (hasFallback) r else retryAfter(p, request, config.retryBackoffMs, r)
            ProviderError.RATE_LIMITED -> {
                val wait = r.retryAfterMs ?: config.defaultRateLimitBlockMs
                gate.block(p.id, wait)
                log.log(LogEvent.RATE_LIMIT_BLOCK, p.id, httpStatus = r.httpStatus)
                if (!hasFallback && wait <= config.maxRetryAfterWaitMs) retryAfter(p, request, wait, r) else r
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
        if (r is ProviderResult.Failure) log.log(LogEvent.REQUEST_FAILED, p.id, reason = r.error, httpStatus = r.httpStatus)
        return r
    }

    private companion object {
        val FALLBACK_ON = setOf(ProviderError.RATE_LIMITED, ProviderError.SERVER)
    }
}
