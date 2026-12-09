package com.krejci.halo.ble.debug

import com.krejci.halo.ble.RingProtocol
import com.krejci.halo.ble.RingTransport.Channel
import java.util.Calendar

/**
 * A simulated Colmi R04 ring: it reads the same packets the real ring gets and answers with
 * plausible data. It has no threads or Android types, so JVM unit tests drive it directly and
 * [FakeRingTransport] wraps it for the app.
 *
 * All replies are built with [RingProtocol] (packet, checksum, BCD, local-wall epoch), so a sync
 * against this fake also checks that codec. Incoming command packets with a bad checksum are
 * dropped, like the real ring does.
 *
 * Data is a pure function of the timestamp, so repeated syncs return the same values.
 * tools/ring-bridge/bridge.py has a Python copy of this simulator for `--fake` mode.
 */
class FakeRing(private val nowSec: () -> Long = { System.currentTimeMillis() / 1000 }) {

    data class Reply(val channel: Channel, val data: ByteArray)

    var batteryLevel = 82
    var charging = false
    var hrLogEnabled = true
    var hrLogMinutes = 5
    var bigDataSupported = true

    /** Command packets dropped because the checksum was wrong. Tests assert this stays 0. */
    var badChecksums = 0
        private set
    /** Every packet received, in order, for tests and logs. */
    val received = mutableListOf<Pair<Channel, ByteArray>>()

    private var liveOn = false
    private var livePolls = 0

    fun handle(channel: Channel, pkt: ByteArray): List<Reply> {
        received += channel to pkt.copyOf()
        return if (channel == Channel.BIG_DATA) handleBigData(pkt) else handleCommand(pkt)
    }

    // ---------- command channel ----------

    private fun handleCommand(p: ByteArray): List<Reply> {
        if (p.size != 16 || !RingProtocol.packet(p.copyOf(15)).contentEquals(p)) {
            badChecksums++
            return emptyList()
        }
        val sub = p[1].toInt() and 0xFF
        return when (p[0].toInt() and 0xFF) {
            0x01 -> listOf(cmd(0x01))
            0x02 -> when (sub) { 4 -> listOf(cmd(0x02, 1)); 6 -> listOf(cmd(0x02, 3)); else -> emptyList() }
            0x03 -> listOf(cmd(0x03, batteryLevel, if (charging) 1 else 0))
            0x15 -> hrHistory(RingProtocol.le32(p, 1))
            0x16 -> {
                if (sub == 2) { hrLogEnabled = (p[2].toInt() and 0xFF) == 1; hrLogMinutes = p[3].toInt() and 0xFF }
                listOf(cmd(0x16, sub, if (hrLogEnabled) 1 else 2, hrLogMinutes))
            }
            0x1E -> liveReply()
            0x37 -> halfHourLog(0x37, 0) { stressAt(it) }
            0x39 -> halfHourLog(0x39, sub) { hrvAt(it) }
            0x43 -> steps(sub)
            0x69 -> { liveOn = true; livePolls = 0; listOf(cmd(0x69, 1, 0, 0)) }
            0x6A -> { liveOn = false; emptyList() }
            else -> emptyList()
        }
    }

    /** Live HR poll: two "warming up" answers (0xEE), then a value that drifts each second. */
    private fun liveReply(): List<Reply> {
        if (!liveOn) return emptyList()
        livePolls++
        val bpm = if (livePolls <= 2) 0xEE else 66 + (noise(nowSec() / 3, 7) % 9)
        return listOf(cmd(0x1E, bpm))
    }

    /** HR history for one local day: header, then 5-minute slots (9 in packet 1, 13 after). */
    private fun hrHistory(wireDay: Long): List<Reply> {
        val day = (0..6).firstOrNull { RingProtocol.localWallEpoch(RingProtocol.midnight(-it)) == wireDay }
            ?: return listOf(cmd(0x15, 0xFF))
        val start = RingProtocol.midnight(-day)
        val now = nowSec()
        val slots = IntArray(288) { i -> val ts = start + i * 300L; if (ts <= now) hrAt(ts) else 0 }
        val out = mutableListOf<Reply>()
        val dataPackets = 1 + (slots.size - 9 + 12) / 13
        out += cmd(0x15, 0, dataPackets + 1, 5)
        val head = ByteArray(15)
        head[0] = 0x15; head[1] = 1
        for (b in 0..3) head[2 + b] = ((wireDay ushr (8 * b)) and 0xFF).toByte()
        for (i in 0 until 9) head[6 + i] = slots[i].toByte()
        out += Reply(Channel.COMMAND, RingProtocol.packet(head))
        var i = 9
        for (n in 2..dataPackets) {
            val h = ByteArray(15)
            h[0] = 0x15; h[1] = n.toByte()
            for (k in 0 until 13) { h[2 + k] = (if (i < slots.size) slots[i] else 0).toByte(); i++ }
            out += Reply(Channel.COMMAND, RingProtocol.packet(h))
        }
        return out
    }

    /** Steps in 15-minute buckets for [daysAgo]: a 0xF0 header, then one packet per active bucket. */
    private fun steps(daysAgo: Int): List<Reply> {
        val start = RingProtocol.midnight(-daysAgo)
        val now = nowSec()
        val buckets = (0 until 96).filter { q -> start + q * 900L <= now && stepsAt(start + q * 900L) > 0 }
        if (buckets.isEmpty()) return listOf(cmd(0x43, 0xFF))
        val c = Calendar.getInstance().apply { timeInMillis = start * 1000 }
        val out = mutableListOf(cmd(0x43, 0xF0, buckets.size))
        buckets.forEachIndexed { idx, q ->
            val steps = stepsAt(start + q * 900L)
            val cal = steps / 20
            val dist = steps * 7 / 10
            out += Reply(Channel.COMMAND, RingProtocol.packet(byteArrayOf(
                0x43,
                RingProtocol.bcdEncode(c.get(Calendar.YEAR) % 100),
                RingProtocol.bcdEncode(c.get(Calendar.MONTH) + 1),
                RingProtocol.bcdEncode(c.get(Calendar.DAY_OF_MONTH)),
                q.toByte(), idx.toByte(), buckets.size.toByte(),
                cal.toByte(), (cal shr 8).toByte(),
                steps.toByte(), (steps shr 8).toByte(),
                dist.toByte(), (dist shr 8).toByte(),
            )))
        }
        return out
    }

    /**
     * Stress and HRV share one layout: header, then packet 1 with 12 half-hour values from byte 3,
     * then packets 2 to 4 with 13 values each from byte 2.
     */
    private fun halfHourLog(cmdId: Int, daysAgo: Int, valueAt: (Long) -> Int): List<Reply> {
        if (daysAgo > 2) return listOf(cmd(cmdId, 0xFF))
        val start = RingProtocol.midnight(-daysAgo)
        val now = nowSec()
        fun v(slot: Int): Byte { val ts = start + slot * 1800L; return if (slot < 48 && ts <= now) valueAt(ts).toByte() else 0 }
        val out = mutableListOf(cmd(cmdId, 0, 4, 30))
        out += Reply(Channel.COMMAND, RingProtocol.packet(ByteArray(15).also { h ->
            h[0] = cmdId.toByte(); h[1] = 1; h[2] = 30
            for (k in 0 until 12) h[3 + k] = v(k)
        }))
        for (n in 2..4) out += Reply(Channel.COMMAND, RingProtocol.packet(ByteArray(15).also { h ->
            h[0] = cmdId.toByte(); h[1] = n.toByte()
            for (k in 0 until 13) h[2 + k] = v(12 + (n - 2) * 13 + k)
        }))
        return out
    }

    // ---------- big-data channel (SpO2, sleep) ----------

    private fun handleBigData(p: ByteArray): List<Reply> {
        if (!bigDataSupported || p.size < 2 || (p[0].toInt() and 0xFF) != 0xBC) return emptyList()
        val payload = when (p[1].toInt() and 0xFF) {
            0x2A -> spo2Payload()
            0x27 -> sleepPayload()
            else -> return emptyList()
        }
        val msg = byteArrayOf(0xBC.toByte(), p[1], payload.size.toByte(), (payload.size shr 8).toByte(), 0, 0) + payload
        // Split like a 23-byte BLE MTU does, so the app's reassembly is exercised.
        return msg.toList().chunked(20).map { Reply(Channel.BIG_DATA, it.toByteArray()) }
    }

    /** Days 2, 1, 0 (oldest first; the parser stops after day 0), each with 24 hourly min/max pairs. */
    private fun spo2Payload(): ByteArray {
        val now = nowSec()
        val out = ArrayList<Byte>()
        for (daysAgo in 2 downTo 0) {
            out += daysAgo.toByte()
            for (hour in 0 until 24) {
                val ts = RingProtocol.midnight(-daysAgo) + hour * 3600L
                val v = if (ts <= now) spo2At(ts) else 0
                out += (if (v > 0) v - 1 else 0).toByte()
                out += (if (v > 0) v + 1 else 0).toByte()
            }
        }
        return out.toByteArray()
    }

    /** Last night and the night before: 23:10 to 06:30 as light, deep, REM and awake segments. */
    private fun sleepPayload(): ByteArray {
        val wokeToday = nowSec() >= RingProtocol.midnight(0) + 7 * 3600L
        val nights = if (wokeToday) listOf(1, 0) else listOf(1)
        val out = ArrayList<Byte>()
        out += nights.size.toByte()
        for (daysAgo in nights) {
            val stages = SLEEP_STAGES
            val start = 23 * 60 + 10
            val end = (start + stages.sumOf { it.second }) % 1440
            out += daysAgo.toByte()
            out += (4 + stages.size * 2).toByte()
            out += start.toByte(); out += (start shr 8).toByte()
            out += end.toByte(); out += (end shr 8).toByte()
            for ((type, mins) in stages) { out += type.toByte(); out += mins.toByte() }
        }
        return out.toByteArray()
    }

    // ---------- the simulated body ----------

    private fun hourOf(ts: Long) = Calendar.getInstance().apply { timeInMillis = ts * 1000 }.get(Calendar.HOUR_OF_DAY)
    private fun asleep(ts: Long) = hourOf(ts).let { it < 7 || it == 23 }

    fun hrAt(ts: Long): Int = if (asleep(ts)) 54 + noise(ts, 1) % 8 else 66 + noise(ts, 2) % 22
    fun stepsAt(ts: Long): Int = if (hourOf(ts) in 7..21) 120 + noise(ts, 3) % 900 else 0
    fun spo2At(ts: Long): Int = 95 + noise(ts, 4) % 4
    fun stressAt(ts: Long): Int = if (asleep(ts)) 10 + noise(ts, 5) % 15 else 20 + noise(ts, 5) % 45
    fun hrvAt(ts: Long): Int = 35 + noise(ts, 6) % 40

    private fun cmd(vararg head: Int) = Reply(Channel.COMMAND, RingProtocol.packet(ByteArray(head.size) { head[it].toByte() }))

    companion object {
        /** stage: 2 light, 3 deep, 4 REM, 5 awake (see SleepSegment). Sums to 7 h 20 min. */
        val SLEEP_STAGES = listOf(
            2 to 40, 3 to 55, 2 to 35, 4 to 25, 2 to 45, 3 to 40, 5 to 5,
            2 to 50, 4 to 30, 2 to 35, 3 to 20, 4 to 30, 2 to 30,
        )

        /** Small stable hash, so a timestamp always maps to the same value. */
        fun noise(ts: Long, salt: Int): Int {
            var x = ts * 2654435761L + salt * 40503L
            x = x xor (x ushr 15); x *= 2246822519L; x = x xor (x ushr 13)
            return (x and 0x7FFFFFFF).toInt()
        }
    }
}
