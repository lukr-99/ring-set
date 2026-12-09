package com.krejci.halo.ble.debug

import com.krejci.halo.ble.RingScheduler
import com.krejci.halo.ble.RingTransport

/**
 * A [RingTransport] backed by the in-process [FakeRing]. No hardware, no network. Replies are
 * delivered through [scheduler] with a small delay, in order, like notifications from a real ring.
 */
class FakeRingTransport(
    private val scheduler: RingScheduler,
    val ring: FakeRing = FakeRing(),
    private val connectDelayMs: Long = 400,
    private val replyDelayMs: Long = 8,
) : RingTransport {

    override val name = "fake"

    private var listener: RingTransport.Listener? = null
    private var connected = false
    /** Bumped on every connect and disconnect, so replies from an old link are dropped. */
    private var generation = 0

    override fun unavailableReason(): String? = null

    override fun connect(address: String, listener: RingTransport.Listener) {
        this.listener = listener
        val gen = ++generation
        scheduler.postDelayed({ if (gen == generation) listener.onLinkUp() }, connectDelayMs / 2)
        scheduler.postDelayed({
            if (gen == generation) { connected = true; listener.onReady(ring.bigDataSupported) }
        }, connectDelayMs)
    }

    override fun disconnect() {
        generation++
        connected = false
    }

    /** Simulate the ring walking away: the app sees a dropped link. */
    fun dropLink() {
        if (!connected) return
        disconnect()
        listener?.onDisconnected()
    }

    override fun write(channel: RingTransport.Channel, packet: ByteArray) {
        if (!connected) return
        val gen = generation
        val replies = ring.handle(channel, packet)
        // Replies to one write keep their order. Replies to different writes may interleave,
        // which the real ring also does.
        replies.forEachIndexed { i, r ->
            scheduler.postDelayed({ if (gen == generation) listener?.onPacket(r.channel, r.data) }, replyDelayMs * (i + 1))
        }
    }
}
