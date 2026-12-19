// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness

import android.app.Activity
import android.os.Bundle
import android.util.Log
import dev.davidv.motionsickness.motion.CuesState
import dev.davidv.motionsickness.motion.MotionCuesService

/**
 * Invisible entry point for automation apps (Tasker, Automate, ...). An activity rather than a
 * broadcast receiver because Android 12+ forbids starting a foreground service from the
 * background, and a briefly-visible activity puts the app in the foreground.
 */
class ControlActivity : Activity() {

    private enum class Command(val action: String) {
        Start("dev.davidv.motionsickness.action.START"),
        Stop("dev.davidv.motionsickness.action.STOP"),
        Toggle("dev.davidv.motionsickness.action.TOGGLE"),
        Pause("dev.davidv.motionsickness.action.PAUSE"),
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val command = Command.entries.find { it.action == intent.action }
        if (command == null) {
            Log.w(TAG, "Ignoring unknown action ${intent.action}")
            finish()
            return
        }
        when (command) {
            Command.Start -> MotionCuesService.start(this)
            Command.Stop -> MotionCuesService.stop(this)
            Command.Pause -> MotionCuesService.pause(this)
            Command.Toggle -> when (MotionCuesService.state.value) {
                CuesState.Running -> MotionCuesService.stop(this)
                CuesState.Stopped, CuesState.Paused -> MotionCuesService.start(this)
            }
        }
        finish()
    }

    companion object {
        private const val TAG = "ControlActivity"
    }
}
