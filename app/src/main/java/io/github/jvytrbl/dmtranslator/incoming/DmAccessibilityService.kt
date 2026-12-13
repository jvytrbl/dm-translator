package io.github.jvytrbl.dmtranslator.incoming

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import io.github.jvytrbl.dmtranslator.DmTranslatorApp
import io.github.jvytrbl.dmtranslator.core.incoming.NodeScanner
import io.github.jvytrbl.dmtranslator.core.incoming.ProbeSummary
import io.github.jvytrbl.dmtranslator.core.incoming.ScanNode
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
 * Stage 1.5 readability probe. Read-only: it never calls performAction, dispatchGesture or
 * takeScreenshot. It only counts what it can read in Instagram and checks the foreground window.
 */
class DmAccessibilityService : AccessibilityService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var scanJob: Job? = null
    private var pollJob: Job? = null

    private val container by lazy { (application as DmTranslatorApp).container }
    private val scanner by lazy { NodeScanner(container.validationConfig) }
    private val pipeline by lazy { InputPipeline(container.validationConfig) }

    override fun onServiceConnected() {
        ProbeState.connected(true)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.packageName?.toString() != INSTAGRAM) return
        ProbeState.foreground(true, windowCountSafe())
        startForegroundPoll()
        scanJob?.cancel()
        scanJob = scope.launch {
            delay(DEBOUNCE_MS)
            scan()
        }
    }

    private suspend fun scan() {
        val root = rootInActiveWindow ?: return
        if (root.packageName?.toString() != INSTAGRAM) return
        val arabizi = container.settings.current().arabiziEnabled
        val result = scanner.scan(NodeAdapter(root))
        ProbeState.recordScan(ProbeSummary.from(result, pipeline, arabizi))
    }

    /** Events only arrive from Instagram, so leaving it is detected by checking the window list. */
    private fun startForegroundPoll() {
        if (pollJob?.isActive == true) return
        pollJob = scope.launch {
            while (isActive) {
                delay(POLL_MS)
                val active = instagramActive()
                ProbeState.foreground(active, windowCountSafe())
                if (!active) break
            }
        }
    }

    private fun instagramActive(): Boolean = windowsSafe().any { w ->
        w.isActive && w.type == AccessibilityWindowInfo.TYPE_APPLICATION && w.root?.packageName?.toString() == INSTAGRAM
    }

    private fun windowsSafe(): List<AccessibilityWindowInfo> = runCatching { windows }.getOrDefault(emptyList())

    private fun windowCountSafe(): Int = windowsSafe().size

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
        const val DEBOUNCE_MS = 600L
        const val POLL_MS = 1_000L
    }
}
