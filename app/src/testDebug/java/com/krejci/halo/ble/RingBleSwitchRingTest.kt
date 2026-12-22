package com.krejci.halo.ble

import com.krejci.halo.ble.debug.FakeRingTransport
import com.krejci.halo.data.SyncResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Changing which ring the client talks to, against the fake ring. */
class RingBleSwitchRingTest {

    private val old = "AA:BB:CC:DD:EE:01"
    private val new = "AA:BB:CC:DD:EE:02"
    private val sched = VirtualScheduler()
    private val link = TamperingTransport(FakeRingTransport(sched))
    private val ble = RingBle(link, old, sched)

    private fun switchTo(mac: String) = ble.switchRing(mac)

    private fun connectAndRead() {
        ble.readBattery()
        sched.advanceBy(5_000)
    }

    @Test fun nothingAboutTheOldRingStaysOnScreen() {
        connectAndRead()
        assertNotNull(ble.battery.value)
        switchTo(new)
        assertEquals(Conn.DISCONNECTED, ble.conn.value)
        assertNull(ble.battery.value)
        assertNull(ble.interval.value)
        assertEquals(ClockSyncState.NOT_CHECKED, ble.clockSync.value.state)
    }

    /** The header collects this, so it must change with the switch itself. */
    @Test fun activeAddressFollowsTheSwitch() {
        assertEquals(old, ble.activeMac.value)
        switchTo(new)
        assertEquals(new, ble.activeMac.value)
    }

    @Test fun theNextActionReachesTheNewRing() {
        connectAndRead()
        switchTo(new)
        connectAndRead()
        assertEquals(listOf(old, new), link.connects)
    }

    /** An empty address means "no ring": what removing the ring in use leaves behind. */
    @Test fun withNoRingNothingTriesToConnect() {
        connectAndRead()
        switchTo("")
        var result: SyncResult? = null
        ble.readBattery(); ble.readInterval(); ble.setInterval(10, reconnectAfter = true); ble.resetInterval(5)
        ble.reconnect(5); ble.checkAndSetTime(); ble.startLiveHr(); ble.enterCameraMode(); ble.sync { result = it }
        sched.advanceBy(60_000)
        assertEquals(listOf(old), link.connects)
        assertEquals(Conn.DISCONNECTED, ble.conn.value)
        assertFalse(ble.syncingState.value)
        assertFalse(ble.cameraMode.value)
        assertNull(result)
        assertEquals(RingBle.NO_RING, ble.status.value)
        assertEquals(RingBle.NO_RING, ble.syncStatus.value)
        assertEquals(RingBle.NO_RING, ble.liveStatus.value)
    }

    @Test fun removingTheRingInUseTurnsCameraModeOff() {
        ble.enterCameraMode()
        sched.advanceBy(5_000)
        assertTrue(ble.cameraMode.value)
        switchTo("")
        assertFalse(ble.cameraMode.value)
    }

    @Test fun switchingDuringASyncEndsItAndKeepsWhatArrived() {
        var result: SyncResult? = null
        ble.sync { result = it }
        assertTrue(sched.runUntil(60_000) { ble.syncStatus.value == "Syncing steps…" })
        switchTo(new)
        sched.advanceBy(5_000)
        assertFalse(ble.syncingState.value)
        assertTrue(result!!.samples.isNotEmpty())
        assertEquals(listOf(old), link.connects)
    }
}
