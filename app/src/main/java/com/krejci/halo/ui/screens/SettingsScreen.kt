package com.krejci.halo.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CameraAlt
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Watch
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.krejci.halo.BuildConfig
import com.krejci.halo.ble.DebugTransports
import com.krejci.halo.ui.CONTENT_MAX_WIDTH
import com.krejci.halo.ui.RingViewModel
import com.krejci.halo.ui.SettingsCategory
import com.krejci.halo.ui.SettingsNav
import com.krejci.halo.ui.SettingsSummaryInput
import com.krejci.halo.ui.components.BluetoothProblems
import com.krejci.halo.ui.components.ScreenHeader
import com.krejci.halo.ui.components.lastSyncedText
import com.krejci.halo.ui.components.ringLabel

/** From this content width up the category list and the open page sit side by side. */
private val LIST_DETAIL_MIN_WIDTH = 720.dp
private val LIST_WIDTH = 300.dp
private val CARD = RoundedCornerShape(18.dp)

private fun icon(c: SettingsCategory): ImageVector = when (c) {
    SettingsCategory.YOU -> Icons.Rounded.Person
    SettingsCategory.RING -> Icons.Rounded.Watch
    SettingsCategory.LOGGING -> Icons.Rounded.Favorite
    SettingsCategory.NOTIFICATIONS -> Icons.Rounded.Notifications
    SettingsCategory.SYNC -> Icons.Rounded.Sync
    SettingsCategory.CAMERA -> Icons.Rounded.CameraAlt
    SettingsCategory.APPEARANCE -> Icons.Rounded.Palette
    SettingsCategory.DATA -> Icons.Rounded.Storage
    SettingsCategory.UPDATES -> Icons.Rounded.SystemUpdate
    SettingsCategory.ABOUT -> Icons.Rounded.Info
    SettingsCategory.DEVELOPER -> Icons.Rounded.Code
}

/**
 * The Settings tab. On a phone it is a short list of categories; a tap opens that category's own
 * page, and system back returns to the list. On wide screens the list stays on the left and the
 * chosen page fills the right. [open] and [listScroll] are held by the caller, so the open page
 * survives a rotation and the list keeps its place when you come back from a page.
 */
@Composable
fun SettingsScreen(
    vm: RingViewModel, open: SettingsCategory?, onOpen: (SettingsCategory?) -> Unit, listScroll: ScrollState,
    onExportShare: () -> Unit, onScan: () -> Unit,
) {
    val categories = remember { SettingsNav.categories(developer = DebugTransports.AVAILABLE) }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("screen_settings"), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= LIST_DETAIL_MIN_WIDTH
        BackHandler(enabled = SettingsNav.backCloses(open, wide)) { onOpen(null) }
        val shown = SettingsNav.shownPage(open, wide, categories)
        if (wide) {
            Row(Modifier.widthIn(max = CONTENT_MAX_WIDTH + LIST_WIDTH).fillMaxSize()) {
                CategoryList(vm, categories, shown, onOpen, listScroll, showProblems = false, Modifier.width(LIST_WIDTH).fillMaxHeight())
                if (shown != null) SettingsPage(shown, vm, null, onExportShare, onScan, Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Box(Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxSize()) {
                if (shown == null) CategoryList(vm, categories, null, onOpen, listScroll, showProblems = true, Modifier.fillMaxSize())
                else SettingsPage(shown, vm, { onOpen(null) }, onExportShare, onScan, Modifier.fillMaxSize())
            }
        }
    }
}

/** The category list: icon, title and one line about the current state. [selected] is marked on wide screens. */
@Composable
private fun CategoryList(
    vm: RingViewModel, categories: List<SettingsCategory>, selected: SettingsCategory?, onOpen: (SettingsCategory?) -> Unit,
    scroll: ScrollState, showProblems: Boolean, modifier: Modifier,
) {
    val conn by vm.conn.collectAsStateWithLifecycle()
    val profile by vm.profile.collectAsStateWithLifecycle()
    val rings by vm.rings().collectAsStateWithLifecycle(emptyList())
    val keepAlive by vm.loggingServiceRunning.collectAsStateWithLifecycle()
    val activeMac by vm.activeMac.collectAsStateWithLifecycle()
    val summaryInput = SettingsSummaryInput(
        goalSteps = profile.goalSteps, goalSleepHours = profile.goalSleepHours,
        ringName = ringLabel(activeMac, rings.firstOrNull { it.mac == activeMac }?.name).takeIf { activeMac.isNotBlank() } ?: "",
        conn = conn, intervalMin = vm.lastInterval, continuousOn = vm.passiveHrEnabled, keepAliveRunning = keepAlive,
        alertsOn = vm.hrAlertsEnabled, autoSync = vm.autoSyncEnabled,
        lastSynced = lastSyncedText(vm.lastSync).replaceFirstChar { it.lowercase() },
        cameraGestureOn = vm.cameraGestureOn, theme = vm.themeMode.label, accent = vm.accent.label,
        version = BuildConfig.VERSION_NAME, transport = if (DebugTransports.AVAILABLE) vm.transportLabel() else "",
    )
    Column(
        modifier.verticalScroll(scroll).padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 24.dp)
            .testTag("settings_list"),
    ) {
        ScreenHeader("Settings", "Your profile, the ring and the app",
            "Pick a category to open its page. Changes are saved as you make them, and the ring tells you when it has taken them.")
        if (showProblems) {
            Spacer(Modifier.height(10.dp))
            BluetoothProblems(vm, onScan = null, showNoRing = false)
        }
        Spacer(Modifier.height(8.dp))
        for (c in categories) CategoryRow(c, SettingsNav.summary(c, summaryInput), c == selected) { onOpen(c) }
    }
}

@Composable
private fun CategoryRow(c: SettingsCategory, summary: String, selected: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(top = 8.dp).clip(CARD)
            .background(if (selected) scheme.primary.copy(alpha = 0.14f) else scheme.surface)
            .selectable(selected = selected, role = Role.Button, onClick = onClick)
            .testTag("settings_cat_${c.tag}")
            .heightIn(min = 64.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(scheme.primary.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) {
            Icon(icon(c), contentDescription = null, tint = scheme.primary, modifier = Modifier.size(22.dp))
        }
        Column(Modifier.weight(1f).padding(start = 14.dp, end = 8.dp)) {
            Text(c.title, fontWeight = FontWeight.SemiBold, color = scheme.onSurface)
            Text(summary, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = scheme.onSurfaceVariant)
    }
}

/** One category's page: a top bar (with a back arrow on phones) and its controls in a card. */
@Composable
private fun SettingsPage(
    c: SettingsCategory, vm: RingViewModel, onBack: (() -> Unit)?, onExportShare: () -> Unit, onScan: () -> Unit, modifier: Modifier,
) {
    // Each page starts at the top. The list's own scroll is held higher up.
    val scroll = rememberSaveable(c, saver = ScrollState.Saver) { ScrollState(0) }
    Column(modifier.testTag("settings_page_${c.tag}")) {
        Row(Modifier.fillMaxWidth().padding(start = if (onBack != null) 6.dp else 18.dp, end = 18.dp, top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (onBack != null) IconButton(onClick = onBack, modifier = Modifier.size(48.dp).testTag("settings_back")) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back to Settings", tint = MaterialTheme.colorScheme.onBackground)
            }
            Text(
                c.title, Modifier.semantics { heading() }, fontSize = MaterialTheme.typography.headlineSmall.fontSize,
                fontWeight = FontWeight.ExtraBold, color = MaterialTheme.colorScheme.onBackground,
            )
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(start = 18.dp, end = 18.dp, top = 4.dp, bottom = 24.dp)) {
            Text(c.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (c == SettingsCategory.RING) {
                Spacer(Modifier.height(8.dp))
                BluetoothProblems(vm, onScan = onScan, showNoRing = true)
            }
            Spacer(Modifier.height(10.dp))
            if (c == SettingsCategory.ABOUT) AboutScreen()
            else Card(
                Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface), shape = CARD,
            ) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 8.dp)) {
                    when (c) {
                        SettingsCategory.YOU -> YouSection(vm)
                        SettingsCategory.RING -> RingSection(vm, onScan)
                        SettingsCategory.LOGGING -> LoggingSection(vm)
                        SettingsCategory.NOTIFICATIONS -> NotificationsSection(vm)
                        SettingsCategory.SYNC -> SyncSection(vm)
                        SettingsCategory.CAMERA -> CameraSection(vm)
                        SettingsCategory.APPEARANCE -> AppearanceSection(vm)
                        SettingsCategory.DATA -> DataSection(vm, onExportShare)
                        SettingsCategory.UPDATES -> UpdatesSection()
                        SettingsCategory.DEVELOPER -> DeveloperSection(vm)
                        SettingsCategory.ABOUT -> Unit
                    }
                }
            }
        }
    }
}

/**
 * A settings row: a label with a hint under it on the left, a control on the right. At least 56dp
 * tall. [hintColor] colours the hint, for a state that needs attention.
 */
@Composable
internal fun SettingRow(
    label: String, hint: String?, modifier: Modifier = Modifier, hintColor: Color = Color.Unspecified,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            if (!hint.isNullOrBlank()) Text(
                hint, style = MaterialTheme.typography.bodySmall,
                color = if (hintColor == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else hintColor,
            )
        }
        trailing()
    }
}

/** A small group heading inside a page card, such as Goals or Troubleshooting. */
@Composable
internal fun SubHeading(text: String) {
    Text(
        text, Modifier.padding(top = 14.dp, bottom = 2.dp).semantics { heading() },
        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
    )
}
