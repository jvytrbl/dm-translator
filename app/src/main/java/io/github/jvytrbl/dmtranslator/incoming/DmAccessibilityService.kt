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
import io.github.jvytrbl.dmtranslator.core.incoming.BoxKind
import io.github.jvytrbl.dmtranslator.core.incoming.ChatApp
import io.github.jvytrbl.dmtranslator.core.incoming.CompareBatch
import io.github.jvytrbl.dmtranslator.core.incoming.IncomingFeed
import io.github.jvytrbl.dmtranslator.core.incoming.NodeScanner
import io.github.jvytrbl.dmtranslator.core.incoming.ScanNode
import io.github.jvytrbl.dmtranslator.core.incoming.ScanScheduler
import io.github.jvytrbl.dmtranslator.core.incoming.ScreenMode
import io.github.jvytrbl.dmtranslator.core.incoming.ScreenRules
import io.github.jvytrbl.dmtranslator.core.input.IncomingCandidate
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
import io.github.jvytrbl.dmtranslator.core.usage.ProviderQuota
import io.github.jvytrbl.dmtranslator.ui.label
import io.github.jvytrbl.dmtranslator.ui.tickingNow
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
 * Reads Arabic/Chinese/Korean/Japanese text in Instagram and TikTok ([ChatApp]) and shows translations
 * in an overlay panel. In a chat it translates automatically; elsewhere in Instagram (comments,
 * captions, Notes) it only counts foreign lines on screen and translates them when the user taps the
 * bubble. In TikTok it works in chats only, without reply ideas.
 *
 * The only action it ever performs is ACTION_SET_TEXT on the chat's message box, and only when the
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

    /** Top edge of the chat's message list in screen pixels; null outside a chat. */
    @Volatile
    private var anchorTop: Int? = null

    /** The last typing box seen and what its placeholder said, so a typed-in box keeps its kind. */
    @Volatile
    private var lastBox: Pair<AccessibilityNodeInfo, BoxKind>? = null

    /** Browse screens: foreign lines on screen now (memory only), and the ones already sent to [browseFeed]. */
    @Volatile
    private var browseNow: List<IncomingCandidate> = emptyList()

    @Volatile
    private var browseLines: List<String> = emptyList()

    /** The message box of the chat on the card; a different box means another chat was opened. */
    @Volatile
    private var chatBox: AccessibilityNodeInfo? = null

    @Volatile
    private var snapshotKeys: Set<String> = emptySet()

    private val rules by lazy { ScreenRules() }

    private val container by lazy { (application as DmTranslatorApp).container }
    private val scanner by lazy { NodeScanner(container.validationConfig) }
    private val pipeline by lazy { InputPipeline(container.validationConfig) }
    private val scheduler by lazy {
        ScanScheduler(scope, minGapMs = MIN_GAP_MS, settleMs = SETTLE_MS, now = SystemClock::elapsedRealtime) { scan() }
    }
    private val feed by lazy { newFeed() }

    /** Browse screens get their own feed, fed only when the user taps. */
    private val browseFeed by lazy { newFeed() }

    private fun newFeed(): IncomingFeed {
        val cfg = FeedConfig()
        require(cfg.maxEntries <= container.validationConfig.maxBatchSize)
        return IncomingFeed(
            scope, cfg, SystemClock::elapsedRealtime,
            translate = { batch, context ->
                container.translationService()
                    ?.translateIncoming(batch, quick = settings.quickMode, romanize = settings.pronunciation, context = context)
            },
            details = { c, context ->
                container.translationService()
                    ?.translateIncoming(listOf(c), quick = false, romanize = settings.pronunciation, context = context)
            },
            compare = { batch, context ->
                container.secondaryService()
                    ?.let { (id, service) -> CompareBatch(id.label(), service.translateIncoming(batch, context = context)) }
            },
        )
    }

    override fun onServiceConnected() {
        overlay = OverlayWindow(this) {
            val dmEntries by feed.entries.collectAsStateWithLifecycle()
            val browseEntries by browseFeed.entries.collectAsStateWithLifecycle()
            val paused by model.paused.collectAsStateWithLifecycle()
            val collapsed by model.collapsed.collectAsStateWithLifecycle()
            val mode by model.mode.collectAsStateWithLifecycle()
            val app by model.app.collectAsStateWithLifecycle()
            val browseOpen by model.browseOpen.collectAsStateWithLifecycle()
            val browse by model.browse.collectAsStateWithLifecycle()
            val reply by model.reply.collectAsStateWithLifecycle()
            val budget by container.budget.collectAsStateWithLifecycle(BudgetState.Off)
            val appSettings by container.settings.settings.collectAsStateWithLifecycle(AppSettings())
            val quotaState by container.quota.state.collectAsStateWithLifecycle()
            val now = tickingNow()
            val quota = ProviderId.entries.filter { appSettings.hasKey(it) }
                .map { it to (quotaState[it] ?: ProviderQuota()).level(now) }
            val dmRetryAt by feed.retryAt.collectAsStateWithLifecycle()
            val browseRetryAt by browseFeed.retryAt.collectAsStateWithLifecycle()
            val resting = restingUntil(appSettings, quotaState, tickingNow(1_000))
            DmTranslatorTheme {
                if (mode == ScreenMode.DM) {
                    Panel(
                        dmEntries, paused, collapsed, reply, appSettings.pronunciation, budget, this,
                        allowSuggest = app.suggest, quota = quota, retry = RetryInfo(dmRetryAt, resting),
                    )
                } else {
                    Panel(
                        browseEntries, paused, !browseOpen, reply, appSettings.pronunciation, budget, this, browse,
                        quota = quota, retry = RetryInfo(browseRetryAt, resting),
                    )
                }
            }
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
        if (ChatApp.from(event?.packageName) == null) return
        scheduler.onEvent()
        startForegroundPoll()
    }

    // --- reading ---

    private fun scan() {
        val root = appRoot() ?: return
        val app = ChatApp.from(root.packageName) ?: return
        if (app != model.app.value) switchApp(app)
        val box = findMessageBox(root)
        val mode = screenMode(box)
        if (mode != model.mode.value) enterMode(mode)
        if (mode == ScreenMode.DM) {
            // Another chat: start the card empty instead of showing the previous chat's messages.
            if (box != chatBox) {
                chatBox = box
                feed.clearScreen()
            }
            // The card sits at the top of the message list (just under the chat header), where it
            // covers older messages rather than the newest ones.
            anchorTop = messageListTop(root)
            main.launch { applyOverlay() }
            if (model.paused.value) return
            // Only messages actually on screen go on the card; lines just off screen still count as background.
            val result = scanner.scan(NodeAdapter(root))
            feed.onScreen(
                pipeline.prepareIncoming(result.messageTexts(visibleOnly = true), settings.arabiziEnabled),
                pipeline.prepareContext(result.messageTexts()),
            )
        } else {
            anchorTop = null
            // Counting is local (no network). Arabizi is left out here: in captions it would mistake
            // too much ordinary English for Arabic.
            // TikTok: chats only, so nothing is read outside them.
            val result = if (model.paused.value || !app.browse) null else scanner.scan(NodeAdapter(root))
            browseLines = pipeline.prepareContext(result?.let { rules.browseTexts(it.messageTexts()) }.orEmpty())
            browseNow = pipeline.prepareIncoming(result?.let { rules.browseTexts(it.messageTexts(visibleOnly = true)) }.orEmpty(), arabiziEnabled = false)
            publishBrowse()
            main.launch { applyOverlay() }
        }
    }

    /** DM when the screen's typing box is a chat's message box; browse otherwise. Updates [lastBox]. */
    private fun screenMode(box: AccessibilityNodeInfo?): ScreenMode {
        val hint = box?.hint()
        val known = rules.boxKind(hint)
        val previous = lastBox
        val remembered = previous?.takeIf { it.first == box }?.second
        if (box != null && known != BoxKind.UNKNOWN) lastBox = box to known
        return rules.mode(hasBox = box != null, hint = hint, rememberedKind = remembered)
    }

    private fun AccessibilityNodeInfo.hint(): String? =
        hintText?.toString() ?: if (isShowingHintText) text?.toString() else null

    /** Moving between Instagram and TikTok: nothing from one app is shown in the other. */
    private fun switchApp(app: ChatApp) {
        model.app.value = app
        chatBox = null
        lastBox = null
        feed.clearScreen()
        enterMode(model.mode.value)
    }

    private fun enterMode(mode: ScreenMode) {
        model.mode.value = mode
        model.browseOpen.value = false
        snapshotKeys = emptySet()
        browseFeed.clearScreen()
        if (mode == ScreenMode.BROWSE) {
            chatBox = null
            feed.clearScreen()
            main.launch { closeReply() }
        } else {
            browseNow = emptyList()
            publishBrowse()
        }
    }

    private fun publishBrowse() {
        val now = browseNow
        val seen = snapshotKeys
        model.browse.value = BrowseInfo(onScreen = now.size, new = if (model.browseOpen.value) now.count { it.key !in seen } else 0)
    }

    /** Bubble tapped (or "new" tapped): translate the foreign lines on screen right now. */
    private fun translateBrowse() {
        val now = browseNow
        snapshotKeys = snapshotKeys + now.map { it.key }
        browseFeed.onScreen(now, browseLines)
        model.browseOpen.value = true
        publishBrowse()
        applyOverlay()
    }

    override fun translateNew() = translateBrowse()

    /** When every ready translator is cooling down after "too many requests": the earliest one back. Else null. */
    private fun restingUntil(s: AppSettings, quota: Map<ProviderId, ProviderQuota>, now: Long): Long? {
        val ready = s.inLine().filter { s.ready(it) }
        if (ready.isEmpty() || ready.any { quota[it]?.coolingDown(now) != true }) return null
        return ready.mapNotNull { quota[it]?.coolingUntil }.minOrNull()
    }

    private fun activeFeed() = if (model.mode.value == ScreenMode.DM) feed else browseFeed

    /** Try again: retries now unless every translator is resting (then the card shows when they're back). */
    override fun retry(key: String?) {
        if (restingUntil(settings, container.quota.state.value, System.currentTimeMillis()) != null) return
        container.clearSkipped()
        activeFeed().retryNow(key)
    }

    /** Refresh: read the screen again (local, no network), then retry what failed. */
    override fun refresh() {
        scheduler.onEvent()
        retry(null)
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

    /**
     * Main thread. In a chat: always visible. Elsewhere in Instagram: the bubble shows only while
     * there is foreign text on screen, and the card only after the user opened it.
     */
    private fun applyOverlay(onScreen: Boolean = appOnScreen()) {
        val o = overlay ?: return
        val dm = model.mode.value == ScreenMode.DM
        val open = model.browseOpen.value
        val visible = onScreen && (dm || open || model.browse.value.onScreen > 0)
        if (visible) {
            o.setAnchor(anchorTop, if (dm) model.collapsed.value else !open)
            o.show()
        } else {
            o.hide()
        }
    }

    private fun appRoot(): AccessibilityNodeInfo? =
        rootInActiveWindow?.takeIf { it.isSupported() }
            ?: windowsSafe().filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                .firstNotNullOfOrNull { w -> w.root?.takeIf { it.isSupported() } }

    /** An Instagram or TikTok app window is on screen (the window list also covers keyboard/menu moments). */
    private fun appOnScreen(): Boolean =
        windowsSafe().any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root.isSupported() }

    private fun startForegroundPoll() {
        if (pollJob?.isActive == true) return
        pollJob = main.launch {
            while (isActive) {
                if (appOnScreen()) {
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

    /** The DM chat's message box, or null on any other screen: the only box "Use it" may fill. */
    private fun findDmBox(): AccessibilityNodeInfo? {
        val box = findMessageBox() ?: return null
        return box.takeIf { screenMode(it) == ScreenMode.DM }
    }

    /** The screen's typing box: the focused editable node, or the only editable node on screen. */
    private fun findMessageBox(root: AccessibilityNodeInfo? = appRoot()): AccessibilityNodeInfo? {
        if (root == null) return null
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable && it.isSupported() }?.let { return it }
        val found = ArrayList<AccessibilityNodeInfo>()
        val stack = ArrayDeque<AccessibilityNodeInfo>().apply { addLast(root) }
        var visited = 0
        while (stack.isNotEmpty() && visited < container.validationConfig.scanMaxNodes && found.size < 2) {
            val n = stack.removeLast()
            visited++
            if (n.isEditable) found += n else for (i in 0 until n.childCount) n.getChild(i)?.let(stack::addLast)
        }
        return found.singleOrNull()?.takeIf { it.isSupported() }
    }

    private fun AccessibilityNodeInfo.draft(): String = if (isShowingHintText) "" else text?.toString().orEmpty()

    override fun translateReply() {
        val draft = findDmBox()?.draft().orEmpty()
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
        val box = findDmBox()
        val notice = when {
            box == null -> copyToClipboard(translated)
            box.draft() != active.draft -> Notice.DRAFT_CHANGED
            else -> if (setMessageBox(box, translated)) Notice.REPLACED else copyToClipboard(translated)
        }
        showNotice(notice)
    }

    // --- reply ideas ---

    override fun suggestReplies(key: String?) {
        if (!model.app.value.suggest) return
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
     * Puts a validated reply idea the user tapped into the chat's message box, but only when the box
     * is empty: a draft the user typed is never overwritten (the idea is copied instead).
     */
    override fun useSuggestion(index: Int) {
        val s = model.reply.value as? ReplyState.Suggest ?: return
        val reply = (s.ui as? SuggestUi.Ready)?.replies?.getOrNull(index) ?: return
        val box = findDmBox()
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

    /** The service's single action: set the text of the chat's message box. Only called after the user taps. */
    private fun setMessageBox(box: AccessibilityNodeInfo, text: String): Boolean {
        if (!box.isSupported()) return false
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
        if (model.mode.value == ScreenMode.BROWSE) {
            if (model.browseOpen.value) {
                model.browseOpen.value = false
                publishBrowse()
                applyOverlay()
            } else {
                translateBrowse()
            }
            return
        }
        model.collapsed.value = !model.collapsed.value
        applyOverlay()
    }

    override fun openSettings() {
        closeReply()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** ⋯ → Clear memory: forget every stored translation (both feeds). What's on screen is redone fresh. */
    override fun clearMemory() {
        feed.clearMemory()
        browseFeed.clearMemory()
        snapshotKeys = emptySet()
        model.browseOpen.value = false
        publishBrowse()
        applyOverlay()
        scheduler.onEvent()
    }

    override fun requestDetails(key: String) =
        if (model.mode.value == ScreenMode.DM) feed.requestDetails(key) else browseFeed.requestDetails(key)


    private fun AccessibilityNodeInfo?.isSupported(): Boolean = ChatApp.from(this?.packageName) != null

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
        override val isVisible: Boolean get() = node.isVisibleToUser
        override val viewId: String? get() = node.viewIdResourceName
        override val childCount: Int get() = node.childCount
        override fun child(index: Int): ScanNode? = node.getChild(index)?.let(::NodeAdapter)
    }

    private companion object {
        const val MIN_GAP_MS = 600L
        const val SETTLE_MS = 250L
        const val POLL_MS = 1_000L
        const val NOTICE_MS = 5_000L
    }
}
