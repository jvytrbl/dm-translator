package io.github.jvytrbl.dmtranslator.core.usage

import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.TokenUsage

/** Request and token totals for one provider on one day ([day] is an ISO date, yyyy-MM-dd). Numbers only. */
data class DayUsage(
    val day: String,
    val provider: ProviderId,
    val requests: Long,
    val input: Long,
    val output: Long,
    val thinking: Long,
) {
    val total: Long get() = input + output + thinking
}

/**
 * Daily usage totals, kept for the last [KEEP_DAYS] days and stored as plain text lines:
 * `day,PROVIDER,requests,input,output,thinking`. Malformed lines are dropped when read.
 */
object UsageLedger {
    const val KEEP_DAYS = 7
    private val DAY = Regex("""^\d{4}-\d{2}-\d{2}$""")

    fun decode(text: String?): List<DayUsage> = text.orEmpty().lineSequence().mapNotNull { line ->
        val f = line.split(',')
        if (f.size != 6 || !DAY.matches(f[0])) return@mapNotNull null
        val provider = ProviderId.entries.firstOrNull { it.name == f[1] } ?: return@mapNotNull null
        val n = f.drop(2).map { it.toLongOrNull()?.takeIf { v -> v >= 0 } ?: return@mapNotNull null }
        DayUsage(f[0], provider, n[0], n[1], n[2], n[3])
    }.toList()

    fun encode(days: List<DayUsage>): String =
        days.joinToString("\n") { "${it.day},${it.provider.name},${it.requests},${it.input},${it.output},${it.thinking}" }

    /** Adds one request (and its tokens, if reported) to [day], then keeps only the newest [keepDays] days. */
    fun add(days: List<DayUsage>, day: String, provider: ProviderId, usage: TokenUsage?, keepDays: Int = KEEP_DAYS): List<DayUsage> {
        require(DAY.matches(day)) { "bad day format" }
        val current = days.firstOrNull { it.day == day && it.provider == provider } ?: DayUsage(day, provider, 0, 0, 0, 0)
        val updated = current.copy(
            requests = current.requests + 1,
            input = current.input + (usage?.input ?: 0),
            output = current.output + (usage?.output ?: 0),
            thinking = current.thinking + (usage?.thinking ?: 0),
        )
        val merged = days.filterNot { it.day == day && it.provider == provider } + updated
        val keep = merged.map { it.day }.distinct().sortedDescending().take(keepDays).toSet()
        return merged.filter { it.day in keep }.sortedWith(compareByDescending<DayUsage> { it.day }.thenBy { it.provider })
    }
}
