package com.krejci.halo.ui

import com.krejci.halo.ble.Conn

/**
 * The categories of the Settings tab, in list order. Settings opens as a short list of these; a tap
 * opens the category's own page. [tag] names the test tags `settings_cat_<tag>` (list row) and
 * `settings_page_<tag>` (page).
 */
enum class SettingsCategory(val title: String, val description: String) {
    YOU("You", "Used for your insights and targets. Stored only on this phone."),
    RING("Ring", "The rings Halo knows. One can be connected at a time."),
    LOGGING("Heart-rate logging", "How often the ring and Halo record heart rate."),
    NOTIFICATIONS("Notifications and background", "The keep-alive notification, battery use and health alerts."),
    SYNC("Sync", "Pulls the readings the ring stores into Halo."),
    CAMERA("Camera shutter", "Shake or tap the ring to take a photo."),
    APPEARANCE("Appearance", "How Halo looks on this phone."),
    DATA("Your data", "Everything stays on this phone until you share it."),
    UPDATES("Updates", "Halo checks GitHub releases."),
    ABOUT("About", "Who made it and how to reach them."),
    DEVELOPER("Developer", "Debug builds only."),
    ;

    val tag: String get() = name.lowercase()
}

/** The facts the one-line summaries are made from. Plain values, so the summaries can be tested. */
data class SettingsSummaryInput(
    val goalSteps: Int = 0,
    val goalSleepHours: Float = 0f,
    val ringName: String = "",
    val conn: Conn = Conn.DISCONNECTED,
    val intervalMin: Int = 5,
    val continuousOn: Boolean = false,
    val keepAliveRunning: Boolean = false,
    val alertsOn: Boolean = false,
    val autoSync: Boolean = false,
    val lastSynced: String = "",
    val cameraGestureOn: Boolean = false,
    val theme: String = "",
    val accent: String = "",
    val version: String = "",
    val transport: String = "",
)

object SettingsNav {
    /** Categories shown in the list. Developer exists only in debug builds. */
    fun categories(developer: Boolean): List<SettingsCategory> =
        SettingsCategory.entries.filter { developer || it != SettingsCategory.DEVELOPER }

    /** Wide screens show the list and a page side by side, so a page is always open there. */
    fun shownPage(open: SettingsCategory?, wide: Boolean, categories: List<SettingsCategory>): SettingsCategory? =
        if (wide) (open?.takeIf { it in categories } ?: categories.firstOrNull()) else open?.takeIf { it in categories }

    /** System back closes a page, but only on narrow screens where the page covers the list. */
    fun backCloses(open: SettingsCategory?, wide: Boolean): Boolean = !wide && open != null

    /** One line of current state for a list row. */
    fun summary(c: SettingsCategory, s: SettingsSummaryInput): String = when (c) {
        SettingsCategory.YOU ->
            if (s.goalSteps > 0) "Goals: ${s.goalSteps} steps, ${hours(s.goalSleepHours)} sleep" else "Profile and goals"
        SettingsCategory.RING -> {
            val state = when (s.conn) { Conn.CONNECTED -> "connected"; Conn.CONNECTING -> "connecting"; Conn.DISCONNECTED -> "not connected" }
            if (s.ringName.isBlank()) "No ring yet" else "${s.ringName}, $state"
        }
        SettingsCategory.LOGGING -> "${s.intervalMin} min, continuous ${if (s.continuousOn) "on" else "off"}"
        SettingsCategory.NOTIFICATIONS ->
            "Keep-alive ${if (s.keepAliveRunning) "running" else "off"}, alerts ${if (s.alertsOn) "on" else "off"}"
        SettingsCategory.SYNC ->
            "Auto-sync ${if (s.autoSync) "on" else "off"}" + if (s.lastSynced.isNotBlank()) ", ${s.lastSynced}" else ""
        SettingsCategory.CAMERA -> if (s.cameraGestureOn) "Gesture on" else "Gesture off"
        SettingsCategory.APPEARANCE -> listOf(s.theme, s.accent).filter { it.isNotBlank() }.joinToString(", ").ifBlank { "Theme and accent" }
        SettingsCategory.DATA -> "Share, back up, restore"
        SettingsCategory.UPDATES -> if (s.version.isNotBlank()) "Halo v${s.version}" else "Check for a new version"
        SettingsCategory.ABOUT -> "Who made it, feedback, credits"
        SettingsCategory.DEVELOPER -> s.transport.ifBlank { "Ring link" }
    }

    private fun hours(h: Float): String {
        val whole = h.toInt()
        return if (h - whole < 0.05f) "$whole h" else "%.1f h".format(java.util.Locale.US, h)
    }
}
