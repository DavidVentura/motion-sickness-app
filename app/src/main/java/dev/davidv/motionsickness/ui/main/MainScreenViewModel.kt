// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.davidv.motionsickness.settings.CueSettings
import dev.davidv.motionsickness.settings.SettingsRepository
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class MainScreenViewModel(private val repository: SettingsRepository) : ViewModel() {

    /** `null` until the first read from disk completes. */
    val settings: StateFlow<CueSettings?> =
        repository.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun update(transform: (CueSettings) -> CueSettings) {
        viewModelScope.launch { repository.update(transform) }
    }
}
