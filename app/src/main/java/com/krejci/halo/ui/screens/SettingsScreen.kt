package com.krejci.halo.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.krejci.halo.ble.DebugTransports
import com.krejci.halo.ui.CONTENT_MAX_WIDTH
import com.krejci.halo.ui.RingViewModel
import com.krejci.halo.ui.SettingsNav
import com.krejci.halo.ui.SettingsSection
import com.krejci.halo.ui.components.BluetoothProblems
import com.krejci.halo.ui.components.ScreenHeader
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** From this content width up, the jump chips become a section list on the left. */
private val SECTION_LIST_MIN_WIDTH = 720.dp
/** Top padding of the page; the section list uses it too, so both start on one line. */
private val PAGE_TOP = 16.dp
private val SECTION_LIST_WIDTH = 168.dp
private val CARD = RoundedCornerShape(18.dp)

/**
 * The Settings tab: everything that used to live on the Data, Ring, Control and You tabs, as one
 * scrolling page of section cards. Phones get a row of jump chips above the page; wide screens get
 * a section list on the left. Both follow the scroll and jump to a section on tap.
 */
@Composable
fun SettingsScreen(
    vm: RingViewModel, scroll: ScrollState, onExportShare: () -> Unit, onScan: () -> Unit, onOpenAbout: () -> Unit,
) {
    val sections = remember { SettingsNav.sections(developer = DebugTransports.AVAILABLE) }
    val scope = rememberCoroutineScope()
    val tops = remember { mutableStateMapOf<SettingsSection, Int>() }
    var highlighted by remember { mutableStateOf<SettingsSection?>(null) }
    // The section last tapped in the jump row, and the offset its jump ended at (null while moving).
    var pinned by remember { mutableStateOf<SettingsSection?>(null) }
    var pinnedScroll by remember { mutableStateOf<Int?>(null) }
    val slack = with(LocalDensity.current) { 48.dp.roundToPx() }
    val current by remember {
        derivedStateOf {
            val known = sections.map { tops[it] ?: Int.MAX_VALUE }
            val atEnd = scroll.maxValue > 0 && scroll.value >= scroll.maxValue
            val pin = pinned?.let { sections.indexOf(it) }?.takeIf { it >= 0 }
            sections[SettingsNav.currentIndex(known, scroll.value, slack, atEnd, pin, pinnedScroll)]
        }
    }
    val jumpTo: (SettingsSection) -> Unit = { s ->
        scope.launch {
            highlighted = s
            pinned = s; pinnedScroll = null
            // A drag during the jump cancels it; the pin then ends at the next scroll.
            try { tops[s]?.let { scroll.animateScrollTo(it) } } finally { pinnedScroll = scroll.value }
        }
    }
    // Once the reader scrolls away from where a jump ended, the pin is gone for good.
    LaunchedEffect(scroll) {
        snapshotFlow { scroll.value }.collect { v ->
            val at = pinnedScroll
            if (pinned != null && at != null && v != at) { pinned = null; pinnedScroll = null }
        }
    }
    LaunchedEffect(highlighted) {
        if (highlighted != null) { delay(1200); highlighted = null }
    }

    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val wide = maxWidth >= SECTION_LIST_MIN_WIDTH + SECTION_LIST_WIDTH
        val jump = SettingsNav.showJump(sections)
        val page: @Composable (Modifier) -> Unit = { modifier ->
            Column(
                modifier.verticalScroll(scroll).testTag("screen_settings")
                    .padding(start = 18.dp, end = 18.dp, top = PAGE_TOP, bottom = 24.dp),
            ) {
                ScreenHeader("Settings", "Your profile, the ring and the app",
                    "Everything you can change in Halo, on one page. Tap a chip to jump to a section. " +
                        "Changes are saved as you make them.")
                Spacer(Modifier.height(10.dp))
                BluetoothProblems(vm, onScan = onScan, showNoRing = true)
                for (s in sections) {
                    SectionCard(
                        s, highlighted == s,
                        Modifier.onGloballyPositioned { tops[s] = it.positionInParent().y.toInt() },
                    ) {
                        when (s) {
                            SettingsSection.YOU -> YouSection(vm)
                            SettingsSection.APPEARANCE -> AppearanceSection(vm)
                            SettingsSection.RING -> RingSection(vm, onScan)
                            SettingsSection.LOGGING -> LoggingSection(vm)
                            SettingsSection.SYNC -> SyncSection(vm)
                            SettingsSection.ALERTS -> AlertsSection(vm)
                            SettingsSection.CAMERA -> CameraSection(vm)
                            SettingsSection.DATA -> DataSection(vm, onExportShare)
                            SettingsSection.UPDATES -> UpdatesSection()
                            SettingsSection.ABOUT -> AboutLink(onOpenAbout)
                            SettingsSection.DEVELOPER -> DeveloperSection(vm)
                        }
                    }
                }
            }
        }
        if (wide && jump) {
            Row(Modifier.widthIn(max = CONTENT_MAX_WIDTH + SECTION_LIST_WIDTH).fillMaxSize()) {
                SectionList(sections, current, jumpTo, Modifier.width(SECTION_LIST_WIDTH).fillMaxHeight())
                page(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxSize()) {
                if (jump) JumpChips(sections, current, jumpTo)
                page(Modifier.weight(1f).fillMaxWidth())
            }
        }
    }
}

/** Phones: a sideways-scrolling row of chips, one per section, above the page. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun JumpChips(sections: List<SettingsSection>, current: SettingsSection, onJump: (SettingsSection) -> Unit) {
    val row = rememberScrollState()
    Row(
        Modifier.fillMaxWidth().selectableGroup().horizontalScroll(row)
            .padding(horizontal = 14.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (s in sections) {
            val on = s == current
            // Keep the current chip on screen: on a narrow phone the later chips start off the edge.
            val bring = remember { BringIntoViewRequester() }
            LaunchedEffect(on) { if (on) bring.bringIntoView() }
            Box(
                Modifier.bringIntoViewRequester(bring).clip(RoundedCornerShape(50))
                    .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceVariant)
                    .selectable(selected = on, role = Role.Tab) { onJump(s) }
                    .testTag("settings_jump_${s.tag}")
                    .heightIn(min = 48.dp).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    s.chip, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Wide screens: the sections as a list on the left; the current one is marked. */
@Composable
private fun SectionList(sections: List<SettingsSection>, current: SettingsSection, onJump: (SettingsSection) -> Unit, modifier: Modifier) {
    Column(modifier.selectableGroup().verticalScroll(rememberScrollState()).padding(start = 8.dp, top = PAGE_TOP, end = 4.dp)) {
        for (s in sections) {
            val on = s == current
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent)
                    .selectable(selected = on, role = Role.Tab) { onJump(s) }
                    .testTag("settings_jump_${s.tag}")
                    .heightIn(min = 48.dp).padding(horizontal = 14.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    s.chip, style = MaterialTheme.typography.bodyMedium, maxLines = 1,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** One section: a card with a heading, a one-line description and the section's rows. */
@Composable
private fun SectionCard(s: SettingsSection, highlight: Boolean, modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    val border by animateColorAsState(
        if (highlight) MaterialTheme.colorScheme.primary else Color.Transparent, tween(300), label = "section_highlight",
    )
    Card(
        modifier.fillMaxWidth().padding(top = 14.dp).testTag("settings_section_${s.tag}"),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = CARD, border = BorderStroke(2.dp, border),
    ) {
        Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp)) {
            Text(
                s.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onSurface,
            )
            Text(s.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(6.dp))
            content()
        }
    }
}

/** A settings row: a label with a hint under it on the left, a control on the right. At least 56dp tall. */
@Composable
internal fun SettingRow(label: String, hint: String?, modifier: Modifier = Modifier, trailing: @Composable RowScope.() -> Unit = {}) {
    Row(modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onSurface)
            if (!hint.isNullOrBlank()) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        trailing()
    }
}

/** A small group heading inside a section card, such as Goals or Troubleshooting. */
@Composable
internal fun SubHeading(text: String) {
    Text(
        text, Modifier.padding(top = 14.dp, bottom = 2.dp).semantics { heading() },
        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
    )
}
