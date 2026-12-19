// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.settings

import androidx.datastore.preferences.core.mutablePreferencesOf
import org.junit.Assert.assertEquals
import org.junit.Test

class CueSettingsTest {
    @Test
    fun emptyPreferences_parseToDefaults() {
        assertEquals(CueSettings.DEFAULT, parseCueSettings(mutablePreferencesOf()))
    }

    @Test
    fun writtenSettings_roundTrip() {
        val prefs = mutablePreferencesOf()
        val settings = CueSettings(dotColor = DotColor.Both, mode = CueMode.Edges)
        writeCueSettings(prefs, settings)
        assertEquals(settings, parseCueSettings(prefs))
    }
}
