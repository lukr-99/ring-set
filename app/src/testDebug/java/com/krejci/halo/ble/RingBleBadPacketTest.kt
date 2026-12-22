package com.krejci.halo.ble

import com.krejci.halo.ble.debug.FakeRing
import com.krejci.halo.ble.debug.FakeRingTransport
import com.krejci.halo.data.MetricType
import com.krejci.halo.data.SyncResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

/** A sync against the fake ring, with some of its packets damaged on the way. */
class RingBleBadPacketTest {

    private val noon = RingProtocol.midnight(0) + 12 * 3600
    private val sched = VirtualScheduler()
    private val link = TamperingTransport(FakeRingTransport(sched, FakeRing { noon }))
    private val ble = RingBle(link, "AA:BB:CC:DD:EE:FF", sched)

    private fun syncOnce(): SyncResult {
        var result: SyncResult? = null
        ble.sync { result = it }
        assertTrue("sync did not finish", sched.runUntil(120_000) { result != null })
        return result!!
    }

    private fun SyncResult.steps() = samples.filter { it.metric == MetricType.STEPS }.map { it.epoch }

    private val yesterday = Calendar.getInstance().apply { timeInMillis = (noon - 86_400) * 1000 }
    private val yesterdayDay = RingProtocol.bcdEncode(yesterday.get(Calendar.DAY_OF_MONTH))

    /** Damage one of yesterday's steps packets, picked by its index among that day's packets. */
    private fun damageYesterdaysSteps(pick: (index: Int, total: Int) -> Boolean, damage: (ByteArray) -> ByteArray) {
        link.tamper = { channel, data ->
            val isRecord = channel == RingTransport.Channel.COMMAND && data[0].toInt() == 0x43 &&
                (data[1].toInt() and 0xFF) < 0xF0 && data[3] == yesterdayDay
            if (isRecord && pick(data[5].toInt() and 0xFF, data[6].toInt() and 0xFF)) damage(data.copyOf()) else data
        }
    }

    /** The sync must lose exactly the damaged record and keep every later packet and day. */
    private fun assertOnlyOneRecordLost(pick: (Int, Int) -> Boolean, damage: (ByteArray) -> ByteArray) {
        val clean = syncOnce()
        damageYesterdaysSteps(pick, damage)
        val dirty = syncOnce()
        assertEquals(1, (clean.steps() - dirty.steps().toSet()).size)
        assertEquals(emptyList<Long>(), dirty.steps() - clean.steps().toSet())
        for (m in listOf(MetricType.SPO2, MetricType.STRESS, MetricType.HRV)) {
            assertEquals("$m", clean.newCounts[m], dirty.newCounts[m])
        }
    }

    private val middle: (Int, Int) -> Boolean = { i, total -> i == total / 2 }
    private val last: (Int, Int) -> Boolean = { i, total -> i == total - 1 }

    private fun set(index: Int, value: Int): (ByteArray) -> ByteArray = { it.also { p -> p[index] = value.toByte() } }

    @Test fun nonBcdMonthInTheMiddleIsSkipped() = assertOnlyOneRecordLost(middle, set(2, 0x1A))

    @Test fun nonBcdDayInTheLastPacketOfADayStillMovesOn() = assertOnlyOneRecordLost(last, set(3, 0x1A))

    @Test fun nonBcdYearIsSkipped() = assertOnlyOneRecordLost(middle, set(1, 0x2F))

    @Test fun monthZeroIsSkipped() = assertOnlyOneRecordLost(middle, set(2, 0x00))

    @Test fun monthThirteenIsSkipped() = assertOnlyOneRecordLost(middle, set(2, 0x13))

    @Test fun dayZeroIsSkipped() = assertOnlyOneRecordLost(middle, set(3, 0x00))

    @Test fun dayThatTheMonthDoesNotHaveIsSkipped() = assertOnlyOneRecordLost(middle) { p ->
        p.also { it[2] = 0x02; it[3] = 0x30 }
    }

    @Test fun slotPastTheEndOfTheDayIsSkipped() = assertOnlyOneRecordLost(middle, set(4, 96))

    @Test fun shortLastPacketStillMovesOnToTheNextDay() = assertOnlyOneRecordLost(last) { it.copyOf(8) }

    /** Too short to say it ends the day: the stall timeout must try the next day, as HR does. */
    @Test fun lostEndOfADayStillMovesOnToTheNextDay() = assertOnlyOneRecordLost(last) { it.copyOf(5) }

    @Test fun oneByteStressAndHrvPacketsDoNotThrow() {
        var stressCut = false
        var hrvCut = false
        link.tamper = { _, data ->
            when {
                data[0].toInt() == 0x37 && !stressCut -> { stressCut = true; data.copyOf(1) }
                data[0].toInt() == 0x39 && !hrvCut -> { hrvCut = true; data.copyOf(1) }
                else -> data
            }
        }
        val r = syncOnce()
        assertTrue(stressCut && hrvCut)
        assertTrue((r.newCounts[MetricType.STRESS] ?: 0) > 0)
        assertTrue((r.newCounts[MetricType.HRV] ?: 0) > 0)
    }
}
