package com.krejci.halo.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.krejci.halo.ble.Conn
import com.krejci.halo.ble.RingBle
import com.krejci.halo.ui.RingViewModel
import com.krejci.halo.ui.status

/**
 * The ring on Home: connection state, name, last sync and battery, with Sync now. Always shown, so
 * syncing is one tap from the first screen. Ring management lives in Settings.
 */
@Composable
fun RingStatusCard(vm: RingViewModel) {
    val conn by vm.conn.collectAsStateWithLifecycle()
    val battery by vm.battery.collectAsStateWithLifecycle()
    val syncing by vm.syncing.collectAsStateWithLifecycle()
    val syncStatus by vm.syncStatus.collectAsStateWithLifecycle()
    val rings by vm.rings().collectAsStateWithLifecycle(emptyList())
    val activeMac by vm.activeMac.collectAsStateWithLifecycle()
    val ringName = ringLabel(activeMac, rings.firstOrNull { it.mac == activeMac }?.name)
    val hasRing = activeMac.isNotBlank()

    val stateText = when (conn) { Conn.CONNECTED -> "Connected"; Conn.CONNECTING -> "Connecting…"; Conn.DISCONNECTED -> "Not connected" }
    val stateColor = when (conn) {
        Conn.CONNECTED -> MaterialTheme.status.success
        Conn.CONNECTING -> MaterialTheme.status.warning
        Conn.DISCONNECTED -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Card(
        Modifier.fillMaxWidth().testTag("ring_card"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(22.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(stateColor))
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    // The dot alone says nothing to color-blind users, so the state is also written out.
                    Text(stateText, color = stateColor, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                    Text(ringName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface)
                    Text(
                        if (syncing && syncStatus.isNotBlank()) syncStatus else lastSyncedText(vm.lastSync),
                        Modifier.testTag("last_synced").semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2,
                    )
                    // The result of the last sync ("Synced ..." or what failed) stays visible until the next one.
                    val result = if (hasRing) syncStatus else RingBle.NO_RING
                    if (!syncing && result.isNotBlank()) Text(
                        result, Modifier.testTag("sync_result"),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3,
                    )
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val b = battery
                    Text(if (b != null) "${b.level}%" else "–", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold,
                        color = if (b != null && b.level < 20) MaterialTheme.status.danger else MaterialTheme.colorScheme.primary)
                    Text(if (b?.charging == true) "charging" else "battery", style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { vm.sync() }, enabled = !syncing && hasRing, modifier = Modifier.weight(1f).testTag("sync_now")) {
                    if (syncing) {
                        CircularProgressIndicator(Modifier.size(18.dp), color = LocalContentColor.current, strokeWidth = 2.dp)
                        Spacer(Modifier.width(8.dp))
                    }
                    Text(if (syncing) "Syncing…" else "Sync now")
                }
                if (conn == Conn.DISCONNECTED && hasRing) {
                    OutlinedButton(onClick = { vm.readBattery() }, modifier = Modifier.testTag("ring_connect")) { Text("Connect") }
                }
            }
        }
    }
}

/** The ring's saved name, its address when it has no name, or "No ring" when none is set up. */
internal fun ringLabel(activeMac: String, savedName: String?): String = when {
    !savedName.isNullOrBlank() -> savedName
    activeMac.isNotBlank() -> activeMac
    else -> "No ring"
}
