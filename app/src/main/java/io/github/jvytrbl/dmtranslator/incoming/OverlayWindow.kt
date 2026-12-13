package io.github.jvytrbl.dmtranslator.incoming

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.isGone
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import io.github.jvytrbl.dmtranslator.settings.PanelPos

/**
 * A TYPE_ACCESSIBILITY_OVERLAY window owned by the accessibility service (no SYSTEM_ALERT_WINDOW).
 * Not focusable, so the keyboard stays with Instagram and touches outside the window pass through.
 *
 * Expanded: a compact card, inset from the screen edges. Collapsed: a small bubble. Both can be
 * dragged anywhere on screen and are kept fully on screen. Until the user drags it, the card sits at
 * the top of the chat's message list (just under the header). Main thread only.
 */
class OverlayWindow(private val service: AccessibilityService, content: @Composable () -> Unit) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val owner = OverlayOwner()
    private val density = service.resources.displayMetrics.density
    private var added = false

    private var collapsed = false
    private var anchorTop: Int? = null

    /** User-chosen spots as fractions of the screen; null = default spot. */
    private var cardPos: PanelPos? = null
    private var bubblePos: PanelPos? = null

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply { gravity = Gravity.TOP or Gravity.START }

    private val view = ComposeView(service).apply {
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        setContent(content)
        // Keep the window on screen when its content grows (e.g. slang notes opened).
        addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) applyLayout()
        }
    }

    private var hiding = false

    /** Fades in; a fade-out still running is cancelled. */
    fun show() {
        if (!added) {
            wm.addView(view, params)
            owner.resume()
            added = true
            applyLayout()
            view.alpha = 0f
        }
        if (view.visibility != View.VISIBLE || hiding) {
            hiding = false
            view.animate().cancel()
            if (view.visibility != View.VISIBLE) {
                view.alpha = 0f
                view.visibility = View.VISIBLE
            }
        }
        if (view.alpha < 1f) view.animate().alpha(1f).setDuration(FADE_IN_MS).start()
    }

    /** Fades out, then removes the window from view. */
    fun hide() {
        if (!added || view.isGone || hiding) return
        hiding = true
        view.animate().cancel()
        view.animate().alpha(0f).setDuration(FADE_OUT_MS).withEndAction {
            if (hiding) {
                view.visibility = View.GONE
                hiding = false
            }
        }.start()
    }

    /** [top]: the message list's top edge in screen pixels. */
    fun setAnchor(top: Int?, collapsed: Boolean) {
        if (top == anchorTop && collapsed == this.collapsed) return
        anchorTop = top
        this.collapsed = collapsed
        applyLayout()
    }

    /** Restores saved spots; ignored once the user has moved the panel in this session. */
    fun restore(card: PanelPos?, bubble: PanelPos?) {
        if (cardPos == null) cardPos = card
        if (bubblePos == null) bubblePos = bubble
        applyLayout()
    }

    fun resetPositions() {
        cardPos = null
        bubblePos = null
        applyLayout()
    }

    fun moveBy(dx: Float, dy: Float) {
        if (!added) return
        val dm = service.resources.displayMetrics
        val x = (params.x + dx).coerceIn(0f, maxX(dm.widthPixels).toFloat())
        val y = (params.y + dy).coerceIn(0f, maxY(dm.heightPixels).toFloat())
        val pos = PanelPos(x / dm.widthPixels, y / dm.heightPixels)
        if (collapsed) bubblePos = pos else cardPos = pos
        applyLayout()
    }

    /** The current spot (collapsed?, position) to save when a drag ends. */
    fun currentPos(): Pair<Boolean, PanelPos>? = (if (collapsed) bubblePos else cardPos)?.let { collapsed to it }

    private fun applyLayout() {
        if (!added) return
        val dm = service.resources.displayMetrics
        val gap = (GAP_DP * density).toInt()
        val inset = (INSET_DP * density).toInt()
        val anchor = anchorTop ?: (dm.heightPixels * 0.11f).toInt()
        if (collapsed) {
            params.width = WindowManager.LayoutParams.WRAP_CONTENT
            val size = view.width.takeIf { it > 0 } ?: (BUBBLE_DP * density).toInt()
            val p = bubblePos
            params.x = p?.let { (it.x * dm.widthPixels).toInt() } ?: (dm.widthPixels - size - gap)
            params.y = p?.let { (it.y * dm.heightPixels).toInt() } ?: (anchor + gap)
        } else {
            params.width = (dm.widthPixels - 2 * inset).coerceAtMost((MAX_CARD_DP * density).toInt())
            val p = cardPos
            params.x = p?.let { (it.x * dm.widthPixels).toInt() } ?: ((dm.widthPixels - params.width) / 2)
            params.y = p?.let { (it.y * dm.heightPixels).toInt() } ?: (anchor + gap)
        }
        params.x = params.x.coerceIn(0, maxX(dm.widthPixels))
        params.y = params.y.coerceIn(0, maxY(dm.heightPixels))
        runCatching { wm.updateViewLayout(view, params) }
    }

    private fun maxX(screen: Int): Int {
        val w = if (params.width > 0) params.width else view.width
        return (screen - w).coerceAtLeast(0)
    }

    private fun maxY(screen: Int): Int = (screen - view.height).coerceAtLeast(0)

    fun destroy() {
        if (added) runCatching { wm.removeViewImmediate(view) }
        added = false
        owner.destroy()
    }

    private class OverlayOwner : SavedStateRegistryOwner {
        private val registry = LifecycleRegistry(this)
        private val controller = SavedStateRegistryController.create(this)
        override val lifecycle: Lifecycle get() = registry
        override val savedStateRegistry: SavedStateRegistry get() = controller.savedStateRegistry

        init {
            controller.performAttach()
            controller.performRestore(null)
            registry.currentState = Lifecycle.State.CREATED
        }

        fun resume() {
            registry.currentState = Lifecycle.State.RESUMED
        }

        fun destroy() {
            if (registry.currentState != Lifecycle.State.INITIALIZED) registry.currentState = Lifecycle.State.DESTROYED
        }
    }

    private companion object {
        const val GAP_DP = 6
        const val INSET_DP = 6
        const val MAX_CARD_DP = 600
        const val BUBBLE_DP = 48
        const val FADE_IN_MS = 160L
        const val FADE_OUT_MS = 120L
    }
}
