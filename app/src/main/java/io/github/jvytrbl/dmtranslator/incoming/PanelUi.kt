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
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.jvytrbl.dmtranslator.core.incoming.CompareState
import io.github.jvytrbl.dmtranslator.core.incoming.DetailsState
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
import kotlinx.coroutines.delay

private val Amber = Color(0xFFFFCF5C)
private val AmberBg = Color(0xFF4A3A12)

private fun TargetLang.label() = if (this == TargetLang.GULF_ARABIC) "Gulf Arabic" else "中文"

/** Slim subtitle bar under the chat header: one message at a time, newest by default. */
@Composable
fun Panel(entries: List<FeedEntry>, paused: Boolean, collapsed: Boolean, reply: ReplyState, actions: PanelActions) {
    if (collapsed) {
        Bubble(paused, actions)
        return
    }
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            when (reply) {
                is ReplyState.Active -> ReplySection(reply, actions)
                is ReplyState.Message -> MessageSection(reply.notice, actions)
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
            .size(48.dp)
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

/** Compact tap target (36 dp) for the bar's small controls. */
@Composable
private fun Mini(text: String, enabled: Boolean = true, color: Color = MaterialTheme.colorScheme.primary, onClick: () -> Unit) {
    Box(
        Modifier
            .sizeIn(minWidth = 32.dp, minHeight = 32.dp)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (enabled) color else color.copy(alpha = 0.35f))
    }
}

@Composable
private fun Subtitles(entries: List<FeedEntry>, paused: Boolean, actions: PanelActions) {
    // null = follow the newest message; a new message always jumps back to it.
    var browsing by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(entries.lastOrNull()?.key) { browsing = null }
    val index = entries.indexOfFirst { it.key == browsing }.takeIf { it >= 0 } ?: entries.lastIndex
    val entry = entries.getOrNull(index)

    // Line 1: ‹ n/N › · original (dim) · ⏸ —
    Row(verticalAlignment = Alignment.CenterVertically) {
        if (entries.isNotEmpty()) {
            Mini("‹", enabled = index > 0) { browsing = entries[index - 1].key }
            Text("${index + 1}/${entries.size}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Mini("›", enabled = index < entries.lastIndex) { browsing = entries[index + 1].key }
        }
        Text(
            entry?.let { it.original + if (it.truncated) " … (cut)" else "" }
                ?: if (paused) "Paused" else "Arabic or Chinese messages appear here",
            style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Content),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
        )
        Mini(if (paused) "▶" else "⏸", onClick = actions::togglePause)
        Mini("—", onClick = actions::toggleCollapse)
    }
    // Line 2: the translation (big) + Translate
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) {
            when (val s = entry?.state) {
                null -> Note(if (paused) "Not reading messages until you tap ▶." else "Open a chat with Arabic or Chinese messages.")
                EntryState.Pending -> PendingTimer(entry.key)
                is EntryState.Failed -> Text("Couldn't translate this one", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.error)
                is EntryState.Done -> Text(s.result.translation, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(8.dp))
        Button(
            onClick = actions::translateReply,
            contentPadding = ButtonDefaults.TextButtonContentPadding,
            modifier = Modifier.heightIn(min = 32.dp),
        ) { Text("Translate", style = MaterialTheme.typography.labelMedium) }
    }
    // Line 3 (only when there's something): unclear tag · tone · time · more
    when (val s = entry?.state) {
        is EntryState.Failed -> Note(s.reason.explain())
        is EntryState.Done -> DoneDetails(entry.key, s, actions)
        else -> Unit
    }
}

@Composable
private fun PendingTimer(key: String) {
    var secs by remember(key) { mutableIntStateOf(0) }
    LaunchedEffect(key) {
        while (true) {
            delay(1_000)
            secs++
        }
    }
    Working(if (secs < 2) "Translating…" else "Translating… $secs s")
}

@Composable
private fun DoneDetails(key: String, s: EntryState.Done, actions: PanelActions) {
    val r = s.result
    var open by remember(key) { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        r.alternative?.let { alt ->
            Text(
                "? or “$alt”",
                style = MaterialTheme.typography.labelMedium,
                color = Amber,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .background(AmberBg, RoundedCornerShape(10.dp))
                    .padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
        val meta = listOfNotNull(r.tone, s.elapsedMs?.let(::seconds)).joinToString(" · ")
        if (meta.isNotEmpty()) Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.weight(1f))
        Mini(if (open) "⌄ less" else "⌃ more") {
            open = !open
            if (open) actions.requestDetails(key)
        }
    }
    if (open) {
        Column(
            Modifier
                .fillMaxWidth()
                .heightIn(max = 160.dp)
                .verticalScroll(rememberScrollState())
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
                .padding(8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            when (s.details) {
                DetailsState.LOADING, DetailsState.NOT_LOADED -> Working("Getting slang notes…")
                DetailsState.FAILED -> Note("Couldn't get the notes. Tap less, then more, to try again.")
                DetailsState.LOADED -> if (r.slangNotes.isEmpty()) Note("No slang or dialect words in this message.") else r.slangNotes.forEach { Note("• $it") }
            }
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

@Composable
private fun ReplySection(reply: ReplyState.Active, actions: PanelActions) {
    Column(
        Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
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
    Row(verticalAlignment = Alignment.CenterVertically) {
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
        ProviderError.UNEXPECTED -> "Something went wrong in the app. Retrying automatically."
        ProviderError.SERVER -> "The translation service had a problem. Retrying automatically."
        ProviderError.BLOCKED -> "The service refused this message."
        ProviderError.BAD_REQUEST, ProviderError.NOT_FOUND, ProviderError.EMPTY_RESPONSE,
        ProviderError.MALFORMED_ENVELOPE -> "The request failed (${error.name.lowercase()}). Retrying automatically."
    }
}
