package io.github.jvytrbl.dmtranslator.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.jvytrbl.dmtranslator.core.config.QuotaConfig
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.usage.ProviderQuota
import io.github.jvytrbl.dmtranslator.core.usage.QuotaLevel
import kotlinx.coroutines.delay

/** Traffic-light colours for the floating panel's dots (the overlay keeps its own look). */
fun QuotaLevel.color(): Color = when (this) {
    QuotaLevel.OK -> Color(0xFF4CAF50)
    QuotaLevel.LOW -> Color(0xFFFFB300)
    QuotaLevel.LIMITED -> Color(0xFFE5484D)
    QuotaLevel.UNKNOWN -> Color(0xFF8A8F98)
}

@Composable
fun QuotaDot(level: QuotaLevel, size: Int = 10) {
    Box(Modifier.size(size.dp).background(level.color(), CircleShape))
}

/** Wall-clock time, ticking every [everyMs], so cooldowns and resets update while the screen is open. */
@Composable
fun tickingNow(everyMs: Long = 15_000): Long {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(everyMs)
            value = System.currentTimeMillis()
        }
    }
    return now
}

/** The "almost out" line on every indicator bar. */
internal val WarnFraction: Float = QuotaConfig().warnFraction.toFloat()

/** One plain line for a translator's state: lists, the picker menu. */
internal fun statusLine(id: ProviderId, q: ProviderQuota?, now: Long, paid: Boolean = false): String {
    val quota = q ?: ProviderQuota()
    if (quota.coolingDown(now)) return "Resting until ${clock(quota.coolingUntil!!)}"
    if (paid) return "Paid model, uses your credit"
    val left = quota.requestsLeftNow(now)
    if (left != null) {
        val free = if (id == ProviderId.OPENROUTER) " free" else ""
        return quota.requestsLimit?.let { "${num(left)} of ${num(it)}$free left today" } ?: "${num(left)}$free left today"
    }
    val tokens = quota.tokensLeftNow(now)
    if (tokens != null) return "${compact(tokens)} tokens left this minute"
    return "Working. No numbers yet"
}

/** Why there are no numbers, per translator. */
internal fun noNumbersReason(id: ProviderId, paid: Boolean = false): String = if (paid) {
    "Paid model: no daily limit. Each message uses a little of your OpenRouter credit."
} else when (id) {
    ProviderId.GEMINI -> "Gemini doesn't say how much is left. It shows Resting if it says \"too many requests\"."
    ProviderId.MISTRAL -> "Mistral doesn't say how much is left. It shows Resting if it says \"too many requests\"."
    ProviderId.GROQ -> "Numbers appear after the next Groq request."
    ProviderId.OPENROUTER -> "Checked when you open the app or tap Check all connections."
}
