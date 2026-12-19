// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

import org.junit.Assert.assertEquals
import org.junit.Test

class BacklashTest {
    private val eps = 1e-6f

    @Test
    fun oscillationWithinSlack_producesNoOutput() {
        val b = Backlash(slack = 0.1f)
        val deltas = listOf(0.05f, -0.1f, 0.08f, -0.03f, 0.09f, -0.15f)
        assertEquals(0f, deltas.sumOf { b.step(it).toDouble() }.toFloat(), eps)
    }

    @Test
    fun sustainedMotion_followsOneToOneAfterSlack() {
        val b = Backlash(slack = 0.1f)
        assertEquals(0f, b.step(0.06f), eps)
        assertEquals(0.02f, b.step(0.06f), eps)
        assertEquals(0.06f, b.step(0.06f), eps)
        assertEquals(0.06f, b.step(0.06f), eps)
    }

    @Test
    fun reversal_absorbsTwiceTheSlack() {
        val b = Backlash(slack = 0.1f)
        b.step(1f)
        assertEquals(0f, b.step(-0.2f), eps)
        assertEquals(-0.05f, b.step(-0.05f), eps)
    }
}
