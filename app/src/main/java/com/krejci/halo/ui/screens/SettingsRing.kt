package com.krejci.halo.ui.screens

import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.krejci.halo.ble.DebugTransports
import com.krejci.halo.data.KnownRingEntity
import com.krejci.halo.ui.RingViewModel
import com.krejci.halo.ui.components.ChoiceChip

/** Known rings, adding a ring, the reconnect option and the troubleshooting actions. */
@Composable
fun RingSection(vm: RingViewModel, onScan: () -> Unit) {
    val rings by vm.rings().collectAsStateWithLifecycle(emptyList())
    val scanResults by vm.scanResults.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    var renaming by remember { mutableStateOf<KnownRingEntity?>(null) }

    Column(Modifier.selectableGroup()) {
        for (r in rings) {
            val active = r.mac == vm.activeMac()
            SettingRow(
                r.name, r.mac,
                Modifier.selectable(selected = active, role = Role.RadioButton) { vm.setActiveRing(r.mac, r.name) },
            ) {
                if (active) Text("Active", color = MaterialTheme.colorScheme.primary, fontSize = MaterialTheme.typography.bodySmall.fontSize, fontWeight = FontWeight.Bold)
                else Text("Use", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = MaterialTheme.typography.bodySmall.fontSize)
                IconButton(onClick = { renaming = r }) {
                    Icon(Icons.Rounded.Edit, "Rename ${r.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
            }
        }
    }

    if (scanResults.isNotEmpty()) {
        SubHeading("Found nearby")
        for (s in scanResults) {
            SettingRow(s.name, s.mac, Modifier.clickable(role = Role.Button) { vm.setActiveRing(s.mac, s.name) }) {
                Text("${s.rssi} dBm", fontSize = MaterialTheme.typography.bodySmall.fontSize, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    SettingRow("Add a ring nearby", "Scans for rings close to the phone") {
        OutlinedButton(onClick = onScan, enabled = !scanning, modifier = Modifier.testTag("add_ring")) {
            Text(if (scanning) "Scanning…" else "Scan")
        }
    }
    SettingRow("Reconnect after setting", "Makes a new interval stick") {
        Switch(checked = vm.autoReconnect, onCheckedChange = { vm.updateAuto(it) }, modifier = Modifier.testTag("switch_auto_reconnect"))
    }

    SubHeading("Troubleshooting")
    SettingRow("Check ring", "Reads the interval the ring has now") {
        OutlinedButton(onClick = { vm.readInterval() }, modifier = Modifier.testTag("check_ring")) { Text("Check") }
    }
    SettingRow("Reconnect", "Drops the link, connects again and syncs") {
        OutlinedButton(onClick = { vm.reconnect() }, modifier = Modifier.testTag("reconnect")) { Text("Reconnect") }
    }
    SettingRow(
        "Reset measurement",
        "Stuck at 0 min or OFF? Reconnects and sets your interval (${vm.lastInterval} min) again, then reads it back.",
        Modifier.padding(bottom = 8.dp),
    ) {
        OutlinedButton(onClick = { vm.resetMeasurement() }, modifier = Modifier.testTag("reset_measurement")) { Text("Reset") }
    }

    renaming?.let { r ->
        RenameDialog(r.name, onDismiss = { renaming = null }) { newName ->
            vm.renameRing(r.mac, newName); renaming = null
        }
    }
}

/** Debug builds only: pick how the app reaches the ring (see docs/ring-bridge.md). */
@Composable
fun DeveloperSection(vm: RingViewModel) {
    SettingRow("Ring link", "How the app reaches the ring")
    Row(Modifier.fillMaxWidth().selectableGroup()) {
        val labels = mapOf(DebugTransports.BLE to "Bluetooth", "fake" to "Fake ring", "bridge" to "PC bridge")
        DebugTransports.MODES.forEachIndexed { i, mode ->
            if (i > 0) Spacer(Modifier.size(8.dp))
            ChoiceChip(labels[mode] ?: mode, vm.transportMode == mode, Modifier.weight(1f)) { vm.selectTransport(mode) }
        }
    }
    Text(
        vm.transportLabel(), Modifier.padding(top = 8.dp, bottom = 8.dp),
        fontSize = MaterialTheme.typography.bodySmall.fontSize, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun RenameDialog(current: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var name by remember { mutableStateOf(current) }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = { if (name.isNotBlank()) onSave(name.trim()) }, enabled = name.isNotBlank()) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Rename ring") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(30) },
                singleLine = true,
                label = { Text("Name") },
            )
        },
    )
}
