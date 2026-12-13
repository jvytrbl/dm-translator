package io.github.jvytrbl.dmtranslator.incoming

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.jvytrbl.dmtranslator.DmTranslatorApp
import io.github.jvytrbl.dmtranslator.MainActivity
import io.github.jvytrbl.dmtranslator.core.config.FeedConfig
import io.github.jvytrbl.dmtranslator.core.detect.SourceLang
import io.github.jvytrbl.dmtranslator.core.incoming.CompareBatch
import io.github.jvytrbl.dmtranslator.core.incoming.IncomingFeed
import io.github.jvytrbl.dmtranslator.core.incoming.NodeScanner
import io.github.jvytrbl.dmtranslator.core.incoming.ScanNode
import io.github.jvytrbl.dmtranslator.core.incoming.ScanScheduler
import io.github.jvytrbl.dmtranslator.core.input.InputPipeline
import io.github.jvytrbl.dmtranslator.core.translate.ProviderId
import io.github.jvytrbl.dmtranslator.core.translate.SuggestOutcome
import io.github.jvytrbl.dmtranslator.core.translate.TargetLang
import io.github.jvytrbl.dmtranslator.core.usage.BudgetState
import io.github.jvytrbl.dmtranslator.outgoing.OutgoingError
import io.github.jvytrbl.dmtranslator.outgoing.OutgoingUiState
import io.github.jvytrbl.dmtranslator.outgoing.ReplyTranslator
import io.github.jvytrbl.dmtranslator.outgoing.toError
import io.github.jvytrbl.dmtranslator.settings.AppSettings
import io.github.jvytrbl.dmtranslator.ui.theme.DmTranslatorTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * Reads Arabic/Chinese message text in Instagram and shows translations in an overlay panel.
 *
 * The only action it ever performs is ACTION_SET_TEXT on Instagram's message box, and only when the
 * user taps "Use it" on a validated translation of the draft they typed (see [useReply]).
 * It never clicks, sends, gestures or takes screenshots, and it ignores every other app.
 */
class DmAccessibilityService : AccessibilityService(), PanelActions {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var pollJob: Job? = null
    private var replyJob: Job? = null
    private var suggestJob: Job? = null
    private var overlay: OverlayWindow? = null
    private val model = PanelModel()

    @Volatile
    private var settings = AppSettings()

    /** Top edge of the chat's message list in screen pixels; null when no chat is open. */
    @Volatile
    private var anchorTop: Int? = null

    private val container by lazy { (application as DmTranslatorApp).container }
    private val scanner by lazy { NodeScanner(container.validationConfig) }
    private val pipeline by lazy { InputPipeline(container.validationConfig) }
    private val scheduler by lazy {
        ScanScheduler(scope, minGapMs = MIN_GAP_MS, settleMs = SETTLE_MS, now = SystemClock::elapsedRealtime) { scan() }
    }
    private val feed by lazy {
        val cfg = FeedConfig()
        require(cfg.maxEntries <= container.validationConfig.maxBatchSize)
        IncomingFeed(
            scope, cfg, SystemClock::elapsedRealtime,
            translate = { batch ->
                container.translationService()?.translateIncoming(batch, quick = settings.quickMode, romanize = settings.pronunciation)
            },
            details = { c -> container.translationService()?.translateIncoming(listOf(c), quick = false, romanize = settings.pronunciation) },
            compare = { batch ->
                container.secondaryService()?.let { (id, service) -> CompareBatch(id.label(), service.translateIncoming(batch)) }
            },
        )
    }

    override fun onServiceConnected() {
        overlay = OverlayWindow(this) {
            val entries by feed.entries.collectAsStateWithLifecycle()
            val paused by model.paused.collectAsStateWithLifecycle()
            val collapsed by model.collapsed.collectAsStateWithLifecycle()
            val reply by model.reply.collectAsStateWithLifecycle()
            val budget by container.budget.collectAsStateWithLifecycle(BudgetState.Off)
            val appSettings by container.settings.settings.collectAsStateWithLifecycle(AppSettings())
            DmTranslatorTheme { Panel(entries, paused, collapsed, reply, appSettings.pronunciation, budget, this) }
        }
        scope.launch {
            var restored = false
            container.settings.settings.collect {
                settings = it
                if (!restored) {
                    restored = true
                    main.launch { overlay?.restore(it.cardPos, it.bubblePos) }
                }
                feed.compareEnabled = it.compareEnabled
                feed.quickMode = it.quickMode
            }
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != INSTAGRAM) return
        scheduler.onEvent()
        startForegroundPoll()
    }

    // --- reading ---

    private fun scan() {
        val root = instagramRoot() ?: return
        // A chat screen has a message box. The bar sits at the top of the message list (just under
        // the chat header), where it covers older messages rather than the newest ones.
        val chat = findMessageBox(root) != null
        anchorTop = if (chat) messageListTop(root) else null
        main.launch { applyOverlay() }
        if (!chat) {
            feed.clearScreen()
            return
        }
        if (model.paused.value) return
        val result = scanner.scan(NodeAdapter(root))
        feed.onScreen(pipeline.prepareIncoming(result.messageTexts(), settings.arabiziEnabled))
    }

    /** Top edge of the tallest scrollable node (the message list); falls back to below a typical header. */
    private fun messageListTop(root: AccessibilityNodeInfo): Int {
        val dm = resources.displayMetrics
        var bestTop: Int? = null
        var bestHeight = (dm.heightPixels * 0.3f).toInt()
        val rect = Rect()
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { addLast(root) }
        var visited = 0
        while (stack.isNotEmpty() && visited < container.validationConfig.scanMaxNodes) {
            val n = stack.removeLast()
            visited++
            if (n.isScrollable) {
                n.getBoundsInScreen(rect)
                if (rect.height() > bestHeight) {
                    bestHeight = rect.height()
                    bestTop = rect.top
                }
                continue
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(stack::addLast)
        }
        return bestTop ?: (dm.heightPixels * 0.11f).toInt()
    }

    /** Main thread. Visible only while Instagram is on screen and showing a chat. */
    private fun applyOverlay(onScreen: Boolean = instagramOnScreen()) {
        val o = overlay ?: return
        val top = anchorTop
        if (onScreen && top != null) {
            o.setAnchor(top, model.collapsed.value)
            o.show()
        } else {
            o.hide()
        }
    }

    private fun instagramRoot(): AccessibilityNodeInfo? =
        rootInActiveWindow?.takeIf { it.isInstagram() }
            ?: windowsSafe().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .firstNotNullOfOrNull { w -> w.root?.takeIf { it.isInstagram() } }

    /** Check A or B from the probe: an Instagram app window is on screen (B covers keyboard/menu moments). */
    private fun instagramOnScreen(): Boolean =
        windowsSafe().any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root.isInstagram() }

    private fun startForegroundPoll() {
        if (pollJob?.isActive == true) return
        pollJob = main.launch {
            while (isActive) {
                if (instagramOnScreen()) {
                    applyOverlay(onScreen = true)
                } else {
                    overlay?.hide()
                    break
                }
                delay(POLL_MS)
            }
        }
    }

    // --- reply ---

    /** Instagram's message box: the focused editable node, or the only editable node on screen. */
    private fun findMessageBox(root: AccessibilityNodeInfo? = instagramRoot()): AccessibilityNodeInfo? {
        if (root == null) return null
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable && it.isInstagram() }?.let { return it }
        val found = ArrayList<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { addLast(root) }
        var visited = 0
        while (stack.isNotEmpty() && visited < container.validationConfig.scanMaxNodes && found.size < 2) {
            val n = stack.removeLast()
            visited++
            if (n.isEditable) found += n else for (i in 0 until n.childCount) n.getChild(i)?.let(stack::addLast)
        }
        return found.singleOrNull()?.takeIf { it.isInstagram() }
    }

    private fun AccessibilityNodeInfo.draft(): String = if (isShowingHintText) "" else text?.toString().orEmpty()

    override fun translateReply() {
        val draft = findMessageBox()?.draft().orEmpty()
        if (draft.isBlank()) {
            model.reply.value = ReplyState.Message(Notice.NO_DRAFT)
            return
        }
        runReply(draft, feed.suggestedReplyTarget())
    }

    override fun switchReplyTarget(target: TargetLang) {
        val active = model.reply.value as? ReplyState.Active ?: return
        if (target != active.target) runReply(active.draft, target)
    }

    private fun runReply(draft: String, target: TargetLang) {
        replyJob?.cancel()
        suggestJob?.cancel()
        replyJob = main.launch {
            ReplyTranslator(container).run(draft, target) { model.reply.value = ReplyState.Active(target, draft, it) }
        }
    }

    /** The single action: replace the draft with the validated translation the user approved. */
    override fun useReply() {
        val active = model.reply.value as? ReplyState.Active ?: return
        val ready = active.ui as? OutgoingUiState.Ready ?: return
        replyJob?.cancel()
        val translated = ready.translation.text
        val box = findMessageBox()
        val notice = when {
            box == null -> copyToClipboard(translated)
            box.draft() != active.draft -> Notice.DRAFT_CHANGED
            else -> if (setMessageBox(box, translated)) Notice.REPLACED else copyToClipboard(translated)
        }
        showNotice(notice)
    }

    // --- reply ideas ---

    override fun suggestReplies(key: String?) {
        val source = feed.entries.value.firstOrNull { it.key == key }?.source
        runSuggest(key, source?.let(::targetFor) ?: feed.suggestedReplyTarget())
    }

    override fun switchSuggestTarget(target: TargetLang) {
        val s = model.reply.value as? ReplyState.Suggest ?: return
        if (target != s.target) runSuggest(s.forKey, target)
    }

    private fun runSuggest(key: String?, target: TargetLang) {
        replyJob?.cancel()
        suggestJob?.cancel()
        model.reply.value = ReplyState.Suggest(target, key, SuggestUi.Working)
        suggestJob = main.launch {
            val service = container.translationService()
            val ui = if (service == null) {
                SuggestUi.Error(OutgoingError.NO_KEY)
            } else {
                when (val out = service.suggestReplies(feed.contextUpTo(key), target)) {
                    is SuggestOutcome.Suggested -> SuggestUi.Ready(out.replies)
                    is SuggestOutcome.Failed -> SuggestUi.Error(out.reason.toError())
                    SuggestOutcome.NoContext -> SuggestUi.NoContext
                }
            }
            model.reply.value = ReplyState.Suggest(target, key, ui)
        }
    }

    /**
     * Puts a validated reply idea the user tapped into Instagram's message box, but only when the box
     * is empty: a draft the user typed is never overwritten (the idea is copied instead).
     */
    override fun useSuggestion(index: Int) {
        val s = model.reply.value as? ReplyState.Suggest ?: return
        val reply = (s.ui as? SuggestUi.Ready)?.replies?.getOrNull(index) ?: return
        val box = findMessageBox()
        val notice = when {
            box == null -> copyToClipboard(reply.text)
            box.draft().isNotBlank() -> copyToClipboard(reply.text).let { Notice.BOX_NOT_EMPTY }
            else -> if (setMessageBox(box, reply.text)) Notice.INSERTED else copyToClipboard(reply.text)
        }
        showNotice(notice)
    }

    private fun targetFor(source: SourceLang): TargetLang = when (source) {
        SourceLang.AR -> TargetLang.GULF_ARABIC
        SourceLang.ZH -> TargetLang.MANDARIN
        SourceLang.YUE -> TargetLang.CANTONESE
        SourceLang.KO -> TargetLang.KOREAN
        SourceLang.JA -> TargetLang.JAPANESE
    }

    /** The service's single action: set the text of Instagram's message box. Only called after the user taps. */
    private fun setMessageBox(box: AccessibilityNodeInfo, text: String): Boolean {
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return box.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private fun showNotice(notice: Notice) {
        model.reply.value = ReplyState.Message(notice)
        if (notice == Notice.REPLACED || notice == Notice.INSERTED) {
            main.launch {
                delay(NOTICE_MS)
                if (model.reply.value == ReplyState.Message(notice)) model.reply.value = ReplyState.Idle
            }
        }
    }

    override fun keepGoingToday() {
        scope.launch { container.settings.setBudgetOverride(LocalDate.now().toString()) }
    }

    private fun copyToClipboard(text: String): Notice {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Translation", text))
        return Notice.COPIED
    }

    override fun closeReply() {
        replyJob?.cancel()
        suggestJob?.cancel()
        model.reply.value = ReplyState.Idle
    }

    // --- panel ---

    override fun drag(dx: Float, dy: Float) {
        overlay?.moveBy(dx, dy)
    }

    /** Saves the spot once per drag (not on every frame). Position only; no message content. */
    override fun dragEnd() {
        val (bubble, pos) = overlay?.currentPos() ?: return
        scope.launch { container.settings.setPanelPos(bubble, pos) }
    }

    override fun resetPosition() {
        overlay?.resetPositions()
        scope.launch { container.settings.clearPanelPos() }
    }

    override fun togglePause() {
        val nowPaused = !model.paused.value
        model.paused.value = nowPaused
        if (!nowPaused) scheduler.onEvent()
    }

    override fun toggleCollapse() {
        model.collapsed.value = !model.collapsed.value
        applyOverlay()
    }

    override fun openSettings() {
        closeReply()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    override fun requestDetails(key: String) = feed.requestDetails(key)

    private fun ProviderId.label() = if (this == ProviderId.GEMINI) "Gemini" else "Groq"

    private fun AccessibilityNodeInfo?.isInstagram(): Boolean = this?.packageName?.toString() == INSTAGRAM

    private fun windowsSafe(): List<AccessibilityWindowInfo> = runCatching { windows }.getOrDefault(emptyList())

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        overlay?.destroy()
        overlay = null
        scope.cancel()
        main.cancel()
        super.onDestroy()
    }

    private class NodeAdapter(private val node: AccessibilityNodeInfo) : ScanNode {
        override val text: CharSequence? get() = node.text
        override val contentDescription: CharSequence? get() = node.contentDescription
        override val isEditable: Boolean get() = node.isEditable
        override val viewId: String? get() = node.viewIdResourceName
        override val childCount: Int get() = node.childCount
        override fun child(index: Int): ScanNode? = node.getChild(index)?.let(::NodeAdapter)
    }

    private companion object {
        const val INSTAGRAM = "com.instagram.android"
        const val MIN_GAP_MS = 600L
        const val SETTLE_MS = 250L
        const val POLL_MS = 1_000L
        const val NOTICE_MS = 5_000L
    }
}
