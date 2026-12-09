package com.krejci.halo.ble

import com.krejci.halo.ble.debug.FakeRingTransport
import com.krejci.halo.data.MetricType
import com.krejci.halo.data.SyncResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Runs the real RingBle state machine against the simulated ring, on a virtual clock. */
class RingBleFakeRingTest {

    private lateinit var sched: VirtualScheduler
    private lateinit var link: FakeRingTransport
    private lateinit var ble: RingBle

    @Before fun setUp() {
        sched = VirtualScheduler()
        link = FakeRingTransport(sched)
        ble = RingBle(link, "AA:BB:CC:DD:EE:FF", sched)
    }

    private fun syncOnce(): SyncResult {
        var result: SyncResult? = null
        ble.sync { result = it }
        assertTrue("sync did not finish", sched.runUntil(120_000) { result != null })
        return result!!
    }

    @Test fun fullSyncFillsAllSixMetricsAndSleep() {
        val r = syncOnce()
        for (m in MetricType.entries) {
            assertTrue("no ${m.name} samples: ${r.newCounts}", (r.newCounts[m] ?: 0) > 0)
        }
        assertTrue("no sleep segments", r.sleep.isNotEmpty())
        // Yesterday is complete: 288 five-minute HR slots, all non-zero in the simulator.
        val yStart = RingProtocol.midnight(-1)
        assertEquals(288, r.samples.count { it.metric == MetricType.HR && it.epoch in yStart until yStart + 86_400 })
        // Every value lands in a plausible range.
        for (s in r.samples) {
            val ok = when (s.metric) {
                MetricType.HR -> s.value in 30..220
                MetricType.SPO2 -> s.value in 90..100
                MetricType.STEPS -> s.value in 1..2_000
                MetricType.STRESS -> s.value in 1..100
                MetricType.HRV -> s.value in 10..150
            }
            assertTrue("bad ${s.metric} value ${s.value}", ok)
        }
        // The night before last runs from 23:10 for 7 h 20 min.
        val night = r.sleep.filter { it.epoch in RingProtocol.midnight(-2) until RingProtocol.midnight(-1) + 12 * 3600 }
        assertEquals(440, night.sumOf { it.durationMin })
        assertEquals(0, link.ring.badChecksums)
        assertTrue(ble.syncStatus.value.startsWith("Synced"))
    }

    @Test fun connectSetsClockReadsBatteryAndInterval() {
        ble.readBattery()
        sched.advanceBy(5_000)
        assertEquals(Conn.CONNECTED, ble.conn.value)
        assertEquals(ClockSyncState.CONFIRMED, ble.clockSync.value.state)
        assertEquals(BatteryInfo(82, false), ble.battery.value)
        assertEquals(IntervalInfo(true, 5), ble.interval.value)
        assertEquals(0, link.ring.badChecksums)
    }

    @Test fun setIntervalReachesTheRing() {
        ble.setInterval(10, reconnectAfter = false)
        sched.advanceBy(5_000)
        assertEquals(10, link.ring.hrLogMinutes)
        assertEquals(IntervalInfo(true, 10), ble.interval.value)
    }

    @Test fun liveHrStreamsAfterWarmUp() {
        ble.startLiveHr()
        sched.advanceBy(10_000)
        val bpm = ble.liveHr.value
        assertNotNull("no live HR", bpm)
        assertTrue(bpm!! in 30..220)
        assertEquals("Live", ble.liveStatus.value)
        ble.stopLiveHr()
        assertEquals(null, ble.liveHr.value)
    }

    @Test fun droppedLinkIsReportedAndSyncWorksAfterReconnect() {
        syncOnce()
        link.dropLink()
        assertEquals(Conn.DISCONNECTED, ble.conn.value)
        sched.advanceBy(2_000)
        val again = syncOnce()
        assertTrue((again.newCounts[MetricType.HR] ?: 0) > 0)
    }

    @Test fun withoutBigDataSpo2AndSleepAreSkipped() {
        link.ring.bigDataSupported = false
        val r = syncOnce()
        assertEquals(0, r.newCounts[MetricType.SPO2])
        assertTrue(r.sleep.isEmpty())
        assertTrue((r.newCounts[MetricType.HRV] ?: 0) > 0)
    }

    @Test fun swappingTransportDropsTheOldLink() {
        ble.readBattery()
        sched.advanceBy(5_000)
        val second = FakeRingTransport(sched).also { it.ring.batteryLevel = 40 }
        ble.useTransport(second)
        assertEquals(Conn.DISCONNECTED, ble.conn.value)
        ble.readBattery()
        sched.advanceBy(5_000)
        assertEquals(Conn.CONNECTED, ble.conn.value)
        assertEquals(40, ble.battery.value?.level)
        assertSame(second, ble.transport)
    }

    private fun assertSame(a: Any, b: Any) = assertTrue(a === b)
}
