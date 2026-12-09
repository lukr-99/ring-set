package com.krejci.halo.ble

import com.krejci.halo.ble.debug.BridgeFrames
import com.krejci.halo.ble.debug.FakeRing
import com.krejci.halo.ble.debug.TcpBridgeTransport
import com.krejci.halo.data.MetricType
import com.krejci.halo.data.SyncResult
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicReference

/**
 * Runs RingBle over a real TCP socket against a tiny in-test bridge that speaks the same frames
 * as tools/ring-bridge/bridge.py and answers with [FakeRing].
 */
class TcpBridgeTransportTest {

    private val sched = ThreadScheduler()
    private val server = ServerSocket(0, 1, InetAddress.getLoopbackAddress())
    private val ring = FakeRing()
    private val frames = java.util.Collections.synchronizedList(mutableListOf<Int>())

    private val bridge = Thread {
        while (!server.isClosed) {
            val client = try { server.accept() } catch (_: Exception) { break }
            client.use { s ->
                val input = BufferedInputStream(s.getInputStream())
                val out = s.getOutputStream()
                fun send(type: Int, payload: ByteArray = ByteArray(0)) = synchronized(out) { out.write(BridgeFrames.encode(type, payload)); out.flush() }
                try {
                    while (true) {
                        val f = BridgeFrames.read(input) ?: break
                        frames += f.type
                        when (f.type) {
                            BridgeFrames.CONNECT -> { send(BridgeFrames.LINK_UP); send(BridgeFrames.READY, byteArrayOf(1)) }
                            BridgeFrames.DISCONNECT -> break
                            BridgeFrames.WRITE -> {
                                val ch = if (f.payload[0].toInt() == BridgeFrames.CH_BIG_DATA) RingTransport.Channel.BIG_DATA else RingTransport.Channel.COMMAND
                                for (r in ring.handle(ch, f.payload.copyOfRange(1, f.payload.size))) {
                                    val c = if (r.channel == RingTransport.Channel.BIG_DATA) BridgeFrames.CH_BIG_DATA else BridgeFrames.CH_COMMAND
                                    send(BridgeFrames.NOTIFY, byteArrayOf(c.toByte()) + r.data)
                                }
                            }
                        }
                    }
                } catch (_: Exception) {}
            }
        }
    }.apply { isDaemon = true; start() }

    @After fun tearDown() { server.close(); sched.shutdown() }

    private fun waitFor(ms: Long, cond: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { if (cond()) return true; Thread.sleep(20) }
        return cond()
    }

    @Test fun fullSyncOverTcp() {
        val ble = RingBle(TcpBridgeTransport("127.0.0.1", server.localPort), "AA:BB:CC:DD:EE:FF", sched)
        val result = AtomicReference<SyncResult?>(null)
        sched.call { ble.sync { result.set(it) } }
        assertTrue("sync over TCP did not finish", waitFor(30_000) { result.get() != null })
        val r = result.get()!!
        for (m in MetricType.entries) assertTrue("no ${m.name}: ${r.newCounts}", (r.newCounts[m] ?: 0) > 0)
        assertTrue(r.sleep.isNotEmpty())
        assertEquals(0, ring.badChecksums)
        assertTrue(waitFor(3_000) { ble.battery.value != null })

        sched.call { ble.disconnect() }
        assertTrue("bridge did not get DISCONNECT", waitFor(3_000) { BridgeFrames.DISCONNECT in frames })
        assertEquals(Conn.DISCONNECTED, ble.conn.value)
    }

    @Test fun missingBridgeFailsFastWithAClearMessage() {
        val port = server.localPort
        server.close()
        val ble = RingBle(TcpBridgeTransport("127.0.0.1", port), "AA:BB:CC:DD:EE:FF", sched)
        sched.call { ble.readBattery() }
        assertTrue(waitFor(6_000) { ble.status.value.startsWith("No ring bridge") })
        assertTrue(waitFor(2_000) { ble.conn.value == Conn.DISCONNECTED })
    }

    @Test fun framesRoundTrip() {
        val payload = byteArrayOf(1, 2, 3, 0xFF.toByte())
        val bytes = BridgeFrames.encode(BridgeFrames.NOTIFY, payload) + BridgeFrames.encode(BridgeFrames.DISCONNECT)
        assertArrayEquals(byteArrayOf(0x83.toByte(), 0, 4, 1, 2, 3, 0xFF.toByte()), bytes.copyOf(7))
        val input = ByteArrayInputStream(bytes)
        val a = BridgeFrames.read(input)!!
        assertEquals(BridgeFrames.NOTIFY, a.type)
        assertArrayEquals(payload, a.payload)
        val b = BridgeFrames.read(input)!!
        assertEquals(BridgeFrames.DISCONNECT, b.type)
        assertEquals(0, b.payload.size)
        assertNull(BridgeFrames.read(input))
    }

    @Test(expected = EOFException::class) fun truncatedFrameThrows() {
        BridgeFrames.read(ByteArrayInputStream(byteArrayOf(0x83.toByte(), 0, 5, 1)))
    }
}
