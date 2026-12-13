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
 * Not focusable, so the keyboard stays with Instagram and touches outside the panel pass through.
 * Main thread only.
 */
class OverlayWindow(private val service: AccessibilityService, content: @Composable () -> Unit) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private val owner = OverlayOwner()
    private val density = service.resources.displayMetrics.density
    private var added = false

    private val params = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        val dm = service.resources.displayMetrics
        x = (dm.widthPixels - (PANEL_WIDTH_DP + 8) * density).toInt().coerceAtLeast(0)
        y = (dm.heightPixels * 0.15f).toInt()
    }

    private val view = ComposeView(service).apply {
        setViewTreeLifecycleOwner(owner)
        setViewTreeSavedStateRegistryOwner(owner)
        setContent(content)
    }

    fun show() {
        if (!added) {
            wm.addView(view, params)
            owner.resume()
            added = true
        }
        if (view.visibility != View.VISIBLE) view.visibility = View.VISIBLE
    }

    fun hide() {
        if (added && view.visibility != View.GONE) view.visibility = View.GONE
    }

    /** Drag: keep the panel fully on screen. */
    fun moveBy(dx: Float, dy: Float) {
        if (!added) return
        val dm = service.resources.displayMetrics
        params.x = (params.x + dx).toInt().coerceIn(0, (dm.widthPixels - view.width).coerceAtLeast(0))
        params.y = (params.y + dy).toInt().coerceIn(0, (dm.heightPixels - view.height).coerceAtLeast(0))
        wm.updateViewLayout(view, params)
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

    companion object {
        const val PANEL_WIDTH_DP = 300
    }
}
