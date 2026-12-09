package com.krejci.halo.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Adjust
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.FitnessCenter
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.ShowChart
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.krejci.halo.ui.screens.AboutScreen
import com.krejci.halo.ui.screens.ActivityScreen
import com.krejci.halo.ui.screens.ControlScreen
import com.krejci.halo.ui.screens.DataScreen
import com.krejci.halo.ui.screens.OverviewScreen
import com.krejci.halo.ui.screens.ProfileScreen
import com.krejci.halo.ui.screens.RingScreen
import com.krejci.halo.ui.screens.SleepScreen
import com.krejci.halo.ui.screens.StatsScreen

/** The app's top-level tabs. */
enum class Screen(val label: String, val icon: ImageVector) {
    OVERVIEW("Home", Icons.Rounded.Dashboard),
    STATS("Stats", Icons.Rounded.ShowChart),
    ACTIVITY("Activity", Icons.Rounded.FitnessCenter),
    SLEEP("Sleep", Icons.Rounded.Bedtime),
    DATA("Data", Icons.Rounded.Sync),
    RING("Ring", Icons.Rounded.Adjust),
    CONTROL("Control", Icons.Rounded.Tune),
    PROFILE("You", Icons.Rounded.Person),
    ;

    /** Lower-case name used in test tags: `nav_home`, `screen_home`. */
    val tag: String get() = label.lowercase()
}

/** From this width up (landscape phones, tablets) the tabs sit in a side rail. */
private const val RAIL_MIN_WIDTH_DP = 600
/** Content never gets wider than this, so lines stay readable on big screens. */
private val CONTENT_MAX_WIDTH = 760.dp

@OptIn(ExperimentalComposeUiApi::class, ExperimentalLayoutApi::class)
@Composable
fun App(vm: RingViewModel, onExportShare: () -> Unit, onScan: () -> Unit) {
    var screen by rememberSaveable { mutableStateOf(Screen.OVERVIEW) }
    var showAbout by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showAbout) { showAbout = false }
    val wide = LocalConfiguration.current.screenWidthDp >= RAIL_MIN_WIDTH_DP
    val select = { s: Screen -> screen = s; showAbout = false }

    val content: @Composable (Modifier) -> Unit = { modifier ->
        ScreenHost(screen, showAbout, vm, onExportShare, onScan, { showAbout = true }, { showAbout = false }, modifier)
    }
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)
            .semantics { testTagsAsResourceId = true }
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        if (wide) {
            Row(Modifier.fillMaxSize()) {
                SideRail(screen, select)
                content(Modifier.weight(1f).fillMaxHeight())
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                content(Modifier.weight(1f).fillMaxWidth())
                // The keyboard needs the space while a field is being edited.
                if (!WindowInsets.isImeVisible) BottomNav(screen, select)
            }
        }
    }
}

/** The scrolling, centered page for the current tab. */
@Composable
private fun ScreenHost(
    screen: Screen, showAbout: Boolean, vm: RingViewModel, onExportShare: () -> Unit, onScan: () -> Unit,
    onOpenAbout: () -> Unit, onCloseAbout: () -> Unit, modifier: Modifier,
) {
    val scroll = rememberSaveable(screen, showAbout, saver = ScrollState.Saver) { ScrollState(0) }
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = CONTENT_MAX_WIDTH).fillMaxWidth().verticalScroll(scroll)
                .testTag(if (showAbout) "screen_about" else "screen_${screen.tag}")
                .padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 16.dp),
        ) {
            if (showAbout) AboutScreen(onCloseAbout) else when (screen) {
                Screen.OVERVIEW -> OverviewScreen(vm)
                Screen.STATS -> StatsScreen(vm)
                Screen.ACTIVITY -> ActivityScreen(vm)
                Screen.SLEEP -> SleepScreen(vm)
                Screen.DATA -> DataScreen(vm, onExportShare)
                Screen.RING -> RingScreen(vm, onScan)
                Screen.CONTROL -> ControlScreen(vm)
                Screen.PROFILE -> ProfileScreen(vm, onOpenAbout)
            }
        }
    }
}

/**
 * Bottom bar for phones in portrait. Eight tabs do not fit at a 48dp touch size and a readable label
 * size, so the bar scrolls sideways and brings the selected tab into view.
 */
@Composable
private fun BottomNav(current: Screen, onSelect: (Screen) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, bottom = 8.dp, top = 4.dp),
        shape = RoundedCornerShape(26.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
        tonalElevation = 3.dp,
        shadowElevation = 12.dp,
    ) {
        Row(
            Modifier.selectableGroup().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            for (s in Screen.entries) NavItem(s, s == current) { onSelect(s) }
        }
    }
}

/** Side rail for wide screens; scrolls when the window is short (landscape phone). */
@Composable
private fun SideRail(current: Screen, onSelect: (Screen) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxHeight().padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 3.dp,
    ) {
        Column(
            Modifier.selectableGroup().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            for (s in Screen.entries) NavItem(s, s == current) { onSelect(s) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun NavItem(s: Screen, on: Boolean, onClick: () -> Unit) {
    val tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    val bring = remember { BringIntoViewRequester() }
    LaunchedEffect(on) { if (on) bring.bringIntoView() }
    Column(
        Modifier.bringIntoViewRequester(bring)
            .defaultMinSize(minWidth = 68.dp, minHeight = 56.dp)
            .clip(RoundedCornerShape(18.dp))
            .selectable(selected = on, role = Role.Tab, onClick = onClick)
            .testTag("nav_${s.tag}")
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.background(
                if (on) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                CircleShape,
            ).padding(horizontal = 14.dp, vertical = 5.dp),
        ) {
            // The label below names the tab, so the icon stays silent for screen readers.
            Icon(s.icon, contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
        }
        Text(
            s.label, color = tint, style = MaterialTheme.typography.labelSmall,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
            maxLines = 1, softWrap = false,
        )
    }
}
