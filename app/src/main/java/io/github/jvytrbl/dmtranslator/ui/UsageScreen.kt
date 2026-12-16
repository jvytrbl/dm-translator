package io.github.jvytrbl.dmtranslator.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jvytrbl.dmtranslator.core.config.BudgetConfig
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.usage.BudgetState
import io.github.jvytrbl.dmtranslator.core.usage.DayUsage
import io.github.jvytrbl.dmtranslator.settings.AppSettings
import io.github.jvytrbl.dmtranslator.ui.theme.Dm
import io.github.jvytrbl.dmtranslator.ui.theme.DmType
import io.github.jvytrbl.dmtranslator.ui.theme.tint
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun UsageScreen(s: AppSettings, vm: SettingsViewModel) {
    val days by vm.usage.collectAsStateWithLifecycle()
    val budget by vm.budget.collectAsStateWithLifecycle()
    val today = LocalDate.now()
    val todays = days.filter { it.day == today.toString() }
    val total = todays.sumOf { it.total }
    val limit = s.dailyTokenLimit
    // One order everywhere (bar, legend, chart): the main translator first, then the line.
    val order = (s.inLine() + ProviderId.entries).distinct()
    val todaysInOrder = order.mapNotNull { p -> todays.firstOrNull { it.provider == p } }

    Brand()
    ScreenTitle("Usage")

    GroupLabel("Today", n = 1, end = if (limit > 0) "budget ${compact(limit)}" else "no budget")
    Row(verticalAlignment = Alignment.Bottom) {
        Text(compact(total), style = DmType.Big, color = Dm.Text)
        Text("  tokens", style = DmType.Body, color = Dm.Muted, modifier = Modifier.padding(bottom = 2.dp))
    }
    val whole = if (limit > 0) maxOf(limit, total) else total.coerceAtLeast(1)
    StackedMeter(
        todaysInOrder.map { it.provider.tint() to it.total.toFloat() / whole },
        Modifier.padding(top = 14.dp, bottom = 12.dp),
    )
    BudgetNote(budget, vm::keepGoingToday)

    if (todays.isEmpty()) {
        Hint("No requests yet today.")
    } else {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            todaysInOrder.forEach { d ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ProviderDot(d.provider)
                    Spacer(Modifier.width(7.dp))
                    Text("${d.provider.label()} ${compact(d.total)}", style = DmType.Small, color = Dm.Muted)
                }
            }
        }
        Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            todaysInOrder.forEach { d ->
                val each = if (d.requests > 0) " · about ${compact(d.total / d.requests)} each" else ""
                Hint(
                    "${d.provider.label()}: ${d.requests} ${if (d.requests == 1L) "request" else "requests"}$each. " +
                        "Sent ${compact(d.input)}, answers ${compact(d.output)}, thinking ${compact(d.thinking)}.",
                    style = DmType.Tiny,
                )
            }
        }
    }

    Spacer(Modifier.height(30.dp))
    GroupLabel("Last 7 days", n = 2)
    WeekBars(days, today, order)

    Spacer(Modifier.height(28.dp))
    GroupLabel("Daily budget", n = 3)
    val choices = BudgetConfig().choices
    Segmented(choices, limit.takeIf { it in choices } ?: choices.first(), { if (it == 0L) "Off" else compact(it) }, vm::setDailyLimit)
    Hint("A warning shows at 80%. At 100% translating pauses until midnight; you can keep going for the day.", Modifier.padding(top = 10.dp))

    if (days.isNotEmpty()) QuietButton("Reset counts", onClick = vm::clearUsage)
}

@Composable
private fun BudgetNote(budget: BudgetState, onKeepGoing: () -> Unit) {
    when (budget) {
        is BudgetState.Warning -> Text("Past 80% of today's budget.", style = DmType.Small, color = Dm.Amber, modifier = Modifier.padding(bottom = 12.dp))
        is BudgetState.Reached -> Row(Modifier.padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Paused until midnight.", style = DmType.Small, color = Dm.Amber, modifier = Modifier.weight(1f))
            QuietButton("Keep going today", onClick = onKeepGoing, color = Dm.Accent)
        }
        is BudgetState.Overridden -> Hint("Over the budget; you chose to keep going today.", Modifier.padding(bottom = 12.dp))
        else -> Unit
    }
}

/** Tokens per day, stacked by translator. Past days dimmed, today full colour. */
@Composable
private fun WeekBars(days: List<DayUsage>, today: LocalDate, order: List<ProviderId>) {
    val week = (6 downTo 0).map { today.minusDays(it.toLong()) }
    val perDay = week.map { d -> order.map { p -> p to (days.firstOrNull { it.day == d.toString() && it.provider == p }?.total ?: 0L) } }
    val max = perDay.maxOf { day -> day.sumOf { it.second } }
    if (max == 0L) {
        Hint("No requests in the last 7 days.")
        return
    }
    val summary = week.zip(perDay).joinToString { (d, parts) -> "${label(d, today)} ${compact(parts.sumOf { it.second })}" }
    Canvas(Modifier.fillMaxWidth().height(96.dp).semantics { contentDescription = "Tokens per day: $summary" }) {
        val gap = 12.dp.toPx()
        val w = (size.width - gap * 6) / 7
        val seam = 2.dp.toPx()
        perDay.forEachIndexed { i, parts ->
            var y = size.height
            val alpha = if (i == 6) 1f else 0.45f
            parts.filter { it.second > 0 }.forEach { (p, v) ->
                val h = (v.toFloat() / max) * size.height
                drawRoundRect(p.tint().copy(alpha = alpha), Offset(i * (w + gap), y - h), Size(w, (h - seam).coerceAtLeast(1f)), CornerRadius(3.dp.toPx()))
                y -= h
            }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        week.forEach { d ->
            Text(label(d, today), style = DmType.Tag.copy(fontWeight = DmType.Body.fontWeight), color = Dm.Muted, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        }
    }
}

private fun label(d: LocalDate, today: LocalDate): String =
    if (d == today) "Today" else d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
