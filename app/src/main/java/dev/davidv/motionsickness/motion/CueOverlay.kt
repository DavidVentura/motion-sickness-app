// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Message
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import dev.davidv.motionsickness.settings.CueMode
import dev.davidv.motionsickness.settings.DotColor

data class WindowRect(val x: Int, val y: Int, val width: Int, val height: Int)

/**
 * Overlay windows needed for [mode]. Android flags a touch as obscured whenever it lands inside
 * another app's visible window, so [CueMode.Edges] uses four strips and leaves the middle of the
 * screen window-free. Top and bottom strips own the corners.
 */
fun overlayWindowRects(mode: CueMode, screen: ScreenSize): List<WindowRect> {
    val w = screen.width
    val h = screen.height
    return when (mode) {
        CueMode.Uniform, CueMode.Focus -> listOf(WindowRect(0, 0, w, h))
        CueMode.Edges -> {
            val band = screen.edgeBandPx
            listOf(
                WindowRect(0, 0, w, band),
                WindowRect(0, h - band, w, band),
                WindowRect(0, band, band, h - 2 * band),
                WindowRect(w - band, band, band, h - 2 * band),
            )
        }
    }
}

/**
 * Owns the overlay windows and the [CueRenderer] that draws into them. Must be used from the main
 * thread.
 */
class CueOverlay(private val context: Context) {

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)

    /**
     * The windows and the thread they live on. Views are laid out on their thread's vsync, so a
     * fresh thread per set gives it a working vsync even if the main thread stopped getting any.
     */
    private class WindowSet(val thread: HandlerThread, val panes: List<OverlayPane>)

    private val inputs = RenderInputs()
    private var windows: WindowSet? = null
    private var renderer: CueRenderer? = null

    private var mode = CueMode.Focus
    private var screen = readScreenSize()
    private var shown = false
    private var suspended = false

    fun setMotion(m: MotionVector) {
        inputs.motion = m
    }

    fun setDotColor(color: DotColor) {
        inputs.dotColor = color
    }

    fun setMode(newMode: CueMode) {
        if (newMode == mode) return
        mode = newMode
        if (shown) rebuild()
    }

    fun show() {
        if (shown) return
        shown = true
        suspended = false
        inputs.motion = MotionVector.ZERO
        readDisplay()
        rebuild()
        displayManager.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
    }

    fun hide() {
        if (!shown) return
        shown = false
        displayManager.unregisterDisplayListener(displayListener)
        stopRenderer()
        removeWindows()
    }

    /** Screen went off: stop drawing but keep the windows, creating new ones may stall later. */
    fun suspend() {
        suspended = true
        stopRenderer()
    }

    fun resume() {
        if (!shown) return
        suspended = false
        inputs.motion = MotionVector.ZERO
        val old = screen
        readDisplay()
        if (screen != old) rebuild() else startRenderer()
    }

    private fun rebuild() {
        stopRenderer()
        removeWindows()
        addWindows()
        if (!suspended) startRenderer()
    }

    private fun startRenderer() {
        stopRenderer()
        val panes = windows?.panes ?: return
        renderer = CueRenderer(inputs, panes, screen, mode, context.resources.displayMetrics.density)
    }

    private fun stopRenderer() {
        renderer?.stop()
        renderer = null
    }

    private fun readDisplay() {
        screen = readScreenSize()
        // The overlay rotates with the display, so the device-frame motion has to be re-expressed
        // in the display's frame.
        inputs.rotation = DisplayRotation.fromSurfaceRotation(display.rotation)
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            val old = screen
            readDisplay()
            if (screen != old) rebuild()
        }
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
    }

    private fun addWindows() {
        val rects = overlayWindowRects(mode, screen)
        val panes = rects.map { OverlayPane(context) }
        val thread = HandlerThread("cue-windows").apply { start() }
        Handler(thread.looper).post {
            panes.forEachIndexed { i, pane -> pane.attach(windowManager, windowParams(rects[i])) }
        }
        windows = WindowSet(thread, panes)
    }

    private fun removeWindows() {
        val old = windows ?: return
        windows = null
        // Views may only be removed on the thread that added them.
        val handler = Handler(old.thread.looper)
        val removal = Message.obtain(handler) {
            old.panes.forEach { it.detach(windowManager) }
            old.thread.quitSafely()
        }
        // A layout still waiting for vsync holds back ordinary messages, asynchronous ones pass.
        removal.isAsynchronous = true
        handler.sendMessage(removal)
    }

    // Real size: the overlay covers system bars too. WindowMetrics would need a visual context.
    @Suppress("DEPRECATION")
    private fun readScreenSize(): ScreenSize {
        val p = Point()
        display.getRealSize(p)
        return ScreenSize(p.x, p.y)
    }

    private fun windowParams(rect: WindowRect) = WindowManager.LayoutParams(
        rect.width,
        rect.height,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_FULLSCREEN,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = rect.x
        y = rect.y
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            fitInsetsTypes = 0
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // Android 12+ (API 31) only tags touches as "obscured" — which security-sensitive
        // views reject — if the overlay window's alpha is above ~0.8. Setting it just below
        // that threshold lets taps fall through to apps below. The slight dimming is barely
        // noticeable in practice.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alpha = 0.79f
        }
    }
}
