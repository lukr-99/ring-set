package com.krejci.halo.ui

import com.krejci.halo.ble.ClockSyncState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RingFeedbackTest {
    private fun classify(a: RingAction, s: String, expected: Int? = null) = RingFeedback.classify(a, s, expected)

    @Test
    fun intervalSetDoneWhenTheRingReadsItBack() {
        assertEquals(Outcome.Done("Ring is set to 5 min."), classify(RingAction.SET_INTERVAL, "Ring is set to 5 min (ON)", 5))
    }

    @Test
    fun intervalSetFailsWhenTheRingKeepsTheOldValue() {
        val o = classify(RingAction.SET_INTERVAL, "Ring is set to 3 min (ON)", 5)
        assertTrue(o is Outcome.Failed)
        assertTrue((o as Outcome.Failed).text.contains("3 min") && o.text.contains("5"))
    }

    @Test
    fun ringReportingOffIsAFailure() {
        assertTrue(classify(RingAction.CHECK, "Ring is set to 0 min (OFF)") is Outcome.Failed)
    }

    @Test
    fun checkReportsWhatTheRingHolds() {
        assertEquals(Outcome.Done("Ring is set to 10 min."), classify(RingAction.CHECK, "Ring is set to 10 min (ON)"))
    }

    @Test
    fun resetSaysItWasReset() {
        assertEquals(Outcome.Done("Measurement reset. Ring is set to 5 min."), classify(RingAction.RESET, "Ring is set to 5 min (ON)"))
    }

    @Test
    fun reconnectIsDoneOnceConnected() {
        assertEquals(Outcome.Done("Reconnected."), classify(RingAction.RECONNECT, "Connected ✓"))
        assertEquals(Outcome.Progress("Reconnecting…"), classify(RingAction.RECONNECT, "Reconnecting…"))
    }

    @Test
    fun intervalSetViaReconnectIsDone() {
        assertEquals(Outcome.Done("Ring is set to 5 min."), classify(RingAction.SET_INTERVAL, "✓ Set to 5 min (reconnected)"))
    }

    @Test
    fun connectedAloneDoesNotFinishAnIntervalChange() {
        assertTrue(classify(RingAction.SET_INTERVAL, "Connected ✓") is Outcome.Progress)
        assertTrue(classify(RingAction.RESET, "Connected ✓") is Outcome.Progress)
    }

    @Test
    fun unreachableRingFailsEveryAction() {
        for (a in RingAction.entries) {
            assertEquals(Outcome.Failed(RingFeedback.UNREACHABLE), classify(a, "Couldn't reach the ring — wake it & close the QRing app."))
        }
    }

    @Test
    fun bluetoothOffFails() {
        assertTrue(classify(RingAction.CHECK, "Bluetooth is off — turn it on") is Outcome.Failed)
        assertTrue(classify(RingAction.RECONNECT, "Bluetooth is off") is Outcome.Failed)
    }

    @Test
    fun progressTextIsPassedThroughAndBlankIsQuiet() {
        assertEquals(Outcome.Progress("Setting 5 min…"), classify(RingAction.SET_INTERVAL, "Setting 5 min…"))
        assertEquals(Outcome.Progress(""), classify(RingAction.SET_INTERVAL, "Ready"))
    }

    @Test
    fun clockFollowsItsState() {
        assertEquals(Outcome.Done("Ring clock set."), RingFeedback.classifyClock(ClockSyncState.CONFIRMED))
        assertEquals(Outcome.Failed(RingFeedback.CLOCK_FAILED), RingFeedback.classifyClock(ClockSyncState.FAILED))
        assertTrue(RingFeedback.classifyClock(ClockSyncState.SETTING) is Outcome.Progress)
        assertTrue(RingFeedback.classifyClock(ClockSyncState.CONNECTING) is Outcome.Progress)
    }

    @Test
    fun onlyAFailureGetsRetry() {
        assertNull(RingFeedback.message(RingAction.CHECK, Outcome.Done("x"))?.retry)
        assertEquals(RingAction.RESET, RingFeedback.message(RingAction.RESET, Outcome.Failed("x"))?.retry)
        assertNull(RingFeedback.message(RingAction.CHECK, Outcome.Progress("x")))
    }

    @Test
    fun startTextNamesTheAction() {
        assertEquals("Setting 10 min…", RingFeedback.startText(RingAction.SET_INTERVAL, 10))
        assertEquals("Reconnecting…", RingFeedback.startText(RingAction.RECONNECT, 10))
    }

    @Test
    fun otherMessages() {
        assertEquals("Ring renamed.", RingFeedback.ringRenamed().text)
        assertTrue(RingFeedback.cameraTestSent(false).text.contains("accessibility"))
        assertEquals("Restored 12 records.", RingFeedback.restoreResult(12).text)
        assertTrue(RingFeedback.restoreResult(null).text.startsWith("Restore failed"))
        assertEquals("Backup failed.", RingFeedback.backupResult(false).text)
        assertEquals("Alert threshold saved: 130 bpm.", RingFeedback.thresholdSaved(130).text)
        assertEquals("Health alerts off.", RingFeedback.alertsToggled(false).text)
        assertTrue(RingFeedback.keepAliveShown(false).text.contains("Continuous logging is on"))
    }
}
