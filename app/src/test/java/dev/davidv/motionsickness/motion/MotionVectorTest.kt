// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.PI
import kotlin.math.atan2

class MotionVectorTest {
    private val eps = 1e-5f

    @Test
    fun rotation0_isIdentity() {
        val m = MotionVector(1f, 2f, 3f, 0.5f, 0.1f, 0.2f)
        assertEquals(m, m.inDisplayFrame(DisplayRotation.R0))
    }

    @Test
    fun rotation90_phoneTurnedCounterClockwise() {
        // Phone turned CCW: device +x points world-up, device +y points world-left.
        // World-up in device frame is (1, 0) → roll = atan2(1, 0) = π/2.
        val roll = atan2(1f, 0f)
        // Acceleration toward world-right is along device -y.
        val m = MotionVector(0f, -1f, 0f, roll, 0f, 0f).inDisplayFrame(DisplayRotation.R90)
        assertEquals(1f, m.x, eps)
        assertEquals(0f, m.y, eps)
        assertEquals(0f, m.rollRadians, eps)
    }

    @Test
    fun rotation270_phoneTurnedClockwise() {
        // Phone turned CW: device -x points world-up; world-right is device +y.
        val roll = atan2(-1f, 0f)
        val m = MotionVector(0f, 1f, 0f, roll, 0f, 0f).inDisplayFrame(DisplayRotation.R270)
        assertEquals(1f, m.x, eps)
        assertEquals(0f, m.y, eps)
        assertEquals(0f, normalize(m.rollRadians), eps)
    }

    @Test
    fun rotation180_flipsInPlaneAxes() {
        val m = MotionVector(1f, 2f, 3f, PI.toFloat(), 0.1f, 0.2f).inDisplayFrame(DisplayRotation.R180)
        assertEquals(-1f, m.x, eps)
        assertEquals(-2f, m.y, eps)
        assertEquals(3f, m.outOfPlane, eps)
        assertEquals(0f, m.rollRadians, eps)
        assertEquals(0.1f, m.yawRateRps, eps)
        assertEquals(0.2f, m.pitchRateRps, eps)
    }

    private fun normalize(a: Float): Float {
        val twoPi = (2 * PI).toFloat()
        val r = ((a + PI.toFloat()) % twoPi + twoPi) % twoPi
        return r - PI.toFloat()
    }
}
