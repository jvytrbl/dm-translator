package io.github.jvytrbl.dmtranslator.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.usage.ProviderQuota
import io.github.jvytrbl.dmtranslator.core.usage.QuotaLevel
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Traffic-light colours, shared with the panel's dots. */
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

/** Which providers are rate limited or close to it. Only providers with a saved key are listed. */
@Composable
internal fun RateLimitCard(quota: Map<ProviderId, ProviderQuota>, providers: List<ProviderId>) {
    if (providers.isEmpty()) return
    val now = tickingNow()
    Section("Rate limits") {
        providers.forEach { id -> QuotaRow(id, quota[id] ?: ProviderQuota(), now) }
        Text(
            "Green: fine · yellow: under 20% left · red: rate limited, skipped until it cools down. " +
                "When one is red, the next working provider translates instead.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun QuotaRow(id: ProviderId, q: ProviderQuota, now: Long) {
    val level = q.level(now)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            QuotaDot(level)
            Text(id.label(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text(level.word(), style = MaterialTheme.typography.labelMedium, color = level.color())
        }
        Column(Modifier.padding(start = 18.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            quotaLines(id, q, now).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

private fun QuotaLevel.word(): String = when (this) {
    QuotaLevel.OK -> "OK"
    QuotaLevel.LOW -> "Almost limited"
    QuotaLevel.LIMITED -> "Rate limited"
    QuotaLevel.UNKNOWN -> "No data yet"
}

/** The detail lines for one provider. Numbers and times only. */
internal fun quotaLines(id: ProviderId, q: ProviderQuota, now: Long): List<String> {
    val lines = ArrayList<String>()
    if (q.coolingDown(now)) lines += "Skipped until ${clock(q.coolingUntil!!)} (got \"too many requests\" at ${clock(q.lastLimitedAt ?: now)})"
    q.requestsLeftNow(now)?.let { left ->
        val total = q.requestsLimit?.let { " of ${num(it)}" }.orEmpty()
        val reset = q.requestsResetAt?.let { " · refills ${clock(it)}" }.orEmpty()
        val counted = if (q.countedLocally) " (counted on this phone since the last check)" else ""
        lines += "Requests left today: ${num(left)}$total$reset$counted"
    }
    q.tokensLeftNow(now)?.let { left ->
        val total = q.tokensLimit?.let { " of ${num(it)}" }.orEmpty()
        lines += "Tokens left this minute: ${num(left)}$total"
    }
    if (lines.isEmpty() || (q.requestsLeftNow(now) == null && q.tokensLeftNow(now) == null)) {
        lines += when (id) {
            ProviderId.GEMINI -> "Gemini doesn't say how much is left; it turns red when it answers \"too many requests\"."
            ProviderId.GROQ -> "Numbers appear after the next Groq request."
            ProviderId.OPENROUTER -> "Checked when you open this page or tap Test connection."
            ProviderId.MISTRAL -> "Mistral doesn't say how much is left; it turns red when it answers \"too many requests\"."
        }
    }
    return lines
}

private val TIME = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

private fun clock(ms: Long): String = TIME.format(Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()))

private fun num(n: Long): String = NumberFormat.getIntegerInstance(Locale.US).format(n)
