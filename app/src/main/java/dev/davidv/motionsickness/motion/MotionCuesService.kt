// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.motion

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.SensorManager
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import dev.davidv.motionsickness.MainActivity
import dev.davidv.motionsickness.MotionApp
import dev.davidv.motionsickness.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Hosts the motion-cue overlay for as long as the user wants it visible. Lives as a foreground
 * service because we need the overlay and sensor stream to survive when the launcher activity
 * is no longer in the foreground (the whole point is to draw *over* other apps).
 */
enum class CuesState { Stopped, Running, Paused }

class MotionCuesService : Service() {

    private lateinit var overlay: CueOverlay
    private lateinit var sensorManager: SensorManager
    private var motionEstimator: MotionEstimator? = null

    private val scope = CoroutineScope(Dispatchers.Main)
    private var motionJob: Job? = null

    // Nothing to see while the screen is off, so release the sensors and stop drawing. The windows
    // stay: some devices stop delivering vsync afterwards, and new windows need it to appear.
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (_state.value != CuesState.Running) return
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> {
                    motionEstimator?.stop()
                    overlay.suspend()
                }
                Intent.ACTION_SCREEN_ON -> {
                    overlay.resume()
                    motionEstimator?.start()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        overlay = CueOverlay(this)
        sensorManager = getSystemService(SensorManager::class.java)
        ContextCompat.registerReceiver(
            this,
            screenReceiver,
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
            },
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch {
            (application as MotionApp).settings.settings.collect {
                overlay.setDotColor(it.dotColor)
                overlay.setMode(it.mode)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopSelfCleanly()
                return START_NOT_STICKY
            }
            ACTION_PAUSE -> {
                pause()
                return START_STICKY
            }
        }

        if (!Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }

        val sensors = when (val lookup = findMotionSensors(sensorManager)) {
            is SensorLookup.Available -> lookup.sensors
            is SensorLookup.Missing -> {
                stopSelf()
                return START_NOT_STICKY
            }
        }

        startForeground(CuesState.Running)
        val estimator = motionEstimator ?: MotionEstimator(sensorManager, sensors).also { motionEstimator = it }
        estimator.start()
        overlay.show()
        motionJob?.cancel()
        motionJob = scope.launch { estimator.motion.collectLatest { overlay.setMotion(it) } }
        _state.value = CuesState.Running
        return START_STICKY
    }

    private fun pause() {
        if (_state.value != CuesState.Running) return
        motionJob?.cancel()
        motionJob = null
        motionEstimator?.stop()
        overlay.hide()
        _state.value = CuesState.Paused
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(CuesState.Paused))
    }

    private fun stopSelfCleanly() {
        motionJob?.cancel()
        motionJob = null
        motionEstimator?.stop()
        overlay.hide()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        _state.value = CuesState.Stopped
        unregisterReceiver(screenReceiver)
        scope.cancel()
        motionEstimator?.stop()
        overlay.hide()
        super.onDestroy()
    }

    private fun startForeground(state: CuesState) {
        val notif = buildNotification(state)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, notif)
        }
    }

    private fun buildNotification(state: CuesState): Notification {
        val channelId = "motion_cues"
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(channelId) == null) {
            nm.createNotificationChannel(
                NotificationChannel(
                    channelId,
                    getString(R.string.motion_cues_channel_name),
                    NotificationManager.IMPORTANCE_LOW,
                ).apply { setShowBadge(false) },
            )
        }
        val openAppPi = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val stopPi = PendingIntent.getService(
            this, 1,
            Intent(this, MotionCuesService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val (toggleAction, toggleLabel, text) = when (state) {
            CuesState.Paused -> Triple(
                ACTION_RESUME,
                R.string.motion_cues_notification_resume,
                R.string.motion_cues_notification_text_paused,
            )
            CuesState.Running, CuesState.Stopped -> Triple(
                ACTION_PAUSE,
                R.string.motion_cues_notification_pause,
                R.string.motion_cues_notification_text,
            )
        }
        val togglePi = PendingIntent.getService(
            this, 2,
            Intent(this, MotionCuesService::class.java).setAction(toggleAction),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(getString(R.string.motion_cues_notification_title))
            .setContentText(getString(text))
            .setContentIntent(openAppPi)
            .addAction(0, getString(toggleLabel), togglePi)
            .addAction(0, getString(R.string.motion_cues_notification_stop), stopPi)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val NOTIFICATION_ID = 1001
        const val ACTION_STOP = "dev.davidv.motionsickness.ACTION_STOP"
        const val ACTION_PAUSE = "dev.davidv.motionsickness.ACTION_PAUSE"
        const val ACTION_RESUME = "dev.davidv.motionsickness.ACTION_RESUME"

        private val _state = MutableStateFlow(CuesState.Stopped)
        val state: StateFlow<CuesState> = _state.asStateFlow()

        fun start(context: Context) {
            val intent = Intent(context, MotionCuesService::class.java)
            context.startForegroundService(intent)
        }

        fun pause(context: Context) {
            context.startService(Intent(context, MotionCuesService::class.java).setAction(ACTION_PAUSE))
        }

        fun stop(context: Context) {
            val intent = Intent(context, MotionCuesService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }
}
