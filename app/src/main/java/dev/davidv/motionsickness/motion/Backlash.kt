// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

/**
 * Mechanical-backlash filter on an accumulated quantity: the output only moves once the input
 * has travelled more than [slack] away from it, then follows 1:1. Small oscillations (hand
 * tremor, grip adjustments) are absorbed entirely, while sustained motion passes with zero
 * latency, unlike a low-pass filter, which would delay every movement.
 *
 * Only the input-output gap is stored, so precision doesn't degrade as the input grows.
 */
class Backlash(private val slack: Float) {
    private var gap = 0f

    /** Feeds an input increment, returns the output increment. */
    fun step(inputDelta: Float): Float {
        val g = gap + inputDelta
        if (g > slack) {
            gap = slack
            return g - slack
        }
        if (g < -slack) {
            gap = -slack
            return g + slack
        }
        gap = g
        return 0f
    }
}
