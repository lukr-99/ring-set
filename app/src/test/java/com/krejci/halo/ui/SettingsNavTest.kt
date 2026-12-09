package com.krejci.halo.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsNavTest {
    @Test
    fun tabsAreHomeStatsSleepActivitySettings() {
        assertEquals(listOf("Home", "Stats", "Sleep", "Activity", "Settings"), Screen.entries.map { it.label })
        assertEquals(listOf("home", "stats", "sleep", "activity", "settings"), Screen.entries.map { it.tag })
    }

    @Test
    fun developerSectionOnlyInDebugBuilds() {
        assertFalse(SettingsSection.DEVELOPER in SettingsNav.sections(developer = false))
        assertEquals(SettingsSection.DEVELOPER, SettingsNav.sections(developer = true).last())
    }

    @Test
    fun sectionsFollowTheMockupOrder() {
        assertEquals(
            listOf("you", "appearance", "ring", "logging", "sync", "alerts", "camera", "data", "updates", "about"),
            SettingsNav.sections(developer = false).map { it.tag },
        )
    }

    @Test
    fun jumpRowNeedsFourSections() {
        val all = SettingsNav.sections(developer = false)
        assertTrue(SettingsNav.showJump(all))
        assertFalse(SettingsNav.showJump(all.take(3)))
        assertTrue(SettingsNav.showJump(all.take(4)))
    }

    @Test
    fun scrollSpyPicksTheLastSectionAboveTheTop() {
        val tops = listOf(0, 500, 900, 1400)
        assertEquals(0, SettingsNav.currentIndex(tops, scroll = 0, slack = 40))
        assertEquals(0, SettingsNav.currentIndex(tops, scroll = 400, slack = 40))
        assertEquals(1, SettingsNav.currentIndex(tops, scroll = 470, slack = 40))
        assertEquals(2, SettingsNav.currentIndex(tops, scroll = 900, slack = 40))
        assertEquals(3, SettingsNav.currentIndex(tops, scroll = 2000, slack = 40))
    }

    @Test
    fun scrollSpyAtTheEndPicksTheLastSection() {
        val tops = listOf(0, 500, 900, 1400)
        assertEquals(3, SettingsNav.currentIndex(tops, scroll = 1100, slack = 40, atEnd = true))
    }

    @Test
    fun scrollSpyIgnoresSectionsNotMeasuredYet() {
        val tops = listOf(0, 500, Int.MAX_VALUE)
        assertEquals(1, SettingsNav.currentIndex(tops, scroll = 600, slack = 0))
        assertEquals(0, SettingsNav.currentIndex(emptyList(), scroll = 600, slack = 0))
    }

    @Test
    fun tappedSectionStaysCurrentWhileTheJumpMoves() {
        val tops = listOf(0, 500, 900, 1400)
        // Jump to section 1 still moving: the scroll is somewhere in section 0.
        assertEquals(1, SettingsNav.currentIndex(tops, scroll = 100, slack = 40, pinned = 1, pinnedScroll = null))
    }

    @Test
    fun tappedShortSectionAtTheBottomStaysCurrentUntilTheReaderScrolls() {
        val tops = listOf(0, 500, 900, 1400)
        // Section 2 was tapped, but the page stops at 1100 where section 3 would win as "at end".
        assertEquals(2, SettingsNav.currentIndex(tops, scroll = 1100, slack = 40, atEnd = true, pinned = 2, pinnedScroll = 1100))
        // The reader scrolls: the normal rules take over again.
        assertEquals(1, SettingsNav.currentIndex(tops, scroll = 700, slack = 40, pinned = 2, pinnedScroll = 1100))
    }

    @Test
    fun pinOutsideTheListIsIgnored() {
        assertEquals(0, SettingsNav.currentIndex(listOf(0, 500), scroll = 0, slack = 0, pinned = 5, pinnedScroll = 0))
    }
}
