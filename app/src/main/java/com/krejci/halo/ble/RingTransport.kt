package com.krejci.halo.ble

/**
 * The link between [RingBle] and a ring. [RingBle] owns the protocol and the sync state machine;
 * a transport only moves raw packets.
 *
 * - [GattTransport] talks to the real ring over Android BLE. It is the default on every build.
 * - Debug builds add a fake ring and a TCP bridge to a PC (see docs/ring-bridge.md), so the app
 *   can run in the emulator, which has no real Bluetooth.
 *
 * Listener calls may come from any thread. [RingBle] moves packet handling to its own thread.
 */
interface RingTransport {

    /** Short label for logs and the debug picker, for example "ble", "fake" or "bridge". */
    val name: String

    /** Null when [connect] can be tried now, else a short reason such as "Bluetooth is off". */
    fun unavailableReason(): String?

    /**
     * Start connecting to the ring at [address]. Progress and data arrive on [listener].
     * May throw for an address the transport cannot use.
     */
    fun connect(address: String, listener: Listener)

    /** Drop the link. No more listener calls are made for this connection afterwards. */
    fun disconnect()

    /**
     * Send one packet. Packets reach the ring in the order they were written. A transport that
     * cannot deliver one reports it through [Listener.onWriteFailed] instead of dropping it silently.
     */
    fun write(channel: Channel, packet: ByteArray)

    /** The ring has two GATT services: 16-byte commands, and a "big data" channel for SpO2 and sleep. */
    enum class Channel { COMMAND, BIG_DATA }

    interface Listener {
        /** The raw link is up; the transport is still setting up notifications. */
        fun onLinkUp()

        /** Ready for writes. [hasBigData] is false when the ring lacks the big-data service. */
        fun onReady(hasBigData: Boolean)

        /** The link came up but the ring service is missing or unusable. */
        fun onSetupFailed(reason: String)

        /** The link dropped or the connect attempt failed. */
        fun onDisconnected()

        /** One notification from the ring. */
        fun onPacket(channel: Channel, data: ByteArray)

        /** A written packet could not be delivered, for example after the stack stayed busy. */
        fun onWriteFailed(channel: Channel, reason: String) {}
    }
}

/**
 * The small part of [android.os.Handler] that [RingBle] uses. The default runs on the main
 * looper; unit tests pass a virtual clock so a whole sync runs in milliseconds.
 */
interface RingScheduler {
    fun post(task: Runnable)
    fun postDelayed(task: Runnable, delayMs: Long)
    fun removeCallbacks(task: Runnable)
}

class MainLooperScheduler : RingScheduler {
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    override fun post(task: Runnable) { handler.post(task) }
    override fun postDelayed(task: Runnable, delayMs: Long) { handler.postDelayed(task, delayMs) }
    override fun removeCallbacks(task: Runnable) { handler.removeCallbacks(task) }
}
