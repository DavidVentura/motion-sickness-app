// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.davidv.motionsickness.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class MotionTileService : TileService() {

    private val scope = CoroutineScope(Dispatchers.Main)
    private var stateJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        stateJob?.cancel()
        stateJob = scope.launch {
            MotionCuesService.state.collect { state ->
                val tile = qsTile ?: return@collect
                tile.state = when (state) {
                    CuesState.Running -> Tile.STATE_ACTIVE
                    CuesState.Stopped, CuesState.Paused -> Tile.STATE_INACTIVE
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    tile.subtitle = if (state == CuesState.Paused) getString(R.string.tile_paused) else null
                }
                tile.updateTile()
            }
        }
    }

    override fun onStopListening() {
        stateJob?.cancel()
        stateJob = null
        super.onStopListening()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onClick() {
        super.onClick()
        when (MotionCuesService.state.value) {
            CuesState.Running -> MotionCuesService.stop(this)
            CuesState.Stopped, CuesState.Paused -> MotionCuesService.start(this)
        }
    }
}
