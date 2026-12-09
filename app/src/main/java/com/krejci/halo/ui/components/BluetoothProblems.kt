package com.krejci.halo.ui.components

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.krejci.halo.ble.DebugTransports
import com.krejci.halo.ui.RingViewModel
import com.krejci.halo.ui.ScanProblem

/**
 * The things that stop Halo from reaching the ring and that the user can fix: Bluetooth switched
 * off, the Nearby devices permission denied, and a scan that found no ring. Shows nothing when all
 * is well, and nothing at all while a debug build uses the fake ring or the PC bridge.
 */
@Composable
fun BluetoothProblems(vm: RingViewModel, onScan: (() -> Unit)? = null, showNoRing: Boolean = false) {
    val context = LocalContext.current
    val scanProblem by vm.scanProblem.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val usesBle = !DebugTransports.AVAILABLE || vm.transportMode == DebugTransports.BLE
    if (!usesBle) return

    var btOn by remember { mutableStateOf(isBluetoothOn(context)) }
    var connectOk by remember { mutableStateOf(hasConnectPermission(context)) }
    var nearbyOk by remember { mutableStateOf(hasNearbyPermission(context)) }
    // The user may fix things in system settings and come back.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        btOn = isBluetoothOn(context); connectOk = hasConnectPermission(context); nearbyOk = hasNearbyPermission(context)
    }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) { btOn = isBluetoothOn(c) }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { context.unregisterReceiver(receiver) }
    }

    // Only after Android actually refused: MainActivity and the scan report it. A fresh install that has
    // not asked yet shows nothing.
    val permissionDenied = scanProblem == ScanProblem.PERMISSION_DENIED && (!connectOk || !nearbyOk)
    Column {
        if (permissionDenied) {
            ProblemCard(
                title = "Nearby devices is off for Halo",
                message = "Android needs this permission so Halo can find and talk to your ring. " +
                    "Open settings, choose Permissions, then Nearby devices, and allow it.",
                tag = "problem_permission",
                actionLabel = "Open settings",
                onAction = { openAppSettings(context) },
            )
            Spacer(Modifier.height(12.dp))
        }
        if (!btOn) {
            ProblemCard(
                title = "Bluetooth is off",
                message = "Halo reaches the ring over Bluetooth. Turn it on to connect and sync.",
                tag = "problem_bluetooth",
                actionLabel = "Turn on",
                onAction = { turnOnBluetooth(context) },
            )
            Spacer(Modifier.height(12.dp))
        }
        if (showNoRing && scanProblem == ScanProblem.NO_RING && !scanning && btOn) {
            ProblemCard(
                title = "No ring found",
                message = "If the ring is paired in Android Bluetooth settings, unpair it; Halo connects " +
                    "without pairing. Also keep the ring close and close any other app that is using it.",
                tag = "problem_no_ring",
                actionLabel = if (onScan != null) "Scan again" else null,
                onAction = onScan,
                secondaryLabel = "Bluetooth settings",
                onSecondary = { openBluetoothSettings(context) },
            )
            Spacer(Modifier.height(12.dp))
        }
    }
}

private fun isBluetoothOn(c: Context): Boolean =
    (c.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager)?.adapter?.isEnabled == true

private fun granted(c: Context, p: String) = ContextCompat.checkSelfPermission(c, p) == PackageManager.PERMISSION_GRANTED

private fun hasConnectPermission(c: Context): Boolean =
    Build.VERSION.SDK_INT < Build.VERSION_CODES.S || granted(c, Manifest.permission.BLUETOOTH_CONNECT)

/** Scan and connect together; before Android 12 a scan needs the location permission instead. */
private fun hasNearbyPermission(c: Context): Boolean =
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        granted(c, Manifest.permission.BLUETOOTH_SCAN) && granted(c, Manifest.permission.BLUETOOTH_CONNECT)
    else granted(c, Manifest.permission.ACCESS_FINE_LOCATION)

private fun openAppSettings(c: Context) {
    runCatching {
        c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

private fun openBluetoothSettings(c: Context) {
    runCatching { c.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

/** Ask Android to switch Bluetooth on; without the permission, open the Bluetooth settings page. */
private fun turnOnBluetooth(c: Context) {
    runCatching { c.startActivity(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .onFailure { openBluetoothSettings(c) }
}
