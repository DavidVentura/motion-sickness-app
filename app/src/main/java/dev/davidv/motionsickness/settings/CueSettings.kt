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

data class CueSettings(val dotColor: DotColor) {
    companion object {
        val DEFAULT = CueSettings(dotColor = DotColor.White)
    }
}

private val DOT_COLOR = stringPreferencesKey("dot_color")

fun parseCueSettings(prefs: Preferences): CueSettings = CueSettings(
    dotColor = prefs[DOT_COLOR]?.let { DotColor.valueOf(it) } ?: CueSettings.DEFAULT.dotColor,
)

fun writeCueSettings(prefs: MutablePreferences, settings: CueSettings) {
    prefs[DOT_COLOR] = settings.dotColor.name
}
