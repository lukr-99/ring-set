package com.krejci.halo.ui

import com.krejci.halo.ble.Conn
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavTest {
    @Test
    fun tabsAreHomeStatsSleepActivitySettings() {
        assertEquals(listOf("Home", "Stats", "Sleep", "Activity", "Settings"), Screen.entries.map { it.label })
        assertEquals(listOf("home", "stats", "sleep", "activity", "settings"), Screen.entries.map { it.tag })
    }

    @Test
    fun developerCategoryOnlyInDebugBuilds() {
        assertFalse(SettingsCategory.DEVELOPER in SettingsNav.categories(developer = false))
        assertEquals(SettingsCategory.DEVELOPER, SettingsNav.categories(developer = true).last())
    }

    @Test
    fun categoriesInListOrder() {
        assertEquals(
            listOf("you", "ring", "logging", "notifications", "sync", "camera", "appearance", "data", "updates", "about"),
            SettingsNav.categories(developer = false).map { it.tag },
        )
    }

    @Test
    fun phoneShowsTheListUntilAPageIsOpen() {
        val all = SettingsNav.categories(false)
        assertNull(SettingsNav.shownPage(null, wide = false, categories = all))
        assertEquals(SettingsCategory.RING, SettingsNav.shownPage(SettingsCategory.RING, wide = false, categories = all))
    }

    @Test
    fun wideScreenAlwaysShowsAPage() {
        val all = SettingsNav.categories(false)
        assertEquals(SettingsCategory.YOU, SettingsNav.shownPage(null, wide = true, categories = all))
        assertEquals(SettingsCategory.SYNC, SettingsNav.shownPage(SettingsCategory.SYNC, wide = true, categories = all))
    }

    @Test
    fun aMissingCategoryFallsBack() {
        // A saved Developer page in a build without it.
        val all = SettingsNav.categories(false)
        assertNull(SettingsNav.shownPage(SettingsCategory.DEVELOPER, wide = false, categories = all))
        assertEquals(SettingsCategory.YOU, SettingsNav.shownPage(SettingsCategory.DEVELOPER, wide = true, categories = all))
    }

    @Test
    fun backClosesAPageOnlyOnNarrowScreens() {
        assertTrue(SettingsNav.backCloses(SettingsCategory.RING, wide = false))
        assertFalse(SettingsNav.backCloses(null, wide = false))
        assertFalse(SettingsNav.backCloses(SettingsCategory.RING, wide = true))
    }

    @Test
    fun everyCategoryHasATitleAndDescription() {
        for (c in SettingsCategory.entries) {
            assertTrue(c.title.isNotBlank())
            assertTrue(c.description.isNotBlank())
        }
    }

    @Test
    fun loggingSummaryNamesIntervalAndContinuous() {
        val s = SettingsSummaryInput(intervalMin = 5, continuousOn = true)
        assertEquals("5 min, continuous on", SettingsNav.summary(SettingsCategory.LOGGING, s))
        assertEquals("30 min, continuous off", SettingsNav.summary(SettingsCategory.LOGGING, s.copy(intervalMin = 30, continuousOn = false)))
    }

    @Test
    fun ringSummaryNamesTheRingAndItsState() {
        val s = SettingsSummaryInput(ringName = "My ring", conn = Conn.CONNECTED)
        assertEquals("My ring, connected", SettingsNav.summary(SettingsCategory.RING, s))
        assertEquals("My ring, not connected", SettingsNav.summary(SettingsCategory.RING, s.copy(conn = Conn.DISCONNECTED)))
        assertEquals("No ring yet", SettingsNav.summary(SettingsCategory.RING, SettingsSummaryInput()))
    }

    @Test
    fun otherSummaries() {
        val s = SettingsSummaryInput(
            goalSteps = 8000, goalSleepHours = 8f, keepAliveRunning = true, alertsOn = false, autoSync = true,
            lastSynced = "last synced Dec 9, 12:30", cameraGestureOn = false, theme = "Dark", accent = "Cyan", version = "2.3",
        )
        assertEquals("Goals: 8000 steps, 8 h sleep", SettingsNav.summary(SettingsCategory.YOU, s))
        assertEquals("Goals: 8000 steps, 7.5 h sleep", SettingsNav.summary(SettingsCategory.YOU, s.copy(goalSleepHours = 7.5f)))
        assertEquals("Keep-alive running, alerts off", SettingsNav.summary(SettingsCategory.NOTIFICATIONS, s))
        assertEquals("Auto-sync on, last synced Dec 9, 12:30", SettingsNav.summary(SettingsCategory.SYNC, s))
        assertEquals("Auto-sync off", SettingsNav.summary(SettingsCategory.SYNC, SettingsSummaryInput()))
        assertEquals("Gesture off", SettingsNav.summary(SettingsCategory.CAMERA, s))
        assertEquals("Dark, Cyan", SettingsNav.summary(SettingsCategory.APPEARANCE, s))
        assertEquals("Halo v2.3", SettingsNav.summary(SettingsCategory.UPDATES, s))
    }
}
