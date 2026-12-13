package io.github.jvytrbl.dmtranslator.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.jvytrbl.dmtranslator.core.config.BudgetConfig
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.usage.BudgetState
import io.github.jvytrbl.dmtranslator.core.usage.DayUsage
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Requests and tokens per provider: today in detail, then the last 7 days. Counts only. */
@Composable
internal fun UsageCard(days: List<DayUsage>, budget: BudgetState, limit: Long, vm: SettingsViewModel) {
    val today = LocalDate.now().toString()
    Section("Usage today") {
        BudgetLine(budget, onKeepGoing = vm::keepGoingToday)
        val todays = days.filter { it.day == today }
        if (todays.isEmpty()) {
            Text("No requests yet today.", style = MaterialTheme.typography.bodyMedium)
        } else {
            todays.forEach { TodayRow(it) }
        }
        if (days.any { it.day != today }) {
            Spacer(Modifier.height(4.dp))
            HorizontalDivider()
            Text("Last 7 days", style = MaterialTheme.typography.labelLarge)
            WeekTable(days)
        }
        Text(
            "Counted from what each provider reports for every request (sent + answer + thinking). " +
                "Your free limits are shown in Google AI Studio and the Groq console.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text("Daily budget", style = MaterialTheme.typography.labelLarge)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val choices = BudgetConfig().choices
            choices.forEachIndexed { i, c ->
                SegmentedButton(
                    selected = limit == c,
                    onClick = { vm.setDailyLimit(c) },
                    shape = SegmentedButtonDefaults.itemShape(i, choices.size),
                ) { Text(if (c == 0L) "Off" else compact(c), maxLines = 1) }
            }
        }
        Text(
            "A warning shows on the card at 80%. At 100% translating pauses until midnight; you can keep going for the day.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (days.isNotEmpty()) TextButton(onClick = vm::clearUsage) { Text("Reset counts") }
    }
}

@Composable
private fun BudgetLine(budget: BudgetState, onKeepGoing: () -> Unit) {
    val (used, limit) = when (budget) {
        BudgetState.Off -> return
        is BudgetState.Ok -> budget.used to budget.limit
        is BudgetState.Warning -> budget.used to budget.limit
        is BudgetState.Reached -> budget.used to budget.limit
        is BudgetState.Overridden -> budget.used to budget.limit
    }
    val warn = budget is BudgetState.Warning || budget is BudgetState.Reached || budget is BudgetState.Overridden
    Text(
        "${compact(used)} of ${compact(limit)} tokens today (${used * 100 / limit}%)",
        style = MaterialTheme.typography.bodyMedium,
    )
    LinearProgressIndicator(
        progress = { (used.toFloat() / limit).coerceIn(0f, 1f) },
        modifier = Modifier.fillMaxWidth(),
        color = if (warn) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
    )
    when (budget) {
        is BudgetState.Reached -> Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Paused until midnight.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            TextButton(onClick = onKeepGoing) { Text("Keep going today") }
        }
        is BudgetState.Overridden -> Text("Over the limit; you chose to keep going today.", style = MaterialTheme.typography.bodySmall)
        else -> Unit
    }
}

@Composable
private fun TodayRow(d: DayUsage) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(d.provider.label(), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            Text("${compact(d.total)} tokens", style = MaterialTheme.typography.titleSmall)
        }
        val perRequest = if (d.requests > 0) " · about ${compact(d.total / d.requests)} each" else ""
        Text(
            "${d.requests} ${if (d.requests == 1L) "request" else "requests"}$perRequest",
            style = MaterialTheme.typography.bodySmall,
        )
        Text(
            "sent ${compact(d.input)} · answers ${compact(d.output)} · thinking ${compact(d.thinking)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun WeekTable(days: List<DayUsage>) {
    // Only providers used this week, so four columns never squeeze the table.
    val providers = ProviderId.entries.filter { p -> days.any { it.provider == p } }.ifEmpty { listOf(ProviderId.GEMINI) }
    Row {
        Text("Day", style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
        providers.forEach {
            Text(it.label(), style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.End, modifier = Modifier.width(96.dp))
        }
    }
    days.map { it.day }.distinct().sortedDescending().forEach { day ->
        Row {
            Text(dayLabel(day), style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            providers.forEach { p ->
                val d = days.firstOrNull { it.day == day && it.provider == p }
                Text(
                    d?.let { "${compact(it.total)} (${it.requests})" } ?: "–",
                    style = MaterialTheme.typography.bodySmall,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(96.dp),
                )
            }
        }
    }
    Text("tokens (requests)", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private val DAY_FORMAT = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)

private fun dayLabel(day: String): String =
    runCatching { LocalDate.parse(day) }.getOrNull()?.let {
        if (it == LocalDate.now()) "Today" else it.format(DAY_FORMAT)
    } ?: day

/** 950 → "950", 1234 → "1.2k", 31200 → "31.2k", 1200000 → "1.2M". */
internal fun compact(n: Long): String = when {
    n < 1_000 -> n.toString()
    n < 1_000_000 -> String.format(Locale.US, "%.1fk", n / 1_000.0).replace(".0k", "k")
    else -> String.format(Locale.US, "%.1fM", n / 1_000_000.0).replace(".0M", "M")
}
