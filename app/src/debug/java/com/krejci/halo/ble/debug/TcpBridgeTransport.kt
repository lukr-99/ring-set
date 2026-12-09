package com.krejci.halo.ble.debug

import android.util.Log
import com.krejci.halo.ble.RingTransport
import java.io.BufferedInputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

/**
 * Reaches a ring through tools/ring-bridge/bridge.py on the PC, over plain TCP. From the emulator
 * the host PC is 10.0.2.2; with `adb reverse tcp:7880 tcp:7880` use 127.0.0.1 instead.
 *
 * One TCP connection is one ring connection. Socket work never runs on the caller's thread: a
 * reader thread turns frames into listener calls and a single writer thread sends frames.
 */
class TcpBridgeTransport(
    private val host: String,
    private val port: Int = BridgeFrames.DEFAULT_PORT,
) : RingTransport {

    override val name = "bridge"

    private val lock = Any()
    private var socket: Socket? = null
    private var out: OutputStream? = null
    private var writer: ExecutorService? = null
    /** Bumped on every connect and disconnect, so an old reader thread stays quiet. */
    @Volatile private var generation = 0

    override fun unavailableReason(): String? = null

    override fun connect(address: String, listener: RingTransport.Listener) {
        val gen: Int
        val exec = Executors.newSingleThreadExecutor()
        synchronized(lock) {
            closeLocked()
            gen = ++generation
            writer = exec
        }
        Thread({ run(gen, address, listener) }, "ring-bridge-reader").apply { isDaemon = true }.start()
    }

    private fun run(gen: Int, address: String, listener: RingTransport.Listener) {
        val s = Socket()
        var reached = false
        try {
            s.tcpNoDelay = true
            s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            reached = true
            synchronized(lock) {
                if (gen != generation) { s.close(); return }
                socket = s; out = s.getOutputStream()
            }
            send(gen, BridgeFrames.encode(BridgeFrames.CONNECT, address.toByteArray(Charsets.UTF_8)))
            val input = BufferedInputStream(s.getInputStream())
            while (true) {
                val f = BridgeFrames.read(input) ?: break
                if (gen != generation) return
                when (f.type) {
                    BridgeFrames.LINK_UP -> listener.onLinkUp()
                    BridgeFrames.READY -> listener.onReady(f.payload.firstOrNull()?.toInt() == 1)
                    BridgeFrames.NOTIFY -> if (f.payload.isNotEmpty()) {
                        val ch = if (f.payload[0].toInt() == BridgeFrames.CH_BIG_DATA) RingTransport.Channel.BIG_DATA else RingTransport.Channel.COMMAND
                        listener.onPacket(ch, f.payload.copyOfRange(1, f.payload.size))
                    }
                    BridgeFrames.ERROR -> listener.onSetupFailed("Bridge: " + String(f.payload, Charsets.UTF_8))
                    BridgeFrames.DISCONNECTED -> {
                        Log.i(TAG, "Bridge says ring disconnected: ${String(f.payload, Charsets.UTF_8)}")
                        break
                    }
                    else -> Log.w(TAG, "Unknown frame type ${f.type}")
                }
            }
        } catch (e: Exception) {
            if (gen == generation) {
                Log.w(TAG, "Bridge link to $host:$port failed: ${e.message}")
                if (!reached) listener.onSetupFailed("No ring bridge at $host:$port. Start tools/ring-bridge first.")
            }
        }
        val stillOurs = synchronized(lock) {
            if (gen == generation) { closeLocked(); generation++; true } else false
        }
        try { s.close() } catch (_: Exception) {}
        if (stillOurs) listener.onDisconnected()
    }

    override fun disconnect() {
        synchronized(lock) {
            generation++
            val o = out
            val w = writer
            if (o != null && w != null) {
                // Tell the bridge to release the ring, then close. Both on the writer thread.
                try {
                    w.execute {
                        try { o.write(BridgeFrames.encode(BridgeFrames.DISCONNECT)); o.flush() } catch (_: Exception) {}
                    }
                } catch (_: Exception) {}
            }
            closeLocked()
        }
    }

    /** Caller holds [lock]. Closes the socket after queued writes finish. */
    private fun closeLocked() {
        val s = socket
        val w = writer
        socket = null; out = null; writer = null
        if (w != null) {
            try { w.execute { try { s?.close() } catch (_: Exception) {} } } catch (_: Exception) {}
            w.shutdown()
        } else {
            try { s?.close() } catch (_: Exception) {}
        }
    }

    override fun write(channel: RingTransport.Channel, packet: ByteArray) {
        val ch = if (channel == RingTransport.Channel.BIG_DATA) BridgeFrames.CH_BIG_DATA else BridgeFrames.CH_COMMAND
        send(generation, BridgeFrames.encode(BridgeFrames.WRITE, byteArrayOf(ch.toByte()) + packet))
    }

    private fun send(gen: Int, frame: ByteArray) {
        synchronized(lock) {
            if (gen != generation) return
            val o = out ?: return
            val w = writer ?: return
            try {
                w.execute { try { o.write(frame); o.flush() } catch (e: Exception) { Log.w(TAG, "write failed: ${e.message}") } }
            } catch (_: Exception) {}
        }
    }

    companion object {
        private const val TAG = "RingBridge"
        private const val CONNECT_TIMEOUT_MS = 4_000
    }
}
