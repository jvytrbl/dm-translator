package io.github.jvytrbl.dmtranslator.incoming

import io.github.jvytrbl.dmtranslator.ui.theme.Dm
import io.github.jvytrbl.dmtranslator.ui.grain
import io.github.jvytrbl.dmtranslator.ui.ArrowCircle
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.graphics.Brush
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import android.view.MotionEvent
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.jvytrbl.dmtranslator.core.incoming.CompareState
import io.github.jvytrbl.dmtranslator.core.incoming.DetailsState
import io.github.jvytrbl.dmtranslator.core.incoming.EntryState
import io.github.jvytrbl.dmtranslator.core.incoming.FeedEntry
import io.github.jvytrbl.dmtranslator.core.translate.Answered
import io.github.jvytrbl.dmtranslator.core.translate.FailureReason
import io.github.jvytrbl.dmtranslator.core.translate.ProviderError
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.core.usage.BudgetState
import io.github.jvytrbl.dmtranslator.core.validate.SoftFlag
import io.github.jvytrbl.dmtranslator.outgoing.ErrorBody
import io.github.jvytrbl.dmtranslator.outgoing.Note
import io.github.jvytrbl.dmtranslator.outgoing.OutgoingUiState
import io.github.jvytrbl.dmtranslator.outgoing.ReadyBody
import io.github.jvytrbl.dmtranslator.outgoing.Working
import io.github.jvytrbl.dmtranslator.outgoing.label
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.usage.QuotaLevel
import io.github.jvytrbl.dmtranslator.ui.QuotaDot
import io.github.jvytrbl.dmtranslator.ui.compact
import io.github.jvytrbl.dmtranslator.ui.label
import io.github.jvytrbl.dmtranslator.ui.tickingNow
import io.github.jvytrbl.dmtranslator.outgoing.seconds
import kotlinx.coroutines.delay
import kotlin.math.hypot

private val Amber = Color(0xFFFFCF5C)
private val AmberBg = Color(0xFF4A3A12)


/**
 * Compact mini-chat card: the original text in a grey bubble, the English in a blue one.
 * [browse] is null in a chat; elsewhere in Instagram the card is read-only (no reply help).
 * [allowSuggest]: false in TikTok, which gets Translate but no reply ideas.
 */
@Composable
fun Panel(
    entries: List<FeedEntry>,
    paused: Boolean,
    collapsed: Boolean,
    reply: ReplyState,
    showPronunciation: Boolean,
    budget: BudgetState,
    actions: PanelActions,
    browse: BrowseInfo? = null,
    allowSuggest: Boolean = true,
    /** Rate-limit light per provider with a key, shown in the ⋯ menu. */
    quota: List<Pair<ProviderId, QuotaLevel>> = emptyList(),
    retry: RetryInfo = RetryInfo(),
) {
    if (collapsed) {
        Bubble(paused, browse?.onScreen ?: 0, actions)
        return
    }
    CompositionLocalProvider(LocalRetry provides retry, LocalPanelActions provides actions) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(4.dp).popIn(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        shadowElevation = 6.dp,
    ) {
        Column {
        DragHandle(actions, showRefresh = reply == ReplyState.Idle)
        Column(Modifier.padding(start = 12.dp, end = 4.dp, bottom = 10.dp)) {
            // Chat, reply, ideas and notices fade into each other instead of switching abruptly.
            AnimatedContent(
                targetState = reply,
                contentKey = { it::class },
                transitionSpec = { Motion.fadeThrough() },
                label = "section",
            ) { r ->
                Column {
                    when (r) {
                        is ReplyState.Active -> ReplySection(r, actions)
                        is ReplyState.Message -> MessageSection(r.notice, actions)
                        is ReplyState.Suggest -> SuggestSection(r, actions)
                        ReplyState.Idle -> {
                            BudgetBanner(budget, actions)
                            Chat(entries, paused, showPronunciation, actions, browse, allowSuggest, quota)
                        }
                    }
                }
            }
        }
        }
    }
    }
}

/** Shared timings: short and gentle, so the card never feels slow. */
private object Motion {
    const val ENTER_MS = 200
    const val FADE_IN_MS = 180
    const val FADE_OUT_MS = 90
    const val SLIDE_MS = 220

    /** The card's window resizes with it, so height jumps in one step instead of animating. */
    private val snapSize = SizeTransform { _, _ -> snap() }

    fun fadeThrough(): ContentTransform =
        ContentTransform(
            fadeIn(tween(FADE_IN_MS, delayMillis = FADE_OUT_MS)),
            fadeOut(tween(FADE_OUT_MS)),
            sizeTransform = snapSize,
        )

    /** [direction] 1 = to a newer message (comes in from the right), -1 = to an older one. */
    fun slide(direction: Int): ContentTransform =
        ContentTransform(
            slideInHorizontally(tween(SLIDE_MS)) { w -> direction * w / 5 } + fadeIn(tween(SLIDE_MS)),
            slideOutHorizontally(tween(SLIDE_MS)) { w -> -direction * w / 5 } + fadeOut(tween(FADE_OUT_MS)),
            sizeTransform = snapSize,
        )
}

/** Fades and grows slightly into place the first time it is shown. */
@Composable
private fun Modifier.popIn(): Modifier {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(Unit) { progress.animateTo(1f, tween(Motion.ENTER_MS)) }
    return graphicsLayer {
        alpha = progress.value
        val scale = 0.94f + 0.06f * progress.value
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Moves the overlay window with the finger. Uses screen (raw) coordinates: the window itself moves
 * during the drag, so positions measured inside it would cancel the movement out.
 */
private class WindowDrag(private val actions: PanelActions, private val slop: Float, private val onTap: (() -> Unit)?) {
    private var startX = 0f
    private var startY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

    fun onTouch(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                startX = e.rawX; startY = e.rawY; lastX = e.rawX; lastY = e.rawY
                dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging && hypot(e.rawX - startX, e.rawY - startY) > slop) dragging = true
                if (dragging) actions.drag(e.rawX - lastX, e.rawY - lastY)
                lastX = e.rawX; lastY = e.rawY
            }
            MotionEvent.ACTION_UP -> if (dragging) actions.dragEnd() else onTap?.invoke()
            MotionEvent.ACTION_CANCEL -> if (dragging) actions.dragEnd()
            else -> return false
        }
        return true
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun Modifier.windowDrag(actions: PanelActions, onTap: (() -> Unit)? = null): Modifier {
    val slop = LocalViewConfiguration.current.touchSlop
    val drag = remember(actions, slop, onTap) { WindowDrag(actions, slop, onTap) }
    return pointerInteropFilter(onTouchEvent = drag::onTouch)
}

/**
 * Top strip, on the poster's grainy red gradient: a wide grip to move the card anywhere,
 * refresh, and a button to shrink it to the 文 bubble.
 */
@Composable
private fun DragHandle(actions: PanelActions, showRefresh: Boolean) {
    Row(
        Modifier.fillMaxWidth().height(36.dp).grain(0.38f).background(StripBrush).padding(start = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Refresh: read the screen again and retry anything that failed.
        if (showRefresh) Mini("↻", color = Dm.Text, onClick = actions::refresh, label = "Refresh")
        else Spacer(Modifier.width(36.dp))
        Box(Modifier.weight(1f).fillMaxHeight().windowDrag(actions), contentAlignment = Alignment.Center) {
            Box(Modifier.size(width = 40.dp, height = 4.dp).background(Dm.Text.copy(alpha = 0.55f), CircleShape))
        }
        Mini("—", color = Dm.Text, onClick = actions::toggleCollapse)
    }
}

private val StripBrush = Brush.horizontalGradient(
    0f to Dm.Ink, 0.35f to Dm.Ember, 0.72f to Dm.Flame, 1f to Dm.Glow,
)

/** A round button with a symbol, outlined. */
@Composable
private fun CircleAction(text: String, label: String, onClick: () -> Unit) {
    Box(
        Modifier.size(36.dp).clip(CircleShape).border(1.3.dp, MaterialTheme.colorScheme.outline, CircleShape)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, style = MaterialTheme.typography.labelLarge, color = Dm.Text) }
}

/** A pill: outlined, or (main action) cream with a red arrow circle at the end. */
@Composable
private fun PillAction(text: String, primary: Boolean, onClick: () -> Unit) {
    val base = Modifier.height(36.dp).clip(Dm.ShapePill).clickable(role = Role.Button, onClick = onClick)
    Row(
        (if (primary) base.background(Dm.Text) else base.border(1.3.dp, MaterialTheme.colorScheme.outline, Dm.ShapePill))
            .padding(start = 14.dp, end = if (primary) 3.dp else 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = if (primary) Dm.Ink else Dm.Text, maxLines = 1)
        if (primary) {
            Spacer(Modifier.width(8.dp))
            ArrowCircle(filled = true, size = 30.dp)
        }
    }
}

/** [count] > 0 (browse screens): how many foreign lines are on screen, shown as a small badge. */
@Composable
private fun Bubble(paused: Boolean, count: Int, actions: PanelActions) {
    Box(Modifier.popIn().windowDrag(actions, onTap = actions::toggleCollapse)) {
        Surface(
            modifier = Modifier.padding(4.dp).size(48.dp),
            shape = CircleShape,
            color = MaterialTheme.colorScheme.primaryContainer,
            shadowElevation = 6.dp,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(if (paused) "⏸" else "文", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
            }
        }
        if (count > 0 && !paused) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .sizeIn(minWidth = 18.dp, minHeight = 18.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape)
                    .padding(horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (count > 9) "9+" else "$count", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

/** Small text control with a 32 dp tap target. */
@Composable
private fun Mini(text: String, color: Color = MaterialTheme.colorScheme.primary, label: String? = null, onClick: () -> Unit) {
    Box(
        Modifier
            .sizeIn(minWidth = 32.dp, minHeight = 32.dp)
            .clickable(onClickLabel = label, onClick = onClick)
            .padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = MaterialTheme.typography.labelLarge, color = color)
    }
}

private val FriendShape = RoundedCornerShape(14.dp, 14.dp, 14.dp, 4.dp)
private val EnglishShape = RoundedCornerShape(14.dp, 14.dp, 4.dp, 14.dp)

@Composable
private fun ChatBubble(color: Color, shape: RoundedCornerShape, alignEnd: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (alignEnd) Alignment.CenterEnd else Alignment.CenterStart) {
        Box(
            Modifier
                .fillMaxWidth(0.92f)
                .wrapContentWidth(if (alignEnd) Alignment.End else Alignment.Start)
                .background(color, shape)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) { content() }
    }
}

@Composable
private fun Chat(entries: List<FeedEntry>, paused: Boolean, showPronunciation: Boolean, actions: PanelActions, browse: BrowseInfo?, allowSuggest: Boolean, quota: List<Pair<ProviderId, QuotaLevel>>) {
    // null = follow the newest message; a new message always jumps back to it.
    var browsing by remember { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(entries.lastOrNull()?.key) { browsing = null }
    val index = entries.indexOfFirst { it.key == browsing }.takeIf { it >= 0 } ?: entries.lastIndex
    val entry = entries.getOrNull(index)
    var details by remember(entry?.key) { mutableStateOf(false) }
    val swipeMin = with(LocalDensity.current) { 48.dp.toPx() }

    Column(
        Modifier
            .fillMaxWidth()
            .pointerInput(entries, index) {
                var total = 0f
                detectHorizontalDragGestures(
                    onDragStart = { total = 0f },
                    onDragEnd = {
                        // Swipe left = newer, swipe right = older (like flipping cards).
                        if (total < -swipeMin && index < entries.lastIndex) browsing = entries[index + 1].key
                        if (total > swipeMin && index > 0) browsing = entries[index - 1].key
                    },
                ) { change, amount ->
                    change.consume()
                    total += amount
                }
            }
            .clickable(enabled = entry?.state is EntryState.Done) {
                details = !details
                if (details && entry != null) actions.requestDetails(entry.key)
            },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Swiping, or a new message arriving, slides the old message out and the new one in.
        AnimatedContent(
            targetState = entry,
            contentKey = { it?.key },
            transitionSpec = {
                val from = entries.indexOfFirst { it.key == initialState?.key }
                val to = entries.indexOfFirst { it.key == targetState?.key }
                if (from < 0 || to < 0) Motion.fadeThrough() else Motion.slide(if (to >= from) 1 else -1)
            },
            label = "message",
        ) { shown ->
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (shown == null) {
                    Note(
                        when {
                            paused -> "Paused. Not reading messages."
                            browse != null -> "No Arabic, Chinese, Korean or Japanese text here."
                            else -> "Messages in Arabic, Chinese, Korean or Japanese appear here."
                        },
                    )
                } else {
                    MessageBody(shown, details, showPronunciation)
                }
            }
        }
    }
    if (menu) Menu(paused, quota, actions) { menu = false } else BottomRow(entries.size, index, entry, actions, browse, allowSuggest) { menu = true }
}

@Composable
private fun MessageBody(entry: FeedEntry, details: Boolean, showPronunciation: Boolean) {
    ChatBubble(MaterialTheme.colorScheme.surfaceContainerHighest, FriendShape, alignEnd = true) {
        Text(
            entry.original + if (entry.truncated) " … (cut)" else "",
            style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
    // "Translating…" fades into the translation when it arrives.
    AnimatedContent(
        targetState = entry.state,
        contentKey = { it::class },
        transitionSpec = { Motion.fadeThrough() },
        label = "state",
    ) { state ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            when (state) {
                EntryState.Pending -> ChatBubble(MaterialTheme.colorScheme.secondaryContainer, EnglishShape, alignEnd = false) {
                    PendingTimer(entry.key)
                }
                is EntryState.Failed -> {
                    ChatBubble(MaterialTheme.colorScheme.errorContainer, EnglishShape, alignEnd = false) {
                        Text("Couldn't translate this one", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
                    }
                    Note(state.reason.explain())
                    RetryLine(entry.key, state.reason)
                }
                is EntryState.Done -> DoneBody(state, details, showPronunciation)
            }
        }
    }
}

@Composable
private fun DoneBody(s: EntryState.Done, details: Boolean, showPronunciation: Boolean) {
    val romanization = s.result.romanization
    if (showPronunciation && romanization != null) {
        Text(
            romanization,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (details) Int.MAX_VALUE else 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.End,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp),
        )
    }
    ChatBubble(MaterialTheme.colorScheme.primaryContainer, EnglishShape, alignEnd = false) {
        Text(
            s.result.translation,
            style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            maxLines = if (details) Int.MAX_VALUE else 4,
            overflow = TextOverflow.Ellipsis,
        )
    }
    s.result.alternative?.let { alt ->
        Text(
            "unclear · or “$alt”",
            style = MaterialTheme.typography.labelMedium,
            color = Amber,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.background(AmberBg, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
    AnimatedVisibility(
        visible = details,
        enter = fadeIn(tween(Motion.FADE_IN_MS)),
        exit = ExitTransition.None,
    ) { Details(s) }
}

/** Who answered · time · tone on its own line; then dots · ⋯ · Suggest · Translate (or "+N new" elsewhere). */
@Composable
private fun BottomRow(count: Int, index: Int, entry: FeedEntry?, actions: PanelActions, browse: BrowseInfo?, allowSuggest: Boolean, openMenu: () -> Unit) {
    val done = entry?.state as? EntryState.Done
    val meta = listOfNotNull(
        done?.answered?.provider?.label(),
        done?.elapsedMs?.let(::seconds),
        done?.answered?.failedFirst?.size?.takeIf { it > 0 }?.let { "$it failed" },
        done?.result?.tone,
    ).joinToString(" · ")
    Column(Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp)) {
        if (meta.isNotEmpty()) {
            Text(
                meta.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(start = 2.dp, bottom = 8.dp),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f)) { if (count > 1) Dots(count, index) }
            CircleAction("⋯", label = "More", onClick = openMenu)
            if (browse != null) {
                // Read-only here: newly scrolled-in lines are translated only when the user asks.
                if (browse.new > 0) PillAction("+${browse.new} new", primary = true, onClick = actions::translateNew)
                return@Row
            }
            if (allowSuggest) PillAction("Suggest", primary = false) { actions.suggestReplies(entry?.key) }
            PillAction("Translate", primary = true, onClick = actions::translateReply)
        }
    }
}

/** Where you are among the messages: hollow circles, the current one filled red. */
@Composable
private fun Dots(count: Int, index: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
        repeat(count) { i ->
            val on = i == index
            val m = Modifier.size(7.dp).clip(CircleShape)
            Box(if (on) m.background(MaterialTheme.colorScheme.primary) else m.border(1.2.dp, Dm.Faint, CircleShape))
        }
    }
}

@Composable
private fun Menu(paused: Boolean, quota: List<Pair<ProviderId, QuotaLevel>>, actions: PanelActions, close: () -> Unit) {
    if (quota.isNotEmpty()) QuotaStrip(quota)
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
            Mini(if (paused) "Resume" else "Pause") { actions.togglePause(); close() }
            Mini("Hide") { close(); actions.toggleCollapse() }
            Mini("Clear memory") { close(); actions.clearMemory() }
            Mini("Reset spot") { actions.resetPosition(); close() }
            Mini("Settings") { close(); actions.openSettings() }
        }
        Mini("✕", color = MaterialTheme.colorScheme.onSurfaceVariant, onClick = close)
    }
}

/** One dot per provider: green fine, yellow almost limited, red rate limited, grey no data. Details in Settings. */
@Composable
private fun QuotaStrip(quota: List<Pair<ProviderId, QuotaLevel>>) {
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp, start = 4.dp).horizontalScroll(rememberScrollState()),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        quota.forEach { (id, level) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                QuotaDot(level, size = 8)
                Text(
                    id.label() + when (level) {
                        QuotaLevel.LOW -> " · almost"
                        QuotaLevel.LIMITED -> " · limited"
                        else -> ""
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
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
    Text(
        if (secs < 2) "Translating…" else "Translating… $secs s",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSecondaryContainer,
    )
}

@Composable
private fun Details(s: EntryState.Done) {
    val r = s.result
    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 160.dp)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        when (s.details) {
            DetailsState.LOADING, DetailsState.NOT_LOADED -> Note("Getting slang notes…")
            DetailsState.FAILED -> Note("Couldn't get the notes. Tap the message again to retry.")
            DetailsState.LOADED -> if (r.slangNotes.isEmpty()) Note("No slang or dialect words.") else r.slangNotes.forEach { Note("• $it") }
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
        s.answered?.let { AnsweredNotes(it) }
    }
}

/** Who answered, who it beat, and who failed first: so a slow translation shows where the time went. */
@Composable
private fun AnsweredNotes(a: Answered) {
    val beat = a.beat?.let { ", faster than ${it.label()}" } ?: ""
    Note("Answered by ${a.provider.label()} in ${seconds(a.ms)}$beat.")
    a.failedFirst.forEach { Note("${it.provider.label()}: ${it.error.short()} (${seconds(it.ms)})") }
}

@Composable
private fun ReplySection(reply: ReplyState.Active, actions: PanelActions) {
    Column(
        Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Your reply → ${reply.target.label()}", style = MaterialTheme.typography.bodyMedium)
        LanguageChips(reply.target, actions::switchReplyTarget)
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

/** One tap per reply language; the selected one is highlighted. */
@Composable
private fun LanguageChips(selected: TargetLang, onSelect: (TargetLang) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        TargetLang.entries.forEach { t ->
            val on = t == selected
            Text(
                t.label(),
                style = MaterialTheme.typography.labelMedium,
                color = if (on) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .background(
                        if (on) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                        RoundedCornerShape(12.dp),
                    )
                    .clickable(enabled = !on) { onSelect(t) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            )
        }
    }
}

/** Reply ideas: each one in the friend's language with its English meaning. Tapping Use never sends. */
@Composable
private fun SuggestSection(s: ReplyState.Suggest, actions: PanelActions) {
    Column(
        Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Reply ideas → ${s.target.label()}", style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Mini("✕", color = MaterialTheme.colorScheme.onSurfaceVariant, onClick = actions::closeReply)
        }
        LanguageChips(s.target, actions::switchSuggestTarget)
        when (val ui = s.ui) {
            SuggestUi.Working -> Working("Thinking of replies…")
            SuggestUi.NoContext -> Note("There's no message on the card to reply to yet.")
            is SuggestUi.Error -> ErrorBody(OutgoingUiState.Error(ui.error), onClose = actions::closeReply, onOpenSettings = actions::openSettings)
            is SuggestUi.Ready -> ui.replies.forEachIndexed { i, r ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(12.dp))
                        .padding(start = 10.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(r.text, style = MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Content))
                        Text(r.meaning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { actions.useSuggestion(i) }) { Text("Use") }
                }
            }
        }
        if (s.ui is SuggestUi.Ready) Note("Use puts it in an empty message box. Check it, then press Send yourself.")
    }
}

/** Shown above the chat: a quiet warning from 80 %, a pause notice at 100 %. */
@Composable
private fun BudgetBanner(budget: BudgetState, actions: PanelActions) {
    when (budget) {
        is BudgetState.Warning -> Text(
            "${budget.used * 100 / budget.limit}% of today's tokens used (${compact(budget.used)} of ${compact(budget.limit)})",
            style = MaterialTheme.typography.labelMedium,
            color = Amber,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        is BudgetState.Reached -> Row(
            Modifier.fillMaxWidth().background(AmberBg, RoundedCornerShape(10.dp)).padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Daily token budget reached. Paused until tomorrow.",
                style = MaterialTheme.typography.labelMedium,
                color = Amber,
                modifier = Modifier.weight(1f),
            )
            Mini("Keep going today", color = Amber, onClick = actions::keepGoingToday)
        }
        else -> Unit
    }
}

@Composable
private fun MessageSection(notice: Notice, actions: PanelActions) {
    val text = when (notice) {
        Notice.NO_DRAFT -> "Type your reply in the message box first, then tap Translate."
        Notice.REPLACED -> "Done: your message box now has the translation. Check it, then press Send."
        Notice.COPIED -> "The app didn't accept the change, so the translation was copied. Long-press the message box and tap Paste."
        Notice.DRAFT_CHANGED -> "Your message changed after it was translated, so nothing was replaced. Tap Translate again."
        Notice.INSERTED -> "Done: the reply is in your message box. Check it, then press Send."
        Notice.BOX_NOT_EMPTY -> "Your message box already has text, so it wasn't replaced. The reply was copied: long-press the box and tap Paste."
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
        TextButton(onClick = actions::closeReply) { Text("OK") }
    }
}

/** When it will be tried again, and a Try again button. Waits while every translator is resting. */
@Composable
private fun RetryLine(key: String, reason: FailureReason) {
    val info = LocalRetry.current
    val actions = LocalPanelActions.current ?: return
    if (!reason.retryHelps()) return
    val now = tickingNow(1_000)
    val resting = info.restingUntil?.takeIf { it > now }
    Row(verticalAlignment = Alignment.CenterVertically) {
        val status = when {
            resting != null -> "Every translator is resting. Back at ${clockTime(resting)}."
            info.autoAt != null -> {
                val secs = ((info.autoAt - now + 999) / 1000).coerceAtLeast(0)
                if (secs > 0) "Trying again in ${secs}s." else "Trying again…"
            }
            else -> null
        }
        Text(
            status.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = { actions.retry(key) }, enabled = resting == null) {
            Text(if (resting != null) "Back at ${clockTime(resting)}" else "Try again")
        }
    }
}

/** Errors a retry can fix. A rejected key or a missing key needs the user to act first. */
/** Errors only the user can fix; trying again can't help with them. */
private val NO_RETRY = setOf(
    ProviderError.AUTH, ProviderError.NOT_CONFIGURED, ProviderError.BUDGET_REACHED, ProviderError.BLOCKED, ProviderError.NO_CREDIT,
)

/** True when at least one translator that failed might answer next time. */
private fun FailureReason.retryHelps(): Boolean = when (this) {
    is FailureReason.Validation -> true
    is FailureReason.Provider -> errors.ifEmpty { listOf(error) }.any { it !in NO_RETRY }
}

private val CLOCK = java.time.format.DateTimeFormatter.ofPattern("H:mm", java.util.Locale.US)

private fun clockTime(ms: Long): String =
    CLOCK.format(java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()))

/** Retry timing for the failed messages on the card. */
internal val LocalRetry = staticCompositionLocalOf { RetryInfo() }

/** The card's actions, for controls deep in the message body. */
internal val LocalPanelActions = staticCompositionLocalOf<PanelActions?> { null }

private fun FailureReason.explain(): String = when (this) {
    is FailureReason.Validation -> "The answer didn't pass the safety checks, so it's hidden."
    is FailureReason.Provider ->
        if (tried.size > 1 && errors.size == tried.size) {
            // One line per translator, in the order they were tried, so each one's own reason shows.
            tried.zip(errors).joinToString("\n") { (p, e) -> "${p.label()}: ${e.short()}" }
        } else {
            provider?.let { "${it.label()}: " }.orEmpty() + error.explain()
        }
}

/** A few words per translator, for the one-line-each list. */
private fun ProviderError.short(): String = when (this) {
    ProviderError.RATE_LIMITED -> "too many requests, resting"
    ProviderError.NETWORK, ProviderError.TIMEOUT -> "no connection or too slow"
    ProviderError.AUTH -> "key rejected"
    ProviderError.NOT_CONFIGURED -> "no key or model"
    ProviderError.NO_CREDIT -> "out of credit"
    ProviderError.NOT_FOUND -> "model not available with these settings"
    ProviderError.BAD_REQUEST -> "request refused, try another model or thinking setting"
    ProviderError.SERVER -> "service problem"
    ProviderError.BLOCKED -> "refused this message"
    ProviderError.BUDGET_REACHED -> "today's budget is used up"
    ProviderError.EMPTY_RESPONSE -> "empty answer"
    ProviderError.MALFORMED_ENVELOPE -> "unexpected answer"
    ProviderError.UNEXPECTED -> "app error"
}

private fun ProviderError.explain(): String = when (this) {
    ProviderError.RATE_LIMITED -> "Too many requests, so it's resting for a while."
    ProviderError.NETWORK, ProviderError.TIMEOUT -> "No connection, or the service was too slow."
    ProviderError.AUTH -> "The API key was rejected. Check it in DM Translator settings."
    ProviderError.NOT_CONFIGURED -> "No API key available. Open DM Translator and save your key."
    ProviderError.UNEXPECTED -> "Something went wrong in the app."
    ProviderError.SERVER -> "The translation service had a problem."
    ProviderError.BLOCKED -> "The service refused this message."
    ProviderError.BUDGET_REACHED -> "Today's token budget is used up, so nothing was sent."
    ProviderError.NO_CREDIT -> "Out of credit. Top up at openrouter.ai or pick a free model."
    ProviderError.NOT_FOUND -> "This model isn't available to your account with these settings. Open DM Translator and pick another, or set Thinking to Auto."
    ProviderError.BAD_REQUEST, ProviderError.EMPTY_RESPONSE,
    ProviderError.MALFORMED_ENVELOPE -> "The request failed (${name.lowercase()})."
}
