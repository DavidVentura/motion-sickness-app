// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

import dev.davidv.motionsickness.settings.CueMode
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

data class ScreenSize(val width: Int, val height: Int) {
    /** Thickness of each strip in [CueMode.Edges]; based on the short side so it survives rotation. */
    val edgeBandPx: Int get() = (min(width, height) * EDGE_BAND_FRACTION).toInt()

    companion object {
        private const val EDGE_BAND_FRACTION = 0.15f
    }
}

/** Screen-space position and radius of every visible dot for one frame. */
class DotLayout(capacity: Int) {
    val x = FloatArray(capacity)
    val y = FloatArray(capacity)
    val radius = FloatArray(capacity)
    var count = 0
}

/**
 * The infinite dot field: physics plus per-frame layout into screen coordinates. Shared by every
 * overlay window so that split layouts (edge strips) stay one coherent field.
 *
 * The physics runs in a "leveled" isotropic frame whose +y axis tracks world-up projected
 * onto the screen. Positions rotate to screen coords at layout time. One iso unit = half the
 * shorter screen dimension, so rotation is rigid in pixel space regardless of viewport aspect.
 */
class CueField(private val pixelDensity: Float) {

    private val homeX = FloatArray(PARTICLE_COUNT)
    private val homeY = FloatArray(PARTICLE_COUNT)
    private val size = FloatArray(PARTICLE_COUNT)

    private var gridVx = 0f
    private var gridVy = 0f
    private var gridOx = 0f
    private var gridOy = 0f
    private var sizeEnvelope = 0f
    private var rollRadians = 0f
    private val yawBacklash = Backlash(ROTATION_SLACK_RAD)
    private val pitchBacklash = Backlash(ROTATION_SLACK_RAD)

    init {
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
                homeX[i] = nx + jitterX
                homeY[i] = ny + jitterY
                size[i] = DOT_SIZE_DP * (0.85f + rng.nextFloat() * 0.3f)
                i++
            }
        }
    }

    /** Advances the physics by [dt] seconds with [m] expressed in the display frame. */
    fun step(m: MotionVector, dt: Float) {
        rollRadians = m.rollRadians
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

        val target = max(0f, m.outOfPlane) * SIZE_OUT_OF_PLANE_GAIN
        if (target > sizeEnvelope) sizeEnvelope = target
        sizeEnvelope *= exp(-dt / SIZE_RELEASE_SEC)
    }

    fun layout(screen: ScreenSize, mode: CueMode, out: DotLayout) {
        val w = screen.width.toFloat()
        val h = screen.height.toFloat()
        val centerX = w / 2f
        val centerY = h / 2f
        val halfShortDim = min(w, h) / 2f
        val halfDiag = sqrt(w * w + h * h) / 2f
        val band = screen.edgeBandPx.toFloat()

        val sizeBoost = (1f + sizeEnvelope).coerceIn(1f, SIZE_BOOST_MAX)
        val cosR = cos(rollRadians)
        val sinR = sin(rollRadians)
        val ext = GRID_EXTENT
        val span = 2f * ext

        var n = 0
        for (i in 0 until PARTICLE_COUNT) {
            // Apply global grid offset and wrap into the toroidal iso square.
            val lx = wrap(homeX[i] + gridOx, ext, span)
            val ly = wrap(homeY[i] + gridOy, ext, span)
            // Rigid rotation in iso space.
            val sx = lx * cosR + ly * sinR
            val sy = -lx * sinR + ly * cosR
            // Iso → pixels via uniform scale by halfShortDim. Rigid rotation in iso becomes
            // rigid rotation in pixels. Y flipped (pixel +y is down; iso +y is up).
            val px = centerX + sx * halfShortDim
            val py = centerY - sy * halfShortDim

            val scale = when (mode) {
                CueMode.Uniform -> 1f
                CueMode.Focus -> {
                    val dx = px - centerX
                    val dy = py - centerY
                    // Normalize by half-diagonal → 0 at center, 1 at corners. Smoothstep gives a
                    // clear empty zone in the middle and full-size dots only near the edges.
                    val distNorm = sqrt(dx * dx + dy * dy) / halfDiag
                    smoothstep(FOCUS_INNER, FOCUS_OUTER, distNorm)
                }
                CueMode.Edges -> {
                    // Shrink to nothing at the inner edge of the strip so dots never get cut
                    // off by the window boundary.
                    val edgeDist = min(min(px, w - px), min(py, h - py))
                    1f - smoothstep(band * EDGE_FULL_FRACTION, band, edgeDist)
                }
            }
            if (scale <= 0.01f) continue
            out.x[n] = px
            out.y[n] = py
            out.radius[n] = size[i] * pixelDensity * sizeBoost * 0.5f * scale
            n++
        }
        out.count = n
    }

    companion object {
        private const val GRID_DIM = 12
        const val PARTICLE_COUNT = GRID_DIM * GRID_DIM
        private const val GRID_EXTENT = 3.5f

        private const val DRIVE_GAIN = 0.6f
        private const val DAMP = 1.2f
        private const val YAW_GAIN = 1.5f
        private const val PITCH_GAIN = 1.5f
        private const val DOT_SIZE_DP = 8f
        // Rotation (radians) absorbed before the grid starts following; filters hand shake.
        private const val ROTATION_SLACK_RAD = 0.035f

        private const val SIZE_OUT_OF_PLANE_GAIN = 1.2f
        private const val SIZE_RELEASE_SEC = 0.9f
        private const val SIZE_BOOST_MAX = 8f

        // Focus-mode radial falloff: below FOCUS_INNER (normalized distance from center,
        // 0=center 1=corner) dots are invisible; above FOCUS_OUTER they're full size.
        private const val FOCUS_INNER = 0.25f
        private const val FOCUS_OUTER = 0.9f

        // Edges mode: dots are full size in the outer part of the strip, shrinking to zero at
        // its inner boundary.
        private const val EDGE_FULL_FRACTION = 0.5f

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
