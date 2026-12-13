package io.github.jvytrbl.dmtranslator.core.translate

/**
 * Quota numbers from Groq's rate-limit response headers (console.groq.com/docs/rate-limits):
 * x-ratelimit-remaining-requests (requests left today), x-ratelimit-remaining-tokens (tokens left
 * this minute), and x-ratelimit-reset-requests / x-ratelimit-reset-tokens (time until each refills,
 * e.g. "2m59.56s"). The x-ratelimit-limit-* totals are read when present, to show "left of total".
 * Numbers only; any header that is missing or unreadable stays null.
 */
data class RateHeaders(
    val requestsLeft: Long? = null,
    val requestsLimit: Long? = null,
    val requestsResetMs: Long? = null,
    val tokensLeft: Long? = null,
    val tokensLimit: Long? = null,
    val tokensResetMs: Long? = null,
) {
    companion object {
        private const val MAX_RESET_MS = 48L * 60 * 60 * 1000
        private val PART = Regex("""(\d+(?:\.\d+)?)(ms|h|m|s)""")

        fun parse(header: (String) -> String?): RateHeaders? {
            fun count(name: String) = header(name)?.trim()?.toLongOrNull()?.takeIf { it >= 0 }
            val r = RateHeaders(
                requestsLeft = count("x-ratelimit-remaining-requests"),
                requestsLimit = count("x-ratelimit-limit-requests"),
                requestsResetMs = header("x-ratelimit-reset-requests")?.let(::durationMs),
                tokensLeft = count("x-ratelimit-remaining-tokens"),
                tokensLimit = count("x-ratelimit-limit-tokens"),
                tokensResetMs = header("x-ratelimit-reset-tokens")?.let(::durationMs),
            )
            return r.takeUnless { it == RateHeaders() }
        }

        /** "2m59.56s", "7.66s", "1h2m", "450ms" or plain seconds ("12") to milliseconds; null if unreadable. */
        fun durationMs(text: String): Long? {
            val t = text.trim()
            if (t.isEmpty() || t.length > 32) return null
            t.toDoubleOrNull()?.let { return (it * 1000).toLong().takeIf { ms -> ms in 0..MAX_RESET_MS } }
            var rest = t
            var total = 0.0
            while (rest.isNotEmpty()) {
                val m = PART.matchAt(rest, 0) ?: return null
                val n = m.groupValues[1].toDouble()
                total += when (m.groupValues[2]) {
                    "h" -> n * 3_600_000
                    "m" -> n * 60_000
                    "s" -> n * 1000
                    else -> n
                }
                rest = rest.substring(m.value.length)
            }
            return total.toLong().takeIf { it in 0..MAX_RESET_MS }
        }
    }
}
