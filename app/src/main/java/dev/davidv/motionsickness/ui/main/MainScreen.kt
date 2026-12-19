// SPDX-FileCopyrightText: 2026 David Ventura
// SPDX-License-Identifier: GPL-3.0-only

package dev.davidv.motionsickness.ui.main

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.SensorManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.navigation3.runtime.NavKey
import dev.davidv.motionsickness.R
import dev.davidv.motionsickness.motion.CuesState
import dev.davidv.motionsickness.motion.MotionCuesService
import dev.davidv.motionsickness.motion.MotionSensorKind
import dev.davidv.motionsickness.motion.SensorLookup
import dev.davidv.motionsickness.motion.findMotionSensors
import dev.davidv.motionsickness.settings.CueMode
import dev.davidv.motionsickness.settings.CueSettings
import dev.davidv.motionsickness.settings.DotColor
import dev.davidv.motionsickness.theme.MyApplicationTheme

@Composable
fun MainScreen(
    viewModel: MainScreenViewModel,
    onItemClick: (NavKey) -> Unit,
    modifier: Modifier = Modifier,
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    MainScreenContent(settings = settings, onUpdateSettings = viewModel::update, modifier = modifier)
}

@Composable
private fun MainScreenContent(
    settings: CueSettings?,
    onUpdateSettings: ((CueSettings) -> CueSettings) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var overlayGranted by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var notifGranted by remember { mutableStateOf(hasNotificationPermission(context)) }
    val cuesState by MotionCuesService.state.collectAsStateWithLifecycle()
    val sensorLookup = remember { findMotionSensors(context.getSystemService(SensorManager::class.java)) }

    // Permissions can change while we're backgrounded (user toggled them in Settings).
    // Re-query on resume so the UI stays honest.
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                overlayGranted = Settings.canDrawOverlays(context)
                notifGranted = hasNotificationPermission(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val overlayLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) {
        overlayGranted = Settings.canDrawOverlays(context)
    }

    val notifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted -> notifGranted = granted }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.main_title), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.main_subtitle), style = MaterialTheme.typography.bodyMedium)

        Spacer(Modifier.height(8.dp))

        if (sensorLookup is SensorLookup.Missing) {
            Text(
                stringResource(R.string.main_missing_sensors, sensorLookup.kinds.joinToString { sensorName(it) }),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
        }

        if (!overlayGranted) {
            Button(
                onClick = {
                    val intent = Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${context.packageName}"),
                    )
                    overlayLauncher.launch(intent)
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.main_grant_overlay)) }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !notifGranted) {
            Button(
                onClick = { notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS) },
                modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.outlinedButtonColors(),
            ) { Text("Allow notifications") }
        }

        Spacer(Modifier.height(8.dp))

        when (cuesState) {
            CuesState.Stopped -> Button(
                onClick = { MotionCuesService.start(context) },
                enabled = overlayGranted && sensorLookup is SensorLookup.Available,
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.main_start)) }
            CuesState.Running, CuesState.Paused -> {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (cuesState == CuesState.Running) {
                        OutlinedButton(
                            onClick = { MotionCuesService.pause(context) },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.main_pause)) }
                    } else {
                        OutlinedButton(
                            onClick = { MotionCuesService.start(context) },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.main_resume)) }
                    }
                    Button(
                        onClick = { MotionCuesService.stop(context) },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.main_stop)) }
                }
            }
        }

        if (settings != null) {
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.settings_dot_color), style = MaterialTheme.typography.titleSmall)
            ChoiceRow(
                options = DotColor.entries,
                selected = settings.dotColor,
                label = { stringResource(dotColorLabel(it)) },
                onSelect = { color -> onUpdateSettings { it.copy(dotColor = color) } },
            )
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.settings_mode), style = MaterialTheme.typography.titleSmall)
            ChoiceRow(
                options = listOf(CueMode.Focus, CueMode.Edges, CueMode.Uniform),
                selected = settings.mode,
                label = { stringResource(modeLabel(it)) },
                onSelect = { mode -> onUpdateSettings { it.copy(mode = mode) } },
            )
            Text(stringResource(R.string.mode_edges_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun <T> ChoiceRow(
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, option ->
            SegmentedButton(
                selected = option == selected,
                onClick = { onSelect(option) },
                shape = SegmentedButtonDefaults.itemShape(index, options.size),
            ) { Text(label(option)) }
        }
    }
}

private fun modeLabel(mode: CueMode): Int = when (mode) {
    CueMode.Focus -> R.string.mode_focus
    CueMode.Edges -> R.string.mode_edges
    CueMode.Uniform -> R.string.mode_uniform
}

private fun dotColorLabel(color: DotColor): Int = when (color) {
    DotColor.White -> R.string.dot_color_white
    DotColor.Black -> R.string.dot_color_black
    DotColor.Both -> R.string.dot_color_both
}

private fun sensorName(kind: MotionSensorKind): String = when (kind) {
    MotionSensorKind.LinearAcceleration -> "linear acceleration"
    MotionSensorKind.GameRotationVector -> "game rotation vector"
    MotionSensorKind.Gyroscope -> "gyroscope"
}

private fun hasNotificationPermission(context: android.content.Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
    return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED
}

@Preview(showBackground = true)
@Composable
fun MainScreenPreview() {
    MyApplicationTheme { MainScreenContent(settings = CueSettings.DEFAULT, onUpdateSettings = {}) }
}
