// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

import android.content.Context
import android.graphics.PixelFormat
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Choreographer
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
 * Owns the overlay windows and the per-frame loop: steps the shared [CueField] once per frame
 * and lets every window draw its part of it. Must be used from the main thread.
 */
class CueOverlay(private val context: Context) {

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private val displayManager = context.getSystemService(DisplayManager::class.java)
    private val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)

    private val field = CueField(context.resources.displayMetrics.density)
    private val dots = DotLayout(CueField.PARTICLE_COUNT)
    private val painter = DotPainter()
    private var views: List<CueOverlayView> = emptyList()

    private var mode = CueMode.Focus
    private var screen = readScreenSize()
    // The overlay rotates with the display, so the device-frame motion has to be re-expressed in
    // the display's frame every frame.
    private var rotation = DisplayRotation.fromSurfaceRotation(display.rotation)
    private var deviceMotion = MotionVector.ZERO

    private var shown = false
    private var lastFrameNs = 0L

    fun setMotion(m: MotionVector) {
        deviceMotion = m
    }

    fun setDotColor(color: DotColor) {
        painter.dotColor = color
    }

    fun setMode(newMode: CueMode) {
        if (newMode == mode) return
        mode = newMode
        if (shown) rebuildWindows()
    }

    fun show() {
        if (shown) return
        shown = true
        screen = readScreenSize()
        rotation = DisplayRotation.fromSurfaceRotation(display.rotation)
        rebuildWindows()
        displayManager.registerDisplayListener(displayListener, Handler(Looper.getMainLooper()))
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    fun hide() {
        if (!shown) return
        shown = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        displayManager.unregisterDisplayListener(displayListener)
        removeWindows()
    }

    private val frameCallback: Choreographer.FrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!shown) return
            val dt = if (lastFrameNs == 0L) 1f / 60f
                     else ((frameTimeNanos - lastFrameNs) / 1e9f).coerceIn(0.001f, 0.1f)
            lastFrameNs = frameTimeNanos
            field.step(deviceMotion.inDisplayFrame(rotation), dt)
            field.layout(screen, mode, dots)
            views.forEach { it.invalidate() }
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            rotation = DisplayRotation.fromSurfaceRotation(display.rotation)
            val newScreen = readScreenSize()
            if (newScreen == screen) return
            screen = newScreen
            rebuildWindows()
        }
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
    }

    private fun rebuildWindows() {
        removeWindows()
        views = overlayWindowRects(mode, screen).map { rect ->
            val view = CueOverlayView(context, dots, painter)
            windowManager.addView(view, windowParams(rect))
            view
        }
    }

    private fun removeWindows() {
        views.forEach { windowManager.removeView(it) }
        views = emptyList()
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
