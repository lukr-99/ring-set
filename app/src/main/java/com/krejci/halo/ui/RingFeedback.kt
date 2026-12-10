package com.krejci.halo.ui

import com.krejci.halo.ble.ClockSyncState

/** The ring actions whose result Halo reports back: a snackbar at the end, a status line while it runs. */
enum class RingAction { SET_INTERVAL, RESET, CHECK, RECONNECT, CLOCK }

/** One message for the snackbar. [retry] adds a Retry button that runs that action again. */
data class UiMessage(val text: String, val retry: RingAction? = null)

/** A running ring action and the line to show on the page where it was started. */
data class ActionProgress(val action: RingAction, val text: String)

/** What a ring status text means for the action that is waiting for it. */
sealed interface Outcome {
    /** Still working; show [text] inline. */
    data class Progress(val text: String) : Outcome
    data class Done(val text: String) : Outcome
    data class Failed(val text: String) : Outcome
}

/**
 * Turns the ring's free-text status (`RingBle.status`) and clock state into the final result of the
 * action the user started. Pure, so it is unit tested. The BLE layer is not changed: it still only
 * writes status texts, and this is the one place that knows what they mean.
 */
object RingFeedback {
    /** How long an action may wait for an answer before it counts as failed. */
    const val TIMEOUT_MS = 30_000L

    const val NO_ANSWER = "The ring did not answer. Wake it, close the QRing app and try again."
    const val UNREACHABLE = "Couldn't reach the ring. Wake it and close the QRing app."
    const val CLOCK_FAILED = "The ring did not confirm the time. Wake it and try again."

    fun startText(action: RingAction, minutes: Int): String = when (action) {
        RingAction.SET_INTERVAL -> "Setting $minutes min…"
        RingAction.RESET -> "Resetting measurement…"
        RingAction.CHECK -> "Reading the ring…"
        RingAction.RECONNECT -> "Reconnecting…"
        RingAction.CLOCK -> "Setting the ring clock…"
    }

    fun classify(action: RingAction, status: String, expectedMin: Int? = null): Outcome {
        val s = status.trim()
        if (s.isEmpty() || s == "Ready") return Outcome.Progress("")
        if (s.startsWith("Couldn't reach") || s == "Connect error") return Outcome.Failed(UNREACHABLE)
        if (s.endsWith("turn it on") || s == "Bluetooth is off") return Outcome.Failed("Bluetooth is off. Turn it on and try again.")
        val set = Regex("""^Ring is set to (\d+) min \((ON|OFF)\)$""").find(s)
        if (set != null) {
            val min = set.groupValues[1]
            return if (set.groupValues[2] == "OFF") Outcome.Failed("The ring reports logging as OFF at $min min.")
            else if (action == RingAction.SET_INTERVAL && expectedMin != null && min.toInt() != expectedMin)
                Outcome.Failed("The ring still says $min min, not $expectedMin. Try again, or use Reset in the Ring page.")
            else Outcome.Done(
                when (action) {
                    RingAction.RESET -> "Measurement reset. Ring is set to $min min."
                    else -> "Ring is set to $min min."
                },
            )
        }
        val reconnected = Regex("""^✓ Set to (\d+) min \(reconnected\)$""").find(s)
        if (reconnected != null && (action == RingAction.SET_INTERVAL || action == RingAction.RECONNECT)) {
            return Outcome.Done(
                if (action == RingAction.RECONNECT) "Reconnected." else "Ring is set to ${reconnected.groupValues[1]} min.",
            )
        }
        if (s == "Connected ✓" && action == RingAction.RECONNECT) return Outcome.Done("Reconnected.")
        return Outcome.Progress(s)
    }

    /** The ring-clock action ends on the clock state, not on the status text. */
    fun classifyClock(state: ClockSyncState): Outcome = when (state) {
        ClockSyncState.CONFIRMED -> Outcome.Done("Ring clock set.")
        ClockSyncState.FAILED -> Outcome.Failed(CLOCK_FAILED)
        ClockSyncState.CONNECTING -> Outcome.Progress("Connecting to update the ring clock…")
        ClockSyncState.SETTING -> Outcome.Progress("Writing the phone's current time…")
        ClockSyncState.NOT_CHECKED -> Outcome.Progress("")
    }

    /** The snackbar for a finished action. A failure gets a Retry button. */
    fun message(action: RingAction, outcome: Outcome): UiMessage? = when (outcome) {
        is Outcome.Done -> UiMessage(outcome.text)
        is Outcome.Failed -> UiMessage(outcome.text, retry = action)
        is Outcome.Progress -> null
    }

    // ---- messages for changes that do not wait on the ring ----

    fun ringRenamed() = UiMessage("Ring renamed.")
    fun ringSwitched() = UiMessage("Switched ring. Connecting…")
    fun cameraTestSent(accessibilityOn: Boolean) =
        if (accessibilityOn) UiMessage("Shutter tap sent. Check the camera.")
        else UiMessage("Turn on the accessibility service first, then try the test tap again.")
    fun keepAliveShown(wasLogging: Boolean) =
        UiMessage(if (wasLogging) "Keep-alive notification shown." else "Continuous logging is on. Notification shown.")
    fun alertsToggled(on: Boolean) = UiMessage(if (on) "Health alerts on." else "Health alerts off.")
    fun thresholdSaved(bpm: Int) = UiMessage("Alert threshold saved: $bpm bpm.")
    fun exportOpened() = UiMessage("Choose where to send the CSV files.")
    fun backupResult(ok: Boolean) =
        if (ok) UiMessage("Backed up. Keep the file safe.") else UiMessage("Backup failed.")
    fun restoreResult(records: Int?) =
        if (records != null) UiMessage("Restored $records records.")
        else UiMessage("Restore failed. Is it a Halo backup file?")
}
