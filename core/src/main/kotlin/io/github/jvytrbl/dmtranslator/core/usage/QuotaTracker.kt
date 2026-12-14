package io.github.jvytrbl.dmtranslator.core.usage

import io.github.jvytrbl.dmtranslator.core.config.QuotaConfig
import io.github.jvytrbl.dmtranslator.core.translate.FreeDailyRequests
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.ProviderResult
import io.github.jvytrbl.dmtranslator.core.translate.QuotaSink
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Traffic light for one provider. */
enum class QuotaLevel {
    /** Nothing reported yet. */
    UNKNOWN,
    OK,

    /** Less than [QuotaConfig.warnFraction] left of today's requests or this minute's tokens. */
    LOW,

    /** Rate limited: in cooldown after a 429, or no requests left today. */
    LIMITED,
}

/**
 * What is known about one provider's free quota. Times are wall-clock milliseconds. Numbers only,
 * kept in memory only. Requests are per day; tokens are per minute (Groq).
 */
data class ProviderQuota(
    val requestsLeft: Long? = null,
    val requestsLimit: Long? = null,
    val requestsResetAt: Long? = null,
    val tokensLeft: Long? = null,
    val tokensLimit: Long? = null,
    val tokensResetAt: Long? = null,
    /** Skipped by the fallback chain until then. */
    val coolingUntil: Long? = null,
    val lastLimitedAt: Long? = null,
    /** True when [requestsLeft] came from a key check and the app counts it down itself (OpenRouter). */
    val countedLocally: Boolean = false,
) {
    fun coolingDown(now: Long): Boolean = (coolingUntil ?: 0L) > now

    /** Requests left, or null when unknown or past its reset time. */
    fun requestsLeftNow(now: Long): Long? = requestsLeft.takeIf { requestsResetAt == null || now < requestsResetAt }
    fun tokensLeftNow(now: Long): Long? = tokensLeft.takeIf { tokensResetAt == null || now < tokensResetAt }

    fun level(now: Long, config: QuotaConfig = QuotaConfig()): QuotaLevel {
        val requests = requestsLeftNow(now)
        val tokens = tokensLeftNow(now)
        fun low(left: Long?, limit: Long?) = left != null && limit != null && limit > 0 && left < limit * config.warnFraction
        return when {
            coolingDown(now) || requests == 0L -> QuotaLevel.LIMITED
            low(requests, requestsLimit) || low(tokens, tokensLimit) || tokens == 0L -> QuotaLevel.LOW
            requests != null || tokens != null -> QuotaLevel.OK
            else -> QuotaLevel.UNKNOWN
        }
    }
}

/**
 * Collects quota numbers from every provider answer (Groq headers), OpenRouter's key check and
 * 429 cooldowns, for the Settings table and the panel's dots. Memory only: cleared when the app's
 * process ends.
 */
class QuotaTracker(private val clock: () -> Long = System::currentTimeMillis) : QuotaSink {
    private val _state = MutableStateFlow<Map<ProviderId, ProviderQuota>>(emptyMap())
    val state: StateFlow<Map<ProviderId, ProviderQuota>> = _state.asStateFlow()

    private fun edit(id: ProviderId, change: (ProviderQuota) -> ProviderQuota) =
        _state.update { it + (id to change(it[id] ?: ProviderQuota())) }

    override fun record(provider: ProviderId, result: ProviderResult, cooldownMs: Long?) {
        val now = clock()
        edit(provider) { old ->
            var q = old
            val rate = result.rate
            if (rate != null) {
                q = q.copy(
                    requestsLeft = rate.requestsLeft ?: q.requestsLeft,
                    requestsLimit = rate.requestsLimit ?: q.requestsLimit,
                    requestsResetAt = rate.requestsResetMs?.let { now + it } ?: q.requestsResetAt,
                    tokensLeft = rate.tokensLeft ?: q.tokensLeft,
                    tokensLimit = rate.tokensLimit ?: q.tokensLimit,
                    tokensResetAt = rate.tokensResetMs?.let { now + it } ?: q.tokensResetAt,
                    countedLocally = q.countedLocally && rate.requestsLeft == null,
                )
            } else if (q.countedLocally && reachedProvider(result)) {
                q = q.copy(requestsLeft = q.requestsLeftNow(now)?.minus(1)?.coerceAtLeast(0))
            }
            if (cooldownMs != null) q = q.copy(coolingUntil = now + cooldownMs, lastLimitedAt = now)
            if (result is ProviderResult.Success) q = q.copy(coolingUntil = null)
            q
        }
    }

    /** OpenRouter's free-model counter, which resets at UTC midnight. */
    fun setFreeDaily(provider: ProviderId, free: FreeDailyRequests) {
        val now = clock()
        val nextUtcMidnight = (now / DAY_MS + 1) * DAY_MS
        edit(provider) {
            it.copy(requestsLeft = free.remaining, requestsLimit = free.limit, requestsResetAt = nextUtcMidnight, countedLocally = true)
        }
    }

    /** Forgets a provider's request counts (OpenRouter on a paid model, which has no daily cap). */
    fun clearRequests(provider: ProviderId) = edit(provider) {
        it.copy(requestsLeft = null, requestsLimit = null, requestsResetAt = null, countedLocally = false)
    }

    private fun reachedProvider(r: ProviderResult) = r is ProviderResult.Success || (r as ProviderResult.Failure).httpStatus != null

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
