package io.github.jvytrbl.dmtranslator.incoming

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.jvytrbl.dmtranslator.DmTranslatorApp
import io.github.jvytrbl.dmtranslator.core.incoming.NodeScanner
import io.github.jvytrbl.dmtranslator.core.incoming.ProbeSummary
import io.github.jvytrbl.dmtranslator.core.incoming.ScanNode
import io.github.jvytrbl.dmtranslator.core.incoming.ScanScheduler
import io.github.jvytrbl.dmtranslator.core.input.InputPipeline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Readability probe (v0.1.6). Read-only: it never calls performAction, dispatchGesture or
 * takeScreenshot. It counts what it can read in Instagram and records how the foreground checks behave.
 */
class DmAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pollJob: Job? = null

    @Volatile
    private var lastEventAt = 0L

    private val container by lazy { (application as DmTranslatorApp).container }
    private val scanner by lazy { NodeScanner(container.validationConfig) }
    private val pipeline by lazy { InputPipeline(container.validationConfig) }
    private val scheduler by lazy {
        ScanScheduler(scope, minGapMs = MIN_GAP_MS, settleMs = SETTLE_MS, now = SystemClock::elapsedRealtime) { scan() }
    }

    override fun onServiceConnected() {
        ProbeState.connected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != INSTAGRAM) return
        lastEventAt = SystemClock.elapsedRealtime()
        scheduler.onEvent()
        startForegroundPoll()
    }

    private suspend fun scan() {
        val active = rootInActiveWindow?.takeIf { it.packageName?.toString() == INSTAGRAM }
        val (root, source) = when {
            active != null -> active to ProbeState.ScanSource.ACTIVE_ROOT
            else -> instagramRootFromWindows()?.let { it to ProbeState.ScanSource.WINDOW_LIST } ?: (null to ProbeState.ScanSource.NONE)
        }
        if (root == null) {
            ProbeState.recordScan(null, ProbeState.ScanSource.NONE)
            return
        }
        val arabizi = container.settings.current().arabiziEnabled
        ProbeState.recordScan(ProbeSummary.from(scanner.scan(NodeAdapter(root)), pipeline, arabizi), source)
    }

    private fun instagramRootFromWindows(): AccessibilityNodeInfo? = windowsSafe()
        .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
        .firstNotNullOfOrNull { w -> w.root?.takeIf { it.packageName?.toString() == INSTAGRAM } }

    /** Polls once a second until 8 s after the last Instagram event, recording three candidate checks. */
    private fun startForegroundPoll() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive && SystemClock.elapsedRealtime() - lastEventAt < POLL_TAIL_MS) {
                delay(POLL_MS)
                recordForeground()
            }
        }
    }

    private fun recordForeground() {
        val ws = windowsSafe()
        val a = ws.any { it.isActive && it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root.isInstagram() }
        val b = ws.any { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root.isInstagram() }
        val c = rootInActiveWindow.isInstagram()
        val entry = (if (a) "A" else "-") + (if (b) "B" else "-") + (if (c) "C" else "-")
        ProbeState.recordPoll(entry, ws.map(::describe))
    }

    private fun describe(w: AccessibilityWindowInfo): String {
        val type = when (w.type) {
            AccessibilityWindowInfo.TYPE_APPLICATION -> "APP"
            AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "KEYBOARD"
            AccessibilityWindowInfo.TYPE_SYSTEM -> "SYSTEM"
            AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "A11Y_OVERLAY"
            AccessibilityWindowInfo.TYPE_SPLIT_SCREEN_DIVIDER -> "DIVIDER"
            AccessibilityWindowInfo.TYPE_MAGNIFICATION_OVERLAY -> "MAGNIFIER"
            else -> "TYPE_${w.type}"
        }
        val root = w.root
        val owner = when {
            root == null -> "none"
            root.packageName?.toString() == INSTAGRAM -> "IG"
            else -> "other"
        }
        return buildString {
            append(type)
            if (w.isActive) append(" active")
            if (w.isFocused) append(" focused")
            append(" root=").append(owner)
        }
    }

    private fun AccessibilityNodeInfo?.isInstagram(): Boolean = this?.packageName?.toString() == INSTAGRAM

    private fun windowsSafe(): List<AccessibilityWindowInfo> = runCatching { windows }.getOrDefault(emptyList())

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        scope.cancel()
        ProbeState.connected(false)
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
        const val POLL_TAIL_MS = 8_000L
    }
}
