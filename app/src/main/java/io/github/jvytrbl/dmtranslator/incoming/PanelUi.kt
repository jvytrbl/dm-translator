package io.github.jvytrbl.dmtranslator.incoming

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.jvytrbl.dmtranslator.core.incoming.CompareState
import io.github.jvytrbl.dmtranslator.core.incoming.EntryState
import io.github.jvytrbl.dmtranslator.core.incoming.FeedEntry
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.core.validate.SoftFlag
import io.github.jvytrbl.dmtranslator.outgoing.ErrorBody
import io.github.jvytrbl.dmtranslator.outgoing.Note
import io.github.jvytrbl.dmtranslator.outgoing.OutgoingUiState
import io.github.jvytrbl.dmtranslator.outgoing.ReadyBody
import io.github.jvytrbl.dmtranslator.outgoing.Working

private fun Modifier.draggable(actions: PanelActions) = pointerInput(Unit) {
    detectDragGestures { change, amount ->
        change.consume()
        actions.drag(amount.x, amount.y)
    }
}

private fun TargetLang.label() = if (this == TargetLang.GULF_ARABIC) "Gulf Arabic" else "中文"

@Composable
fun Panel(entries: List<FeedEntry>, paused: Boolean, collapsed: Boolean, reply: ReplyState, actions: PanelActions) {
    if (collapsed) {
        Surface(
            modifier = Modifier.padding(4.dp).size(52.dp).draggable(actions).clickable(onClick = actions::toggleCollapse),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            shadowElevation = 6.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(if (paused) "⏸" else "文", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        return
    }
    Card(
        modifier = Modifier.padding(4.dp).width(OverlayWindow.PANEL_WIDTH_DP.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 6.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().draggable(actions).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("DM Translator", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            TextButton(onClick = actions::togglePause) { Text(if (paused) "▶ Resume" else "⏸ Pause") }
            TextButton(onClick = actions::toggleCollapse) { Text("—") }
        }
        HorizontalDivider()
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (reply) {
                is ReplyState.Active -> ReplySection(reply, actions)
                is ReplyState.Message -> {
                    MessageSection(reply.notice, actions)
                    Feed(entries, paused)
                    ReplyButton(actions)
                }
                ReplyState.Idle -> {
                    Feed(entries, paused)
                    ReplyButton(actions)
                }
            }
        }
    }
}

@Composable
private fun ReplyButton(actions: PanelActions) {
    Button(onClick = actions::translateReply, modifier = Modifier.fillMaxWidth()) { Text("Translate my reply") }
}

@Composable
private fun Feed(entries: List<FeedEntry>, paused: Boolean) {
    if (paused) Note("Paused: messages aren't being read or sent for translation.")
    if (entries.isEmpty()) {
        if (!paused) Note("Arabic or Chinese messages in an open chat appear here.")
        return
    }
    val listState = rememberLazyListState()
    LaunchedEffect(entries.size) { listState.scrollToItem((entries.size - 1).coerceAtLeast(0)) }
    LazyColumn(
        state = listState,
        modifier = Modifier.heightIn(max = 320.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        items(entries, key = { it.key }) { EntryRow(it) }
    }
}

@Composable
private fun EntryRow(e: FeedEntry) {
    var showAlt by remember(e.key) { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(10.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        when (val s = e.state) {
            EntryState.Pending -> {
                Original(e)
                Working("Translating…")
            }
            is EntryState.Failed -> {
                Text("Couldn't translate", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                Original(e)
            }
            is EntryState.Done -> {
                val r = s.result
                Row(verticalAlignment = Alignment.Top) {
                    Text(r.translation, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    r.tone?.let { Chip(it) }
                    if (r.ambiguous) {
                        Text(
                            "?",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.clickable { showAlt = !showAlt }.padding(horizontal = 6.dp),
                        )
                    }
                }
                Original(e)
                r.slangNotes.forEach { Note("• $it") }
                if (r.ambiguous && showAlt) r.alternative?.let { Note("Could also mean: $it") }
                if (r.ambiguous && !showAlt) Note("Unclear meaning: tap ? to see the other reading.")
                if (SoftFlag.LENGTH_RATIO in r.flags || SoftFlag.NOT_LIKELY_ENGLISH in r.flags) Note("⚠ This translation looks unusual; read it with care.")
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

@Composable
private fun Original(e: FeedEntry) {
    Text(
        e.original + if (e.truncated) " … (cut: message too long)" else "",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 4,
    )
}

@Composable
private fun Chip(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier
            .padding(start = 6.dp)
            .background(MaterialTheme.colorScheme.secondaryContainer, RoundedCornerShape(8.dp))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}

@Composable
private fun ReplySection(reply: ReplyState.Active, actions: PanelActions) {
    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Your reply → ${reply.target.label()}", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
            val other = if (reply.target == TargetLang.GULF_ARABIC) TargetLang.MANDARIN else TargetLang.GULF_ARABIC
            TextButton(onClick = actions::switchReplyTarget) { Text("Use ${other.label()}") }
        }
        when (val ui = reply.ui) {
            OutgoingUiState.Working -> {
                Working("Translating…")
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
        Notice.NO_DRAFT -> "Type your reply in Instagram's message box first, then tap Translate my reply."
        Notice.REPLACED -> "Done: your message box now has the translation. Check it, then press Send."
        Notice.COPIED -> "Instagram didn't accept the change, so the translation was copied. Long-press the message box and tap Paste."
        Notice.DRAFT_CHANGED -> "Your message changed after it was translated, so nothing was replaced. Tap Translate my reply again."
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        TextButton(onClick = actions::closeReply) { Text("OK") }
    }
}
