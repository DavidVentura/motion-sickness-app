// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

import dev.davidv.motionsickness.settings.CueMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class OverlayWindowRectsTest {
    private val screen = ScreenSize(1080, 2400)

    @Test
    fun focus_isOneFullScreenWindow() {
        assertEquals(listOf(WindowRect(0, 0, 1080, 2400)), overlayWindowRects(CueMode.Focus, screen))
    }

    @Test
    fun edges_tileTheBorderWithoutOverlapAndLeaveTheCenterUncovered() {
        val rects = overlayWindowRects(CueMode.Edges, screen)
        val band = screen.edgeBandPx
        val borderArea = 1080L * 2400 - (1080L - 2 * band) * (2400L - 2 * band)
        assertEquals(borderArea, rects.sumOf { it.width.toLong() * it.height })
        assertFalse(rects.any { 540 in it.x until it.x + it.width && 1200 in it.y until it.y + it.height })
    }

    @Test
    fun edgeBand_isTheSameInBothOrientations() {
        assertEquals(ScreenSize(1080, 2400).edgeBandPx, ScreenSize(2400, 1080).edgeBandPx)
    }
}
