package com.krejci.halo.ui.screens

import com.krejci.halo.ui.components.EmptyHint
import androidx.compose.ui.platform.testTag
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.krejci.halo.data.MetricType
import kotlinx.coroutines.launch
import com.krejci.halo.ui.RingFeedback
import com.krejci.halo.ui.RingViewModel
import com.krejci.halo.ui.SleepColor
import com.krejci.halo.ui.metricColor

/** What is stored, sharing the CSVs, and backup and restore (restore sits in a danger zone). */
@Composable
fun DataSection(vm: RingViewModel, onExportShare: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var backupStatus by remember { mutableStateOf("") }
    var restoreStatus by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }

    val counts = MetricType.entries.map { m -> m to vm.count(m).collectAsStateWithLifecycle(0).value }
    val sleepSegs by vm.sleepCount().collectAsStateWithLifecycle(0)
    if (counts.all { it.second == 0 } && sleepSegs == 0) {
        EmptyHint("Nothing stored yet", "Put the ring on, keep it close, and tap Sync now on Home. Readings show up here.")
    } else Column(Modifier.testTag("stored_counts")) {
        for ((m, c) in counts) DataRow(m.label, "$c pts", metricColor(m))
        DataRow("Sleep", "$sleepSegs segs", SleepColor)
    }

    val saveLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; backupStatus = "Backing up…"
        scope.launch {
            val ok = runCatching {
                val json = vm.exportBackup()
                context.contentResolver.openOutputStream(uri)?.use { it.write(json.toByteArray()) }
                    ?: error("no stream")
            }.isSuccess
            busy = false
            backupStatus = if (ok) "Backed up. Keep this file safe." else "Backup failed."
            vm.notify(RingFeedback.backupResult(ok))
        }
    }
    val openLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) pendingRestore = uri }

    SettingRow("Export & share", "Sends every CSV through the share sheet") {
        OutlinedButton(onClick = { vm.notify(RingFeedback.exportOpened()); onExportShare() }, modifier = Modifier.testTag("export_share")) { Text("Share") }
    }
    SettingRow(
        "Back up",
        backupStatus.ifBlank { "Saves all history and your profile to one file. Only a backup survives an uninstall." },
    ) {
        OutlinedButton(
            onClick = { saveLauncher.launch("halo-backup-${fmtStamp()}.json") },
            enabled = !busy, modifier = Modifier.testTag("backup"),
        ) { Text("Back up") }
    }

    // Danger zone: restore replaces everything in the app.
    val danger = MaterialTheme.colorScheme.error
    Column(
        Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 8.dp)
            .border(1.dp, danger.copy(alpha = 0.5f), RoundedCornerShape(14.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text("Danger zone", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold, color = danger,
            modifier = Modifier.padding(top = 4.dp))
        SettingRow(
            "Restore from backup", restoreStatus.ifBlank { "Replaces all data in Halo with the file you pick" },
            hintColor = if (restoreStatus.startsWith("Restore failed")) danger else Color.Unspecified,
        ) {
            OutlinedButton(
                onClick = { openLauncher.launch(arrayOf("application/json", "*/*")) },
                enabled = !busy, modifier = Modifier.testTag("restore"),
                border = BorderStroke(1.dp, danger),
            ) { Text("Restore", color = danger) }
        }
    }

    val uri = pendingRestore
    if (uri != null) {
        AlertDialog(
            onDismissRequest = { if (!busy) pendingRestore = null },
            confirmButton = {
                TextButton(enabled = !busy, onClick = {
                    busy = true; restoreStatus = "Restoring…"
                    scope.launch {
                        val result = runCatching {
                            val text = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                                ?: error("no stream")
                            vm.importBackup(text)
                        }
                        busy = false
                        pendingRestore = null
                        val records = result.getOrNull()?.total
                        restoreStatus = if (records != null) "Restored $records records." else "Restore failed. Is it a Halo backup file?"
                        vm.notify(RingFeedback.restoreResult(records))
                    }
                }) { Text("Replace & restore") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { pendingRestore = null }) { Text("Cancel") } },
            title = { Text("Restore backup?") },
            text = { Text("This replaces all data currently in the app with the contents of the chosen backup file.") },
        )
    }
}

@Composable
private fun DataRow(name: String, value: String, color: Color) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(12.dp))
        Text(name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = MaterialTheme.typography.bodyMedium.fontSize)
    }
}

private fun fmtStamp() = java.text.SimpleDateFormat("yyyyMMdd-HHmm", java.util.Locale.US).format(java.util.Date())
