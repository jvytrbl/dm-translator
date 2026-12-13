package io.github.jvytrbl.dmtranslator.incoming

import android.accessibilityservice.AccessibilityService
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner

/**
 * A TYPE_ACCESSIBILITY_OVERLAY window owned by the accessibility service (no SYSTEM_ALERT_WINDOW).
 * Not focusable, so the keyboard stays with Instagram and touches outside the window pass through.
 *
 * Expanded: a full-width bar whose bottom edge sits just above Instagram's message box
 * (so it rises with the keyboard). Collapsed: a small bubble the user can drag.
 * Main thread only.
 */
class OverlayWindow(private val service: AccessibilityService, content: @Composable () -> Unit) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val owner = OverlayOwner()
    private val density = service.resources.displayMetrics.density
    private var added = false

    private var collapsed = false
    private var anchorTop: Int? = null
    private var bubbleX: Int? = null
    private var bubbleY: Int? = null

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.MATCH_PARENT,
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
        // The bar grows (reply card, "more"): keep its bottom edge on the anchor.
        addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) applyLayout()
        }
    }

    fun show() {
        if (!added) {
            wm.addView(view, params)
            owner.resume()
            added = true
            applyLayout()
        }
        if (view.visibility != View.VISIBLE) view.visibility = View.VISIBLE
    }

    fun hide() {
        if (added && view.visibility != View.GONE) view.visibility = View.GONE
    }

    /** [top]: the message box's top edge in screen pixels. */
    fun setAnchor(top: Int?, collapsed: Boolean) {
        if (top == anchorTop && collapsed == this.collapsed) return
        anchorTop = top
        this.collapsed = collapsed
        applyLayout()
    }

    /** Only the bubble can be dragged; the bar always follows the message box. */
    fun moveBy(dx: Float, dy: Float) {
        if (!added || !collapsed) return
        val dm = service.resources.displayMetrics
        bubbleX = ((bubbleX ?: params.x) + dx).toInt().coerceIn(0, (dm.widthPixels - view.width).coerceAtLeast(0))
        bubbleY = ((bubbleY ?: params.y) + dy).toInt().coerceIn(0, (dm.heightPixels - view.height).coerceAtLeast(0))
        applyLayout()
    }

    private fun applyLayout() {
        if (!added) return
        val dm = service.resources.displayMetrics
        val gap = (GAP_DP * density).toInt()
        val anchor = anchorTop ?: (dm.heightPixels * 0.8f).toInt()
        if (collapsed) {
            params.width = WindowManager.LayoutParams.WRAP_CONTENT
            val size = view.height.takeIf { it > 0 } ?: (BUBBLE_DP * density).toInt()
            params.x = bubbleX ?: (dm.widthPixels - size - gap)
            params.y = bubbleY ?: (anchor - size - gap).coerceAtLeast(0)
        } else {
            params.width = WindowManager.LayoutParams.MATCH_PARENT
            params.x = 0
            params.y = (anchor - view.height - gap).coerceAtLeast(0)
        }
        runCatching { wm.updateViewLayout(view, params) }
    }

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
        const val BUBBLE_DP = 60
    }
}
