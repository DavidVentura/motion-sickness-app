// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PorterDuff
import android.os.Handler
import android.os.HandlerThread
import android.os.Process
import android.os.SystemClock
import android.view.Choreographer
import dev.davidv.motionsickness.settings.CueMode
import dev.davidv.motionsickness.settings.DotColor

/** Inputs written by the main thread and read by the render thread, one immutable value each. */
class RenderInputs {
    @Volatile var motion = MotionVector.ZERO
    @Volatile var rotation = DisplayRotation.R0
    @Volatile var dotColor = DotColor.White
}

/**
 * Draws the dots straight into the overlay surfaces from its own thread.
 *
 * Frames follow the display's vsync while it arrives. Some devices (seen on a Galaxy S26 with
 * Android 17) stop delivering vsync callbacks to the app after the screen was off, although the
 * overlay is visible. Normal view drawing depends on those callbacks and freezes; here a plain
 * timer takes over until they return.
 */
class CueRenderer(
    private val inputs: RenderInputs,
    private val panes: List<OverlayPane>,
    private val screen: ScreenSize,
    private val mode: CueMode,
    density: Float,
) {
    private val field = CueField(density)
    private val dots = DotLayout(CueField.PARTICLE_COUNT)
    private val painter = DotPainter()

    private val thread = HandlerThread("cue-render", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val handler = Handler(thread.looper)

    @Volatile private var running = true
    private var lastFrameNs = 0L
    private var lastVsyncMs = 0L

    init {
        handler.post {
            lastVsyncMs = SystemClock.uptimeMillis()
            Choreographer.getInstance().postFrameCallback(vsyncCallback)
            handler.postDelayed(timer, VSYNC_TIMEOUT_MS)
        }
    }

    fun stop() {
        running = false
        handler.removeCallbacksAndMessages(null)
        thread.quitSafely()
        // Bounded: a draw stuck in the graphics driver must not hang the main thread.
        thread.join(STOP_TIMEOUT_MS)
    }

    private val vsyncCallback: Choreographer.FrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            Choreographer.getInstance().postFrameCallback(this)
            lastVsyncMs = SystemClock.uptimeMillis()
            drawFrame(frameTimeNanos)
        }
    }

    private val timer = object : Runnable {
        override fun run() {
            if (!running) return
            val now = SystemClock.uptimeMillis()
            val waited = now - lastVsyncMs
            if (waited < VSYNC_TIMEOUT_MS) {
                handler.postDelayed(this, VSYNC_TIMEOUT_MS - waited)
                return
            }
            handler.postAtTime(this, now + TIMER_FRAME_MS)
            drawFrame(System.nanoTime())
        }
    }

    private fun drawFrame(timeNs: Long) {
        val dt = if (lastFrameNs == 0L) 1f / 60f
                 else ((timeNs - lastFrameNs) / 1e9f).coerceIn(0.001f, 0.1f)
        lastFrameNs = timeNs
        field.step(inputs.motion.inDisplayFrame(inputs.rotation), dt)
        field.layout(screen, mode, dots)
        painter.dotColor = inputs.dotColor
        panes.forEach { it.draw(dots, painter) }
    }

    companion object {
        private const val VSYNC_TIMEOUT_MS = 100L
        private const val TIMER_FRAME_MS = 16L
        private const val STOP_TIMEOUT_MS = 300L
    }
}

/** Clears [canvas] and draws the part of [dots] visible in a window placed at [left], [top]. */
internal fun drawDots(canvas: Canvas, left: Int, top: Int, dots: DotLayout, painter: DotPainter) {
    canvas.drawColor(Color.TRANSPARENT, PorterDuff.Mode.CLEAR)
    canvas.translate(-left.toFloat(), -top.toFloat())
    val right = left + canvas.width
    val bottom = top + canvas.height
    val reach = painter.reachFactor
    for (i in 0 until dots.count) {
        val x = dots.x[i]
        val y = dots.y[i]
        val r = dots.radius[i] * reach
        if (x + r < left || x - r > right || y + r < top || y - r > bottom) continue
        painter.draw(canvas, x, y, dots.radius[i])
    }
}
