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
import android.view.Choreographer
import android.view.View
import dev.davidv.motionsickness.settings.DotColor
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * How the dot sizes scale with screen position.
 * - [Uniform]: every dot at the same base size, covering the whole screen.
 * - [Focus]: dots fade to zero near the center and reach full size at the edges/corners, so
 *   the middle of the screen stays clear for content and motion cues stay in peripheral vision.
 */
enum class CueMode { Uniform, Focus }

/**
 * Overlay view that renders the infinite dot field with a hardware-accelerated `Canvas`.
 *
 * Drawing through the View hierarchy (rather than a SurfaceView/GLSurfaceView) matters for more
 * than aesthetics: on Android 12+, only pixels that go through the window's compositor are
 * dimmed by `WindowManager.LayoutParams.alpha`. A SurfaceView renders into a separate
 * SurfaceFlinger layer at 100% opacity regardless of window alpha, so the OS still flags
 * touches as obscured and blocks them from reaching the app below. Canvas-drawn pixels are
 * part of the window and are dimmed correctly, which is what lets the touch-through trick
 * work.
 *
 * The physics runs in a "leveled" isotropic frame whose +y axis tracks world-up projected
 * onto the screen. Positions rotate to screen coords at draw time. One iso unit = half the
 * shorter screen dimension, so rotation is rigid in pixel space regardless of viewport aspect.
 */
class CueOverlayView(context: Context) : View(context) {

    @Volatile private var deviceMotion = MotionVector.ZERO
    // The overlay rotates with the display, so the device-frame motion has to be re-expressed in
    // the display's frame each frame (180° flips don't change the view size, so no resize hook).
    private var frameMotion = MotionVector.ZERO

    private val pixelDensity = context.resources.displayMetrics.density

    private val particles = Array(PARTICLE_COUNT) { Particle() }
    private var halfShortDim = 1f
    private var halfDiag = 1f
    private var centerX = 0f
    private var centerY = 0f

    @Volatile var mode: CueMode = CueMode.Focus

    private var gridVx = 0f
    private var gridVy = 0f
    private var gridOx = 0f
    private var gridOy = 0f
    private var sizeEnvelope = 0f
    private val yawBacklash = Backlash(ROTATION_SLACK_RAD)
    private val pitchBacklash = Backlash(ROTATION_SLACK_RAD)

    private var lastFrameNs = 0L
    private var running = false

    @Volatile var dotColor: DotColor = DotColor.White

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

    init {
        setBackgroundColor(0)
        isClickable = false
        isFocusable = false
    }

    fun setMotion(m: MotionVector) {
        deviceMotion = m
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        halfShortDim = min(w, h) / 2f
        halfDiag = sqrt((w.toFloat() * w + h.toFloat() * h)) / 2f
        centerX = w / 2f
        centerY = h / 2f
        resetParticles()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        running = true
        lastFrameNs = 0L
        Choreographer.getInstance().postFrameCallback(frameCallback)
    }

    override fun onDetachedFromWindow() {
        running = false
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        super.onDetachedFromWindow()
    }

    private val frameCallback: Choreographer.FrameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running) return
            val dt = if (lastFrameNs == 0L) 1f / 60f
                     else ((frameTimeNanos - lastFrameNs) / 1e9f).coerceIn(0.001f, 0.1f)
            lastFrameNs = frameTimeNanos
            frameMotion = deviceMotion.inDisplayFrame(DisplayRotation.fromSurfaceRotation(display.rotation))
            step(dt)
            updateSizeEnvelope(dt)
            invalidate()
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onDraw(canvas: Canvas) {
        val sizeBoost = (1f + sizeEnvelope).coerceIn(1f, SIZE_BOOST_MAX)
        val cosR = cos(frameMotion.rollRadians)
        val sinR = sin(frameMotion.rollRadians)
        val ext = GRID_EXTENT
        val span = 2f * ext

        val focusMode = mode == CueMode.Focus
        for (p in particles) {
            // Apply global grid offset and wrap into the toroidal iso square.
            val lx = wrap(p.homeX + gridOx, ext, span)
            val ly = wrap(p.homeY + gridOy, ext, span)
            // Rigid rotation in iso space.
            val sx = lx * cosR + ly * sinR
            val sy = -lx * sinR + ly * cosR
            // Iso → pixels via uniform scale by halfShortDim. Rigid rotation in iso becomes
            // rigid rotation in pixels. Y flipped (pixel +y is down; iso +y is up).
            val px = centerX + sx * halfShortDim
            val py = centerY - sy * halfShortDim

            var radius = p.size * pixelDensity * sizeBoost * 0.5f
            if (focusMode) {
                val dx = px - centerX
                val dy = py - centerY
                // Normalize by half-diagonal → 0 at center, 1 at corners. Smoothstep gives a
                // clear empty zone in the middle and full-size dots only near the edges.
                val distNorm = sqrt(dx * dx + dy * dy) / halfDiag
                val focus = smoothstep(FOCUS_INNER, FOCUS_OUTER, distNorm)
                if (focus <= 0.01f) continue
                radius *= focus
            }
            when (dotColor) {
                DotColor.White -> canvas.drawCircle(px, py, radius, lightPaint)
                DotColor.Black -> canvas.drawCircle(px, py, radius, darkPaint)
                DotColor.Both -> {
                    val haloRadius = radius * HALO_SCALE
                    haloRect.set(px - haloRadius, py - haloRadius, px + haloRadius, py + haloRadius)
                    canvas.drawBitmap(haloBitmap, null, haloRect, haloPaint)
                    canvas.drawCircle(px, py, radius, lightPaint)
                }
            }
        }
    }

    private fun step(dt: Float) {
        val m = frameMotion
        val cosR = cos(m.rollRadians)
        val sinR = sin(m.rollRadians)
        val driveLx = m.x * cosR - m.y * sinR
        val driveLy = m.x * sinR + m.y * cosR

        gridVx += (-driveLx * DRIVE_GAIN) * dt
        gridVy += (-driveLy * DRIVE_GAIN) * dt
        val damping = exp(-DAMP * dt)
        gridVx *= damping
        gridVy *= damping
        gridOx += gridVx * dt
        gridOy += gridVy * dt

        // Rotation scrolls the grid directly — sustained rotation → sustained flow,
        // stop rotating → flow stops.
        gridOx += yawBacklash.step(m.yawRateRps * dt) * YAW_GAIN
        gridOy += pitchBacklash.step(m.pitchRateRps * dt) * PITCH_GAIN

        val wrapSpan = 2f * GRID_EXTENT
        if (gridOx > GRID_EXTENT) gridOx -= wrapSpan
        else if (gridOx < -GRID_EXTENT) gridOx += wrapSpan
        if (gridOy > GRID_EXTENT) gridOy -= wrapSpan
        else if (gridOy < -GRID_EXTENT) gridOy += wrapSpan
    }

    private fun updateSizeEnvelope(dt: Float) {
        val target = max(0f, frameMotion.outOfPlane) * SIZE_OUT_OF_PLANE_GAIN
        if (target > sizeEnvelope) sizeEnvelope = target
        sizeEnvelope *= exp(-dt / SIZE_RELEASE_SEC)
    }

    private fun resetParticles() {
        val rng = Random(42)
        val spacing = 2f * GRID_EXTENT / GRID_DIM
        var i = 0
        // Staggered layout: odd rows shifted by half a column → hex-like pattern.
        for (row in 0 until GRID_DIM) {
            val rowOffsetX = if (row % 2 == 1) spacing * 0.5f else 0f
            for (col in 0 until GRID_DIM) {
                val nx = (col + 0.5f) * spacing - GRID_EXTENT + rowOffsetX
                val ny = (row + 0.5f) * spacing - GRID_EXTENT
                val jitterX = (rng.nextFloat() - 0.5f) * 0.04f
                val jitterY = (rng.nextFloat() - 0.5f) * 0.04f
                val p = particles[i++]
                p.homeX = nx + jitterX
                p.homeY = ny + jitterY
                p.size = DOT_SIZE_PX * (0.85f + rng.nextFloat() * 0.3f)
            }
        }
    }

    private class Particle {
        var homeX = 0f
        var homeY = 0f
        var size = 0f
    }

    companion object {
        private const val GRID_DIM = 12
        private const val PARTICLE_COUNT = GRID_DIM * GRID_DIM
        private const val GRID_EXTENT = 3.5f

        private const val DRIVE_GAIN = 0.6f
        private const val DAMP = 1.2f
        private const val YAW_GAIN = 1.5f
        private const val PITCH_GAIN = 1.5f
        private const val DOT_SIZE_PX = 8f
        // Rotation (radians) absorbed before the grid starts following; filters hand shake.
        private const val ROTATION_SLACK_RAD = 0.035f

        private const val SIZE_OUT_OF_PLANE_GAIN = 1.2f
        private const val SIZE_RELEASE_SEC = 0.9f
        private const val SIZE_BOOST_MAX = 8f

        // Focus-mode radial falloff: below FOCUS_INNER (normalized distance from center,
        // 0=center 1=corner) dots are invisible; above FOCUS_OUTER they're full size.
        private const val FOCUS_INNER = 0.25f
        private const val FOCUS_OUTER = 0.9f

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

        private fun wrap(v: Float, ext: Float, span: Float): Float {
            var r = (v + ext) % span
            if (r < 0f) r += span
            return r - ext
        }

        private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
            val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
            return t * t * (3f - 2f * t)
        }
    }
}
