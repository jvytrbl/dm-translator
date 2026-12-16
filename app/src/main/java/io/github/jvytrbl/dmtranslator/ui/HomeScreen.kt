package io.github.jvytrbl.dmtranslator.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.usage.BudgetState
import io.github.jvytrbl.dmtranslator.core.usage.ProviderQuota
import io.github.jvytrbl.dmtranslator.core.usage.QuotaLevel
import io.github.jvytrbl.dmtranslator.settings.AppSettings
import io.github.jvytrbl.dmtranslator.ui.theme.Dm
import io.github.jvytrbl.dmtranslator.ui.theme.DmType
import io.github.jvytrbl.dmtranslator.ui.theme.tint
import java.time.LocalDate
import kotlin.math.ceil

@Composable
fun HomeScreen(s: AppSettings, vm: SettingsViewModel, nav: Nav) {
    val quota by vm.quota.collectAsStateWithLifecycle()
    val usage by vm.usage.collectAsStateWithLifecycle()
    val budget by vm.budget.collectAsStateWithLifecycle()
    val now = tickingNow(5_000)
    val serviceOn = rememberServiceEnabled()

    Brand()
    StatusHeader(s, quota, budget, serviceOn, now, nav)

    GroupLabel("Rate limits", end = clock(now), n = 1)
    val keyed = (s.inLine() + ProviderId.entries).distinct().filter { s.hasKey(it) }
    keyed.forEach { id ->
        LimitItem(id, quota[id], now, main = id == s.primary, ready = s.ready(id), paid = s.paid(id), onClick = { nav.openProvider(id) })
    }
    ProviderId.entries.filterNot { s.hasKey(it) }.forEach { id ->
        Row(
            Modifier.fillMaxWidth().clip(Dm.ShapeInner).clickable { nav.openProvider(id) }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProviderDot(id, connected = false)
            Spacer(Modifier.width(9.dp))
            Text("Add ${id.label()}", style = DmType.Small, color = Dm.Muted)
        }
    }

    val today = LocalDate.now().toString()
    val todays = usage.filter { it.day == today }
    HorizontalDivider(Modifier.padding(top = 14.dp), thickness = 1.dp, color = Dm.Text)
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.Bottom) {
        Text(todays.sumOf { it.requests }.toString(), style = DmType.Figure, color = Dm.Text)
        Text("  REQUESTS TODAY", style = DmType.Label, color = Dm.Muted, modifier = Modifier.weight(1f).padding(bottom = 1.dp))
        val tokens = compact(todays.sumOf { it.total })
        Text(
            if (s.dailyTokenLimit > 0) "$tokens of ${compact(s.dailyTokenLimit)} tokens" else "$tokens tokens",
            style = DmType.Small,
            color = Dm.Muted,
            modifier = Modifier.padding(bottom = 1.dp),
        )
    }
}

/** "Ready" and one sentence saying who is translating, or what needs doing. */
@Composable
private fun StatusHeader(
    s: AppSettings,
    quota: Map<ProviderId, ProviderQuota>,
    budget: BudgetState,
    serviceOn: Boolean,
    now: Long,
    nav: Nav,
) {
    val active = s.inLine().filter { s.ready(it) }
    val working = active.filterNot { quota[it]?.coolingDown(now) == true }
    val bold = SpanStyle(color = Dm.Text, fontWeight = FontWeight.Bold)

    data class Status(val word: String, val color: Color, val action: (() -> Unit)?, val text: androidx.compose.ui.text.AnnotatedString)

    val st = when {
        active.isEmpty() -> Status("Add a key", Dm.Amber, { nav.goTo(Tab.TRANSLATORS) }, buildAnnotatedString {
            append("Add a translator key in "); withStyle(bold) { append("Translators") }; append(" to start.")
        })
        !serviceOn -> Status("Set up", Dm.Amber, nav.openSetup, buildAnnotatedString {
            append("Turn on reading Instagram and TikTok. "); withStyle(bold) { append("Open Setup") }
        })
        budget is BudgetState.Reached -> Status("Paused", Dm.Amber, { nav.goTo(Tab.USAGE) }, buildAnnotatedString {
            append("Today's budget is used up. You can keep going in "); withStyle(bold) { append("Usage") }; append(".")
        })
        working.isEmpty() -> Status("Resting", Dm.Red, null, buildAnnotatedString {
            val back = active.mapNotNull { quota[it]?.coolingUntil }.minOrNull()
            append("Every translator is resting.")
            if (back != null) { append(" Back at "); withStyle(bold) { append(clock(back)) }; append(".") }
        })
        else -> Status("Ready", Dm.Green, null, buildAnnotatedString {
            val who = working.first()
            val next = working.getOrNull(1)
            when {
                who == s.primary -> {
                    withStyle(bold) { append(who.label()) }; append(" is translating.")
                    if (next != null) { append(" If it can't, "); withStyle(bold) { append(next.label()) }; append(" takes over.") }
                }
                !s.ready(s.primary) -> {
                    append(s.primary.label() + " needs a model, so "); withStyle(bold) { append(who.label()) }; append(" is translating.")
                }
                else -> {
                    append(s.primary.label() + " is resting, so "); withStyle(bold) { append(who.label()) }; append(" is translating.")
                }
            }
        })
    }

    // The poster: the status word huge, the sentence in mono capitals, the crosshair and «ترجمة».
    PosterBlock(
        Modifier.heightIn(min = 340.dp).padding(bottom = 0.dp)
            .let { m -> st.action?.let { m.clickable(onClickLabel = st.word, onClick = it) } ?: m },
    ) {
        Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 22.dp, bottom = 96.dp)) {
            FitText(st.word.uppercase() + ".", DmType.Display, Dm.Text, maxLines = 2, min = 34.sp)
            Row(Modifier.padding(top = 18.dp), verticalAlignment = Alignment.Top) {
                Box(
                    Modifier.padding(top = 4.dp).size(9.dp)
                        .shadow(8.dp, Dm.ShapeDot, ambientColor = st.color, spotColor = st.color)
                        .clip(Dm.ShapeDot).background(st.color),
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    AnnotatedString(st.text.text.uppercase(), st.text.spanStyles),
                    style = DmType.Meta.copy(fontSize = 12.5.sp),
                    color = Dm.Text.copy(alpha = 0.82f),
                )
            }
        }
        Text(
            "ترجمة",
            style = DmType.Body.copy(fontSize = 54.sp, lineHeight = 60.sp, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Default),
            color = Dm.Ink,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 20.dp, bottom = 10.dp),
        )
        Column(Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Crosshair(Dm.Ink)
            Text(LocalDate.now().year.toString(), style = DmType.Label, color = Dm.Ink, modifier = Modifier.padding(top = 4.dp))
        }
    }
    Spacer(Modifier.height(30.dp))
}

/** One translator on the dashboard: status tag, the main number, the indicator bar, when it resets. */
@Composable
private fun LimitItem(id: ProviderId, q: ProviderQuota?, now: Long, main: Boolean, ready: Boolean, paid: Boolean, onClick: () -> Unit) {
    val quota = q ?: ProviderQuota()
    val level = quota.level(now)
    val cooling = quota.coolingDown(now)
    val left = quota.requestsLeftNow(now)
    val tokens = quota.tokensLeftNow(now)

    Column(Modifier.fillMaxWidth().clip(Dm.ShapeInner).clickable(onClick = onClick).padding(bottom = 22.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProviderDot(id)
            Spacer(Modifier.width(9.dp))
            Text(id.label(), style = DmType.Name, color = Dm.Text)
            if (main) Text("  MAIN", style = DmType.Tag, color = Dm.Accent)
            Spacer(Modifier.weight(1f))
            when {
                !ready -> Tag("Needs a model", TagKind.Warn)
                cooling -> Tag("Resting", TagKind.Bad)
                left == 0L -> Tag("Used up", TagKind.Bad)
                level == QuotaLevel.LOW -> Tag("Almost", TagKind.Warn)
                level == QuotaLevel.OK -> Tag("OK", TagKind.Plain)
                paid -> Tag("Paid", TagKind.Plain)
                else -> Tag("No numbers", TagKind.Plain)
            }
        }

        when {
            !ready -> Hint("Open it and tap Check connection to pick a model.", Modifier.padding(top = 8.dp))
            cooling -> {
                val until = quota.coolingUntil!!
                val start = quota.lastLimitedAt ?: now
                val msLeft = until - now
                Figure(
                    if (msLeft < 60_000) "<1 min" else "${ceil(msLeft / 60_000.0).toInt()} min",
                    "until it's back",
                    "back ${clock(until)}",
                )
                val span = (until - start).coerceAtLeast(1)
                Meter(((now - start).toFloat() / span), id.tint(), cooling = true)
                Foot("Said \"too many requests\" at ${clock(start)}", null)
            }
            left != null -> {
                val free = if (id == ProviderId.OPENROUTER) "free left today" else "left today"
                Figure(num(left), free, quota.requestsLimit?.let { "of ${num(it)}" })
                quota.requestsLimit?.takeIf { it > 0 }?.let { Meter(left.toFloat() / it, id.tint(), warnTick = WarnFraction) }
                val tokLimit = quota.tokensLimit
                if (tokens != null && tokLimit != null && tokLimit > 0) {
                    Meter(tokens.toFloat() / tokLimit, id.tint().copy(alpha = 0.55f), thickness = 3.dp, modifier = Modifier.padding(top = 2.dp))
                }
                val note = when {
                    tokens != null -> "${compact(tokens)}${tokLimit?.let { " of " + compact(it) }.orEmpty()} tokens left this minute"
                    level == QuotaLevel.LOW -> "Below 20%"
                    quota.countedLocally -> "Counted on this phone since the last check"
                    else -> null
                }
                Foot(note, quota.requestsResetAt?.let { (if (id == ProviderId.OPENROUTER) "refills " else "resets ") + clock(it) })
            }
            tokens != null -> {
                val limit = quota.tokensLimit
                Figure(compact(tokens), "tokens left this minute", limit?.let { "of ${compact(it)}" })
                limit?.takeIf { it > 0 }?.let { Meter(tokens.toFloat() / it, id.tint(), warnTick = WarnFraction) }
                Foot(null, quota.tokensResetAt?.let { "resets ${clock(it)}" })
            }
            else -> {
                Spacer(Modifier.height(10.dp))
                Meter(1f, id.tint().copy(alpha = 0.22f))
                Foot(noNumbersReason(id, paid), null)
            }
        }
    }
}

@Composable
private fun Figure(big: String, small: String, end: String?) {
    Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
        Text(big, style = DmType.Figure, color = Dm.Text)
        Text("  $small", style = DmType.Small, color = Dm.Muted, modifier = Modifier.weight(1f).padding(bottom = 2.dp))
        if (end != null) Text(end.uppercase(), style = DmType.Meta, color = Dm.Muted, modifier = Modifier.padding(bottom = 2.dp))
    }
}

@Composable
private fun Foot(start: String?, end: String?) {
    if (start == null && end == null) return
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(start.orEmpty(), style = DmType.Tiny, color = Dm.Muted, modifier = Modifier.weight(1f, fill = false).padding(end = 12.dp))
        if (end != null) Text(end.uppercase(), style = DmType.Meta.copy(fontSize = 10.5.sp), color = Dm.Muted)
    }
}
