// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.settings

import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey

/**
 * - [White]: light dots, for dark content.
 * - [Black]: dark dots, for light content.
 * - [Both]: light dots with a soft dark halo, visible on any background.
 */
enum class DotColor { White, Black, Both }

/**
 * How the dot sizes scale with screen position.
 * - [Uniform]: every dot at the same base size, covering the whole screen.
 * - [Focus]: dots fade to zero near the center and reach full size at the edges/corners, so
 *   the middle of the screen stays clear for content and motion cues stay in peripheral vision.
 * - [Edges]: dots only in strips along the screen edges, each its own overlay window, so touches
 *   in the middle reach apps that reject touches under an overlay.
 */
enum class CueMode { Uniform, Focus, Edges }

data class CueSettings(val dotColor: DotColor, val mode: CueMode) {
    companion object {
        val DEFAULT = CueSettings(dotColor = DotColor.White, mode = CueMode.Focus)
    }
}

private val DOT_COLOR = stringPreferencesKey("dot_color")
private val MODE = stringPreferencesKey("mode")

fun parseCueSettings(prefs: Preferences): CueSettings = CueSettings(
    dotColor = prefs[DOT_COLOR]?.let { DotColor.valueOf(it) } ?: CueSettings.DEFAULT.dotColor,
    mode = prefs[MODE]?.let { CueMode.valueOf(it) } ?: CueSettings.DEFAULT.mode,
)

fun writeCueSettings(prefs: MutablePreferences, settings: CueSettings) {
    prefs[DOT_COLOR] = settings.dotColor.name
    prefs[MODE] = settings.mode.name
}
