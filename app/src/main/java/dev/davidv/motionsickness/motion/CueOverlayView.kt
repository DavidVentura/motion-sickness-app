// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

import android.app.Dialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.Surface
import android.view.SurfaceHolder
import android.view.View
import android.view.WindowManager
import dev.davidv.motionsickness.settings.DotColor

/** Paints shared by every overlay window. Used by one render thread at a time. */
class DotPainter {
    var dotColor: DotColor = DotColor.White

    // Opaque on purpose: the window alpha (0.79, required for touch pass-through) already
    // dims everything, and any paint alpha on top of that makes the dots too faint.
    private val lightPaint = Paint().apply {
        isAntiAlias = true
        color = Color.WHITE
        style = Paint.Style.FILL
    }
    private val darkPaint = Paint().apply {
        isAntiAlias = true
        color = Color.BLACK
        style = Paint.Style.FILL
    }
    private val haloPaint = Paint().apply { isFilterBitmap = true }
    private val haloBitmap = renderHalo()
    private val haloRect = RectF()

    fun draw(canvas: Canvas, x: Float, y: Float, radius: Float) {
        when (dotColor) {
            DotColor.White -> canvas.drawCircle(x, y, radius, lightPaint)
            DotColor.Black -> canvas.drawCircle(x, y, radius, darkPaint)
            DotColor.Both -> {
                val haloRadius = radius * HALO_SCALE
                haloRect.set(x - haloRadius, y - haloRadius, x + haloRadius, y + haloRadius)
                canvas.drawBitmap(haloBitmap, null, haloRect, haloPaint)
                canvas.drawCircle(x, y, radius, lightPaint)
            }
        }
    }

    /** How far beyond its radius a dot paints, for culling. */
    val reachFactor: Float get() = if (dotColor == DotColor.Both) HALO_SCALE else 1f

    companion object {
        // Halo outer radius relative to the dot radius, and the halo's peak opacity at the dot edge.
        private const val HALO_SCALE = 1.8f
        private const val HALO_ALPHA = 0.6f
        private const val HALO_BITMAP_PX = 64

        private fun renderHalo(): Bitmap {
            val bitmap = Bitmap.createBitmap(HALO_BITMAP_PX, HALO_BITMAP_PX, Bitmap.Config.ARGB_8888)
            val half = HALO_BITMAP_PX / 2f
            val dark = Color.argb(HALO_ALPHA, 0f, 0f, 0f)
            val coreEdge = 1f / HALO_SCALE
            val paint = Paint().apply {
                isAntiAlias = true
                shader = RadialGradient(
                    half, half, half,
                    intArrayOf(dark, dark, Color.TRANSPARENT),
                    floatArrayOf(0f, coreEdge, 1f),
                    Shader.TileMode.CLAMP,
                )
            }
            Canvas(bitmap).drawCircle(half, half, half, paint)
            return bitmap
        }
    }
}

/**
 * One overlay window whose surface [CueRenderer] draws into from its own thread, so it keeps
 * updating even when the system stops driving the view hierarchy.
 *
 * It takes over the window's own surface instead of adding a SurfaceView: that would be a second
 * layer over the same area, and Android blocks touches to other apps below it no matter how
 * transparent the window is.
 */
class OverlayPane(private val context: Context) : SurfaceHolder.Callback2 {

    // Window thread only.
    private var decor: View? = null
    private val screenLocation = IntArray(2)

    private val lock = Any()
    private var surface: Surface? = null
    private var left = 0
    private var top = 0

    /** Call on the window thread. */
    fun attach(windowManager: WindowManager, params: WindowManager.LayoutParams) {
        // Only a Window can hand over its surface. The dialog merely provides one and is never shown.
        val window = Dialog(context, android.R.style.Theme_Translucent_NoTitleBar).window ?: return
        window.takeSurface(this)
        val view = window.decorView
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateLocation() }
        decor = view
        windowManager.addView(view, params)
    }

    /** Call on the window thread. */
    fun detach(windowManager: WindowManager) {
        // Not isAttachedToWindow: that only turns true with the first vsync-driven layout.
        decor?.let { if (it.parent != null) windowManager.removeViewImmediate(it) }
        decor = null
        synchronized(lock) { surface = null }
    }

    // The system may shift the window (insets, cutouts), so trust where it actually ended up.
    private fun updateLocation() {
        decor?.getLocationOnScreen(screenLocation)
        synchronized(lock) {
            left = screenLocation[0]
            top = screenLocation[1]
        }
    }

    override fun surfaceCreated(holder: SurfaceHolder) {}

    override fun surfaceRedrawNeeded(holder: SurfaceHolder) {}

    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
        updateLocation()
        synchronized(lock) { surface = holder.surface }
    }

    override fun surfaceDestroyed(holder: SurfaceHolder) {
        // Waits for a draw in progress; the surface must not be touched after this returns.
        synchronized(lock) { surface = null }
    }

    /** Call on the render thread. Does nothing while there is no surface. */
    fun draw(dots: DotLayout, painter: DotPainter) {
        synchronized(lock) {
            val s = surface?.takeIf { it.isValid } ?: return
            // The surface can still be torn down underneath us; the next frame simply tries again.
            runCatching {
                val canvas = s.lockHardwareCanvas()
                try {
                    drawDots(canvas, left, top, dots, painter)
                } finally {
                    s.unlockCanvasAndPost(canvas)
                }
            }
        }
    }
}
