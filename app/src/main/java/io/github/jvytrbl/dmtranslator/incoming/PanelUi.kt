package io.github.jvytrbl.dmtranslator.incoming

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import io.github.jvytrbl.dmtranslator.core.incoming.CompareState
import io.github.jvytrbl.dmtranslator.core.incoming.EntryState
import io.github.jvytrbl.dmtranslator.core.incoming.FeedEntry
import io.github.jvytrbl.dmtranslator.core.translate.FailureReason
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.core.validate.SoftFlag
import io.github.jvytrbl.dmtranslator.outgoing.ErrorBody
import io.github.jvytrbl.dmtranslator.outgoing.Note
import io.github.jvytrbl.dmtranslator.outgoing.OutgoingUiState
import io.github.jvytrbl.dmtranslator.outgoing.ReadyBody
import io.github.jvytrbl.dmtranslator.outgoing.Working
import io.github.jvytrbl.dmtranslator.outgoing.seconds

private val Amber = Color(0xFFFFCF5C)
private val AmberBg = Color(0xFF4A3A12)

private fun TargetLang.label() = if (this == TargetLang.GULF_ARABIC) "Gulf Arabic" else "中文"

/** Subtitle bar: one message at a time, newest by default; ‹ › step through the last ten. */
@Composable
fun Panel(entries: List<FeedEntry>, paused: Boolean, collapsed: Boolean, reply: ReplyState, actions: PanelActions) {
    if (collapsed) {
        Bubble(paused, actions)
        return
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 8.dp)) {
            when (reply) {
                is ReplyState.Active -> ReplySection(reply, actions)
                is ReplyState.Message -> {
                    TopRow(null, paused, actions)
                    MessageSection(reply.notice, actions)
                }
                ReplyState.Idle -> Subtitles(entries, paused, actions)
            }
        }
    }
}

@Composable
private fun Bubble(paused: Boolean, actions: PanelActions) {
    Surface(
        modifier = Modifier
            .padding(4.dp)
            .size(52.dp)
            .pointerInput(Unit) { detectDragGestures { change, amount -> change.consume(); actions.drag(amount.x, amount.y) } }
            .clickable(onClick = actions::toggleCollapse),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.primaryContainer,
        shadowElevation = 6.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(if (paused) "⏸" else "文", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
        }
    }
}

/** ‹ n of N › on the left; pause and hide on the right. */
@Composable
private fun TopRow(nav: Nav?, paused: Boolean, actions: PanelActions) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (nav != null && nav.total > 0) {
            SmallButton("‹", enabled = nav.index > 0) { nav.go(nav.index - 1) }
            Text("${nav.index + 1} of ${nav.total}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SmallButton("›", enabled = nav.index < nav.total - 1) { nav.go(nav.index + 1) }
        }
        Spacer(Modifier.weight(1f))
        SmallButton(if (paused) "▶" else "⏸", onClick = actions::togglePause)
        SmallButton("—", onClick = actions::toggleCollapse)
    }
}

@Composable
private fun SmallButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick = onClick, enabled = enabled, contentPadding = ButtonDefaults.TextButtonWithIconContentPadding) {
        Text(text, style = MaterialTheme.typography.titleSmall)
    }
}

private class Nav(val index: Int, val total: Int, val go: (Int) -> Unit)

@Composable
private fun Subtitles(entries: List<FeedEntry>, paused: Boolean, actions: PanelActions) {
    // null = follow the newest message; a new message always jumps back to it.
    var browsing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(entries.lastOrNull()?.key) { browsing = null }
    val index = entries.indexOfFirst { it.key == browsing }.takeIf { it >= 0 } ?: entries.lastIndex
    val nav = Nav(index.coerceAtLeast(0), entries.size) { i -> browsing = entries.getOrNull(i)?.key }

    TopRow(nav, paused, actions)
    Column(Modifier.padding(end = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        val entry = entries.getOrNull(index)
        when {
            entry != null -> EntryView(entry, actions)
            paused -> Note("Paused: messages aren't being read or sent for translation.")
            else -> Note("Arabic or Chinese messages in this chat appear here.")
        }
        if (entry == null) {
            Row {
                Spacer(Modifier.weight(1f))
                TranslateButton(actions)
            }
        }
    }
}

@Composable
private fun TranslateButton(actions: PanelActions) {
    Button(onClick = actions::translateReply, contentPadding = ButtonDefaults.TextButtonContentPadding, modifier = Modifier.heightIn(min = 32.dp)) {
        Text("Translate", style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun EntryView(e: FeedEntry, actions: PanelActions) {
    var more by remember(e.key) { mutableStateOf(false) }
    Original(e)
    when (val s = e.state) {
        EntryState.Pending -> {
            Working("Translating…")
            Row { Spacer(Modifier.weight(1f)); TranslateButton(actions) }
        }
        is EntryState.Failed -> {
            Text("Couldn't translate this one", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.error)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Note(s.reason.explain()) }
                TranslateButton(actions)
            }
        }
        is EntryState.Done -> {
            val r = s.result
            Text(r.translation, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            val hasMore = r.slangNotes.isNotEmpty() || s.compare != CompareState.None ||
                SoftFlag.LENGTH_RATIO in r.flags || SoftFlag.NOT_LIKELY_ENGLISH in r.flags
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                r.alternative?.let { alt ->
                    Text(
                        "? or “$alt”",
                        style = MaterialTheme.typography.labelMedium,
                        color = Amber,
                        maxLines = 2,
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .background(AmberBg, RoundedCornerShape(10.dp))
                            .padding(horizontal = 8.dp, vertical = 3.dp),
                    )
                }
                val meta = listOfNotNull(r.tone, s.elapsedMs?.let(::seconds)).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                if (hasMore) {
                    Text(
                        if (more) "⌄ less" else "⌃ more",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.clickable { more = !more }.padding(4.dp),
                    )
                }
                TranslateButton(actions)
            }
            if (more) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 180.dp)
                        .verticalScroll(rememberScrollState())
                        .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                        .padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    r.slangNotes.forEach { Note("• $it") }
                    if (SoftFlag.LENGTH_RATIO in r.flags || SoftFlag.NOT_LIKELY_ENGLISH in r.flags) {
                        Note("⚠ This translation looks unusual; read it with care.")
                    }
                    when (val c = s.compare) {
                        CompareState.None -> Unit
                        CompareState.Pending -> Note("Asking the other provider…")
                        CompareState.Unavailable -> Note("Second opinion not available.")
                        is CompareState.Done -> Note("${c.providerLabel} says: ${c.result.translation}")
                    }
                }
            }
        }
    }
}

@Composable
private fun Original(e: FeedEntry) {
    Text(
        e.original + if (e.truncated) " … (cut: too long)" else "",
        style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Start,
        maxLines = 2,
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ReplySection(reply: ReplyState.Active, actions: PanelActions) {
    Column(
        Modifier.padding(end = 8.dp, top = 6.dp).heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Your reply → ${reply.target.label()}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            val other = if (reply.target == TargetLang.GULF_ARABIC) TargetLang.MANDARIN else TargetLang.GULF_ARABIC
            TextButton(onClick = actions::switchReplyTarget) { Text("Use ${other.label()}") }
        }
        when (val ui = reply.ui) {
            OutgoingUiState.Working -> Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Working("Translating…") }
                TextButton(onClick = actions::closeReply) { Text("Cancel") }
            }
            is OutgoingUiState.Ready -> ReadyBody(ui, onUse = actions::useReply, onCancel = actions::closeReply)
            is OutgoingUiState.Error -> ErrorBody(ui, onClose = actions::closeReply, onOpenSettings = actions::openSettings)
        }
    }
}

@Composable
private fun MessageSection(notice: Notice, actions: PanelActions) {
    val text = when (notice) {
        Notice.NO_DRAFT -> "Type your reply in Instagram's message box first, then tap Translate."
        Notice.REPLACED -> "Done: your message box now has the translation. Check it, then press Send."
        Notice.COPIED -> "Instagram didn't accept the change, so the translation was copied. Long-press the message box and tap Paste."
        Notice.DRAFT_CHANGED -> "Your message changed after it was translated, so nothing was replaced. Tap Translate again."
    }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(end = 4.dp)) {
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        TextButton(onClick = actions::closeReply) { Text("OK") }
    }
}

private fun FailureReason.explain(): String = when (this) {
    is FailureReason.Validation -> "The answer didn't pass the safety checks, so it's hidden. Retrying automatically."
    is FailureReason.Provider -> when (error) {
        ProviderError.RATE_LIMITED -> "Free-tier limit reached (too many requests). Retrying automatically."
        ProviderError.NETWORK, ProviderError.TIMEOUT -> "No connection, or the service was too slow. Retrying automatically."
        ProviderError.AUTH -> "The API key was rejected. Check it in DM Translator settings."
        ProviderError.NOT_CONFIGURED -> "No API key available. Open DM Translator and save your key."
        ProviderError.SERVER -> "The translation service had a problem. Retrying automatically."
        ProviderError.BLOCKED -> "The service refused this message."
        ProviderError.BAD_REQUEST, ProviderError.NOT_FOUND, ProviderError.EMPTY_RESPONSE,
        ProviderError.MALFORMED_ENVELOPE -> "The request failed (${error.name.lowercase()}). Retrying automatically."
    }
}
