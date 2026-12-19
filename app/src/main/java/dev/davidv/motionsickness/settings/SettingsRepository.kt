// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.settings

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class SettingsRepository(private val dataStore: DataStore<Preferences>) {

    val settings: Flow<CueSettings> = dataStore.data.map(::parseCueSettings).distinctUntilChanged()

    suspend fun update(transform: (CueSettings) -> CueSettings) {
        dataStore.edit { prefs -> writeCueSettings(prefs, transform(parseCueSettings(prefs))) }
    }
}
