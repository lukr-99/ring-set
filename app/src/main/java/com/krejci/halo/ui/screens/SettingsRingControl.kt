package com.krejci.halo.ui.screens

import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.MediaStore
import android.provider.Settings
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.krejci.halo.ble.ClockSyncState
import com.krejci.halo.ui.RingAction
import com.krejci.halo.ui.RingFeedback
import com.krejci.halo.ui.RingViewModel
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay
import com.krejci.halo.ui.components.lastSyncedText
import androidx.compose.foundation.selection.selectableGroup
import java.text.DateFormat
import java.util.Date

/** The ring's own heart-rate interval, plus Halo's continuous logging and its keep-alive. */
@Composable
fun LoggingSection(vm: RingViewModel) {
    val presets = listOf(1, 3, 5, 10, 30, 60)
    var custom by remember { mutableStateOf("") }
    val customMin = custom.toIntOrNull()
    val customOk = customMin != null && customMin in 1..255
    val ringBusy = vm.actionProgress.collectAsStateWithLifecycle().value != null

    SettingRow("Logging interval", "Lower means more detail and more battery use")
    Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in presets.chunked(3)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (p in row) Preset(p, p == vm.lastInterval, Modifier.weight(1f)) { vm.setInterval(p) }
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedTextField(
                value = custom,
                onValueChange = { custom = it.filter(Char::isDigit).take(3) },
                modifier = Modifier.weight(1f),
                singleLine = true,
                label = { Text("Custom (1 to 255 min)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Button(modifier = Modifier.testTag("interval_set"), onClick = { if (customOk) { vm.setInterval(customMin!!); custom = "" } }, enabled = customOk && !ringBusy) {
                Text("Set")
            }
        }
    }
    RingActionStatus(vm, setOf(RingAction.SET_INTERVAL))
    SettingRow("Reconnect after setting", "Makes a new interval stick") {
        Switch(checked = vm.autoReconnect, onCheckedChange = { vm.updateAuto(it) }, modifier = Modifier.testTag("switch_auto_reconnect"))
    }
    SettingRow("Continuous HR logging", "Saves a reading every minute while Halo runs. Uses more battery.") {
        Switch(checked = vm.passiveHrEnabled, onCheckedChange = { vm.setPassiveHr(it) }, modifier = Modifier.testTag("switch_continuous_hr"))
    }
}

/** Sync now with its result, auto-sync, when the last sync ran, and the ring clock. */
@Composable
fun SyncSection(vm: RingViewModel) {
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val syncStatus by vm.syncStatus.collectAsStateWithLifecycle()
    SettingRow(
        "Sync now",
        if (syncing) syncStatus.ifBlank { "Syncing…" } else syncStatus.ifBlank { "Reads what the ring has stored" },
        Modifier.testTag("sync_result"),
    ) {
        Button(onClick = { vm.sync() }, enabled = !syncing, modifier = Modifier.testTag("sync_now_settings")) {
            Text(if (syncing) "Syncing…" else "Sync now")
        }
    }
    RingActionStatus(vm, setOf(RingAction.CLOCK))
    SettingRow("Auto-sync", "Pulls new data about every ${vm.lastInterval} min while the app is open") {
        Switch(checked = vm.autoSyncEnabled, onCheckedChange = { vm.setAutoSync(it) }, modifier = Modifier.testTag("switch_auto_sync"))
    }
    SettingRow("Last synced", null) {
        Text(lastSyncedText(vm.lastSync).removePrefix("Last synced "), style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    RingClock(vm)
}

@Composable
private fun RingClock(vm: RingViewModel) {
    val clock by vm.clockSync.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val busy = clock.state == ClockSyncState.CONNECTING || clock.state == ClockSyncState.SETTING
    val detail = when (clock.state) {
        ClockSyncState.NOT_CHECKED -> "Sent after every connection and sync. Not confirmed yet in this session."
        ClockSyncState.CONNECTING -> "Connecting to update the ring clock…"
        ClockSyncState.SETTING -> "Writing the phone's current local time…"
        ClockSyncState.CONFIRMED -> {
            val whenText = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
                .format(Date(clock.confirmedAtMs))
            val why = when (clock.source) {
                "connection" -> "after connection"
                "sync" -> "after data sync"
                else -> "manually"
            }
            "Confirmed by the ring $whenText, $why"
        }
        ClockSyncState.FAILED ->
            "The ring did not confirm the time. It may be asleep, out of range or still linked to the QRing app. " +
                "Wake it, close QRing and tap Set now again."
    }
    val failed = clock.state == ClockSyncState.FAILED
    SettingRow(
        "Ring clock", detail, Modifier.padding(bottom = 8.dp),
        hintColor = if (failed) MaterialTheme.colorScheme.error else Color.Unspecified,
    ) {
        OutlinedButton(onClick = { vm.checkAndSetTime() }, enabled = !busy && !syncing && vm.actionProgress.collectAsStateWithLifecycle().value == null, modifier = Modifier.testTag("set_ring_time")) {
            Text(if (busy) "Setting…" else "Set now")
        }
    }
}

/** The keep-alive notification and battery use, then heart-rate alerts and their spike threshold. */
@Composable
fun NotificationsSection(vm: RingViewModel) {
    SubHeading("Keep-alive notification")
    KeepAlive(vm)
    SubHeading("Health alerts")
    AlertsSection(vm)
}

@Composable
private fun AlertsSection(vm: RingViewModel) {
    SettingRow("Heart-rate alerts", "A spike, or a long high heart rate with no activity logged") {
        Switch(checked = vm.hrAlertsEnabled, onCheckedChange = { vm.setHrAlerts(it) }, modifier = Modifier.testTag("switch_hr_alerts"))
    }
    if (vm.hrAlertsEnabled) {
        var thr by remember { mutableStateOf(vm.hrSpike.toString()) }
        var lastNotified by remember { mutableStateOf(vm.hrSpike) }
        // Saved a moment after typing stops, then confirmed once instead of on every digit.
        LaunchedEffect(thr) {
            val v = thr.toIntOrNull() ?: return@LaunchedEffect
            if (v in 90..220) vm.updateHrSpike(v)
            delay(900)
            vm.updateHrSpike(v)
            // Show what was really saved, so the field never disagrees with the message.
            thr = vm.hrSpike.toString()
            if (vm.hrSpike != lastNotified) { lastNotified = vm.hrSpike; vm.notify(RingFeedback.thresholdSaved(vm.hrSpike)) }
        }
        OutlinedTextField(
            value = thr,
            onValueChange = { thr = it.filter(Char::isDigit).take(3) },
            modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            singleLine = true,
            label = { Text("Spike threshold (bpm)") },
            supportingText = { Text("Allowed: 90 to 220. Mark an activity to mute alerts during exercise.") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    }
}

/** Shake or tap the ring to press the shutter of whatever camera is open. */
@Composable
fun CameraSection(vm: RingViewModel) {
    val ctx = LocalContext.current
    val a11y by vm.a11yConnected.collectAsStateWithLifecycle()
    val camOn = vm.cameraGestureOn
    val openCamera = {
        runCatching { ctx.startActivity(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    SettingRow(
        if (a11y) "Accessibility service: on" else "Accessibility service: off",
        "Lets Halo press the shutter in other apps",
    ) {
        OutlinedButton(onClick = { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
            Text(if (a11y) "Settings" else "Turn on")
        }
    }
    SettingRow("Camera gesture", if (camOn) "On. Shake or tap the ring to shoot." else "Off") {
        Switch(checked = camOn, onCheckedChange = { vm.setCameraGesture(it) }, modifier = Modifier.testTag("switch_camera_gesture"))
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { openCamera() }, modifier = Modifier.weight(1f), enabled = camOn) { Text("Open camera") }
        // Opens the camera, then taps the shutter after about 2.5 s.
        OutlinedButton(onClick = { openCamera(); vm.testCameraShutter() }, modifier = Modifier.weight(1f), enabled = a11y) { Text("Test tap") }
    }
    if (!a11y) Text("Turn on the accessibility service first, or the shutter tap won't work.",
        Modifier.padding(bottom = 8.dp),
        fontSize = MaterialTheme.typography.labelSmall.fontSize, color = MaterialTheme.colorScheme.error)
}

/**
 * Full control over the keep-alive: the continuous-logging toggle, whether its foreground service is
 * actually live, a battery-optimisation exemption (so Android stops killing it), and a button to
 * bring the notification back if it was dismissed or the service was killed.
 */
@Composable
private fun KeepAlive(vm: RingViewModel) {
    val ctx = LocalContext.current
    val serviceRunning by vm.loggingServiceRunning.collectAsStateWithLifecycle()
    val logging = vm.passiveHrEnabled
    // Recomputed whenever the toggle or service state changes, and each time Settings is re-entered
    // (e.g. returning from the system battery-optimisation screen).
    val ignoringBattery = remember(logging, serviceRunning) {
        (ctx.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isIgnoringBatteryOptimizations(ctx.packageName) == true
    }

    SettingRow(
        "Keep-alive",
        when {
            serviceRunning -> "Running, notification active"
            logging -> "Logging is on, but the keep-alive isn't running"
            else -> "Off"
        },
    ) {
        val dot = if (serviceRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
    }
    SettingRow(
        if (ignoringBattery) "Battery optimisation: off" else "Battery optimisation: on",
        "If Android keeps stopping the logger, let Halo run in the background.",
    ) {
        OutlinedButton(onClick = { openBatterySettings(ctx) }, enabled = !ignoringBattery) {
            Text(if (ignoringBattery) "Done" else "Fix")
        }
    }
    SettingRow("Re-show notification", "Brings the keep-alive back if you swiped it away", Modifier.padding(bottom = 8.dp)) {
        OutlinedButton(onClick = { vm.restartLoggingService() }, modifier = Modifier.testTag("reshow_notification")) { Text("Show") }
    }
}

/** Ask Android to exempt us from battery optimisation, falling back to the general settings list. */
private fun openBatterySettings(ctx: Context) {
    runCatching {
        ctx.startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
    }.onFailure {
        runCatching {
            ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}

@Composable
private fun Preset(min: Int, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surfaceVariant
    val border = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
    Column(
        modifier.clip(RoundedCornerShape(16.dp)).background(bg).border(1.dp, border, RoundedCornerShape(16.dp))
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp).padding(vertical = 15.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("$min min", fontWeight = FontWeight.Bold, fontSize = MaterialTheme.typography.bodyLarge.fontSize,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
    }
}
