package com.krejci.halo.ui.screens

import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.krejci.halo.ble.Conn
import com.krejci.halo.ui.components.ringLabel
import com.krejci.halo.ui.status
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import com.krejci.halo.ui.RingAction
import com.krejci.halo.ui.RingViewModel
import com.krejci.halo.ui.components.ChoiceChip

/** Known rings, adding a ring, the reconnect option and the troubleshooting actions. */
@Composable
fun RingSection(vm: RingViewModel, onScan: () -> Unit) {
    val rings by vm.rings().collectAsStateWithLifecycle(emptyList())
    val scanResults by vm.scanResults.collectAsStateWithLifecycle()
    val scanning by vm.scanning.collectAsStateWithLifecycle()
    val busy = vm.actionProgress.collectAsStateWithLifecycle().value != null
    var renaming by remember { mutableStateOf<KnownRingEntity?>(null) }
    var removing by remember { mutableStateOf<KnownRingEntity?>(null) }
    val activeMac by vm.activeMac.collectAsStateWithLifecycle()

    RingConnection(vm)
    RingActionStatus(vm, setOf(RingAction.CHECK, RingAction.RECONNECT, RingAction.RESET))

    SubHeading("Your rings")
    Column(Modifier.selectableGroup()) {
        for (r in rings) {
            val active = r.mac == activeMac
            SettingRow(
                r.name, r.mac,
                Modifier.selectable(selected = active, role = Role.RadioButton) { vm.setActiveRing(r.mac, r.name) },
            ) {
                if (active) Text("Active", color = MaterialTheme.colorScheme.primary, fontSize = MaterialTheme.typography.bodySmall.fontSize, fontWeight = FontWeight.Bold)
                else Text("Use", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = MaterialTheme.typography.bodySmall.fontSize)
                IconButton(onClick = { renaming = r }) {
                    Icon(Icons.Rounded.Edit, "Rename ${r.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                }
                IconButton(onClick = { removing = r }) {
                    Icon(Icons.Rounded.Delete, "Remove ${r.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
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

    SubHeading("Troubleshooting")
    val canAct = !busy && activeMac.isNotBlank()
    SettingRow("Check ring", "Reads the interval the ring has now") {
        OutlinedButton(onClick = { vm.readInterval() }, enabled = canAct, modifier = Modifier.testTag("check_ring")) { Text("Check") }
    }
    SettingRow("Reconnect", "Drops the link, connects again and syncs") {
        OutlinedButton(onClick = { vm.reconnect() }, enabled = canAct, modifier = Modifier.testTag("reconnect")) { Text("Reconnect") }
    }
    SettingRow(
        "Reset measurement",
        "Stuck at 0 min or OFF? Reconnects and sets your interval (${vm.lastInterval} min) again, then reads it back.",
        Modifier.padding(bottom = 8.dp),
    ) {
        OutlinedButton(onClick = { vm.resetMeasurement() }, enabled = canAct, modifier = Modifier.testTag("reset_measurement")) { Text("Reset") }
    }

    renaming?.let { r ->
        RenameDialog(r.name, onDismiss = { renaming = null }) { newName ->
            vm.renameRing(r.mac, newName); renaming = null
        }
    }
    removing?.let { r ->
        RemoveDialog(r.name, inUse = r.mac == activeMac, onDismiss = { removing = null }) {
            vm.removeRing(r.mac); removing = null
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

/** Removing asks first, and says what stays. */
@Composable
private fun RemoveDialog(name: String, inUse: Boolean, onDismiss: () -> Unit, onRemove: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = onRemove, modifier = Modifier.testTag("confirm_remove_ring")) {
                Text("Remove", color = MaterialTheme.status.danger)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        title = { Text("Remove $name?") },
        text = {
            Text(
                "Halo forgets this ring. Everything it measured stays on the phone." +
                    if (inUse) " This is the ring in use, so Halo disconnects and uses no ring until you pick one." else "",
            )
        },
    )
}

/** Connection state and battery of the active ring, at the top of the Ring page. */
@Composable
fun RingConnection(vm: RingViewModel) {
    val conn by vm.conn.collectAsStateWithLifecycle()
    val battery by vm.battery.collectAsStateWithLifecycle()
    val rings by vm.rings().collectAsStateWithLifecycle(emptyList())
    val activeMac by vm.activeMac.collectAsStateWithLifecycle()
    val name = ringLabel(activeMac, rings.firstOrNull { it.mac == activeMac }?.name)
    val stateText = when (conn) { Conn.CONNECTED -> "Connected"; Conn.CONNECTING -> "Connecting…"; Conn.DISCONNECTED -> "Not connected" }
    val stateColor = when (conn) {
        Conn.CONNECTED -> MaterialTheme.status.success
        Conn.CONNECTING -> MaterialTheme.status.warning
        Conn.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val b = battery
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp).testTag("ring_connection"), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(stateColor))
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            // The dot alone says nothing to color-blind users, so the state is also written out.
            Text(stateText, color = stateColor, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
            Text(name, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (b != null) "${b.level}%" else "n/a", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold,
                color = if (b != null && b.level < 20) MaterialTheme.status.danger else MaterialTheme.colorScheme.primary,
            )
            Text(if (b?.charging == true) "charging" else "battery", style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * The progress line of a ring action that is running ("Setting 5 min…", "Reconnecting…"). It shows
 * only for the actions in [actions], so each page shows the ones it started. Results come as
 * snackbars; this line goes away when they do.
 */
@Composable
fun RingActionStatus(vm: RingViewModel, actions: Set<RingAction>) {
    val progress by vm.actionProgress.collectAsStateWithLifecycle()
    val p = progress?.takeIf { it.action in actions } ?: return
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("ring_action_status")
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(p.text, Modifier.padding(start = 10.dp), style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
