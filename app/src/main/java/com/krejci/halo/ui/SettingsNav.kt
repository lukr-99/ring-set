package com.krejci.halo.ui

/**
 * The sections of the Settings tab, in page order (see docs/design/nav-mockup.html, option A).
 * [chip] is the short name in the jump row and the wide-screen section list; [tag] names the test
 * tags `settings_section_<tag>` and `settings_jump_<tag>`.
 */
enum class SettingsSection(val chip: String, val title: String, val description: String) {
    YOU("You", "You", "Used for your insights and targets. Stored only on this phone."),
    APPEARANCE("Appearance", "Appearance", "How Halo looks on this phone."),
    RING("Ring", "Ring", "The rings Halo knows. One can be connected at a time."),
    LOGGING("Logging", "Heart-rate logging", "How often the ring records heart rate on its own."),
    SYNC("Sync", "Sync", "Pulls the readings the ring stores into Halo."),
    ALERTS("Alerts", "Health alerts", "Checked after each sync."),
    CAMERA("Camera", "Camera shutter", "Shake or tap the ring to take a photo."),
    DATA("Data", "Your data", "Everything stays on this phone until you share it."),
    UPDATES("Updates", "Updates", "Halo checks GitHub releases."),
    ABOUT("About", "About", "Who made it and how to reach them."),
    DEVELOPER("Developer", "Developer", "Debug builds only."),
    ;

    val tag: String get() = name.lowercase()
}

object SettingsNav {
    /** The settings-pages rule: a jump row only pays off from this many sections. */
    const val JUMP_MIN_SECTIONS = 4

    /** Sections shown on the page. The Developer section exists only in debug builds. */
    fun sections(developer: Boolean): List<SettingsSection> =
        SettingsSection.entries.filter { developer || it != SettingsSection.DEVELOPER }

    fun showJump(sections: List<SettingsSection>): Boolean = sections.size >= JUMP_MIN_SECTIONS

    /**
     * Scroll spy: the index of the section the reader is in. [tops] are the sections' top edges in
     * page pixels, in page order; [scroll] is the page's scroll offset. A section counts as current
     * once its top is within [slack] pixels of the top of the view. At the very end of the page the
     * last section wins, even when it is too short to reach the top.
     *
     * After a tap in the jump row, [pinned] is the section that was tapped and [pinnedScroll] the
     * offset the jump ended at (null while it is still moving). The tapped section stays current
     * until the reader scrolls away from that offset, so a short section near the bottom, which
     * cannot reach the top, still shows as the one that was tapped.
     */
    fun currentIndex(
        tops: List<Int>, scroll: Int, slack: Int, atEnd: Boolean = false,
        pinned: Int? = null, pinnedScroll: Int? = null,
    ): Int {
        if (tops.isEmpty()) return 0
        if (pinned != null && pinned in tops.indices && (pinnedScroll == null || pinnedScroll == scroll)) return pinned
        if (atEnd) return tops.lastIndex
        var current = 0
        for (i in tops.indices) if (tops[i] <= scroll + slack) current = i
        return current
    }
}
