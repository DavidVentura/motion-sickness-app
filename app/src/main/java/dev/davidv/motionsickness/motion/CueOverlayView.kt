// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import dev.davidv.motionsickness.settings.DotColor

/** Paints shared by every overlay window. */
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
 * One overlay window's worth of the dot field, rendered with a hardware-accelerated `Canvas`.
 * Draws the dots of the shared [DotLayout] (screen coordinates) that fall inside this window.
 *
 * Drawing through the View hierarchy (rather than a SurfaceView/GLSurfaceView) matters for more
 * than aesthetics: on Android 12+, only pixels that go through the window's compositor are
 * dimmed by `WindowManager.LayoutParams.alpha`. A SurfaceView renders into a separate
 * SurfaceFlinger layer at 100% opacity regardless of window alpha, so the OS still flags
 * touches as obscured and blocks them from reaching the app below. Canvas-drawn pixels are
 * part of the window and are dimmed correctly, which is what lets the touch-through trick
 * work.
 */
class CueOverlayView(
    context: Context,
    private val dots: DotLayout,
    private val painter: DotPainter,
) : View(context) {

    private val screenLocation = IntArray(2)

    init {
        setBackgroundColor(0)
        isClickable = false
        isFocusable = false
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        // The system may shift the window (insets, cutouts), so trust where it actually ended up.
        getLocationOnScreen(screenLocation)
    }

    override fun onDraw(canvas: Canvas) {
        val left = screenLocation[0].toFloat()
        val top = screenLocation[1].toFloat()
        val right = left + width
        val bottom = top + height
        val reach = painter.reachFactor
        canvas.translate(-left, -top)
        for (i in 0 until dots.count) {
            val x = dots.x[i]
            val y = dots.y[i]
            val r = dots.radius[i] * reach
            if (x + r < left || x - r > right || y + r < top || y - r > bottom) continue
            painter.draw(canvas, x, y, dots.radius[i])
        }
    }
}
