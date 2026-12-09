package com.krejci.halo.ble

/**
 * Sends GATT writes one at a time, in order.
 *
 * Android allows only one GATT operation at a time. A second `writeCharacteristic` call made before
 * the first one finishes is refused ("prior command is not finished"), and the packet never reaches
 * the ring. The sync sends commands back to back, so without this queue some requests were lost,
 * for example the request for today's heart-rate history.
 *
 * The queue keeps the head packet until the stack accepts it and reports it done through
 * [onWriteComplete]. A refused write is retried with a growing delay. When the retries run out the
 * packet is dropped and reported through [onDropped], never silently.
 *
 * Plain Kotlin with no Android types, so JVM unit tests can drive it with a fake [Sink].
 * Calls may come from any thread.
 */
class GattWriteQueue(
    private val scheduler: RingScheduler,
    private val sink: Sink,
    private val onDropped: (channel: RingTransport.Channel, packet: ByteArray, reason: String) -> Unit,
    private val maxRetries: Int = MAX_RETRIES,
    private val retryDelayMs: Long = RETRY_DELAY_MS,
    private val completeTimeoutMs: Long = COMPLETE_TIMEOUT_MS,
) {
    /** What the stack said to one write call. */
    enum class Result { SENT, BUSY, FAILED }

    fun interface Sink {
        fun send(channel: RingTransport.Channel, packet: ByteArray): Result
    }

    private class Item(val channel: RingTransport.Channel, val packet: ByteArray)

    private val lock = Any()
    private val items = ArrayDeque<Item>()
    private var inFlight = false
    private var attempts = 0
    private var lastResult = Result.SENT

    private val retryTask = Runnable { pump() }

    // Some stacks do not report completion for write-without-response. Do not stall the queue.
    private val completeTimeout = Runnable { onWriteComplete() }

    /** Packets waiting or in flight. */
    val size: Int get() = synchronized(lock) { items.size }

    fun enqueue(channel: RingTransport.Channel, packet: ByteArray) {
        synchronized(lock) { items.addLast(Item(channel, packet.copyOf())) }
        pump()
    }

    /** The stack finished the write in flight (`onCharacteristicWrite`). */
    fun onWriteComplete() {
        synchronized(lock) {
            if (!inFlight) return
            scheduler.removeCallbacks(completeTimeout)
            inFlight = false
            items.removeFirstOrNull()
        }
        pump()
    }

    /** Forget everything, for example when the link drops. */
    fun clear() {
        synchronized(lock) {
            scheduler.removeCallbacks(retryTask)
            scheduler.removeCallbacks(completeTimeout)
            items.clear()
            inFlight = false
            attempts = 0
        }
    }

    private fun pump() {
        while (true) {
            val dropped: Item
            synchronized(lock) {
                if (inFlight) return
                val head = items.firstOrNull() ?: return
                val r = sink.send(head.channel, head.packet)
                if (r == Result.SENT) {
                    inFlight = true
                    attempts = 0
                    scheduler.postDelayed(completeTimeout, completeTimeoutMs)
                    return
                }
                lastResult = r
                attempts++
                if (attempts <= maxRetries) {
                    scheduler.removeCallbacks(retryTask)
                    scheduler.postDelayed(retryTask, retryDelayMs * attempts)
                    return
                }
                attempts = 0
                dropped = items.removeFirst()
            }
            // Report outside the lock, then carry on with the next packet.
            onDropped(dropped.channel, dropped.packet, "stack refused the write ${maxRetries + 1} times (${lastResult.name.lowercase()})")
        }
    }

    companion object {
        const val MAX_RETRIES = 10
        const val RETRY_DELAY_MS = 10L
        const val COMPLETE_TIMEOUT_MS = 300L
    }
}
