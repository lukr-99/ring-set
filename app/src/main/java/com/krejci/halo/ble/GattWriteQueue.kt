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
 * [onWriteComplete]. A write refused as busy is retried with a growing delay. A write that fails
 * for any other reason, or stays busy after the retries, is dropped and reported through
 * [onDropped], never silently.
 *
 * Each sent write gets a sequence number. The stack reports completions in the order it took the
 * writes, so the queue matches each completion to the oldest write still waiting for one. A
 * completion for a write the queue already gave up on (after the timeout, or after [clear]) is
 * ignored, so it cannot finish the write that is in flight now.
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
    private var nextSeq = 0L
    private var inFlightSeq = NONE
    /** Sequence numbers of sent writes whose completion has not arrived yet, oldest first. */
    private val awaiting = ArrayDeque<Long>()

    private val retryTask = Runnable { pump() }

    // Some stacks do not report completion for write-without-response. Do not stall the queue.
    private val completeTimeout = Runnable { finishInFlight() }

    /** Packets waiting or in flight. */
    val size: Int get() = synchronized(lock) { items.size }

    fun enqueue(channel: RingTransport.Channel, packet: ByteArray) {
        synchronized(lock) { items.addLast(Item(channel, packet.copyOf())) }
        pump()
    }

    /** The stack finished a write (`onCharacteristicWrite`). */
    fun onWriteComplete() {
        synchronized(lock) {
            val seq = awaiting.removeFirstOrNull() ?: return
            if (seq != inFlightSeq) return // late completion for a write already given up on
        }
        finishInFlight()
    }

    private fun finishInFlight() {
        synchronized(lock) {
            if (!inFlight) return
            scheduler.removeCallbacks(completeTimeout)
            inFlight = false
            inFlightSeq = NONE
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
            inFlightSeq = NONE
            attempts = 0
        }
    }

    private fun pump() {
        while (true) {
            val dropped: Item
            val reason: String
            synchronized(lock) {
                if (inFlight) return
                val head = items.firstOrNull() ?: return
                val r = sink.send(head.channel, head.packet)
                if (r == Result.SENT) {
                    val seq = nextSeq++
                    inFlight = true
                    inFlightSeq = seq
                    attempts = 0
                    awaiting.addLast(seq)
                    // Forget the expected completion after a while, so a stack that never reports
                    // one cannot shift the matching for later writes.
                    scheduler.postDelayed({ synchronized(lock) { awaiting.remove(seq) } }, completeTimeoutMs * FORGET_FACTOR)
                    scheduler.postDelayed(completeTimeout, completeTimeoutMs)
                    return
                }
                if (r == Result.BUSY && attempts < maxRetries) {
                    attempts++
                    scheduler.removeCallbacks(retryTask)
                    scheduler.postDelayed(retryTask, retryDelayMs * attempts)
                    return
                }
                reason = if (r == Result.BUSY) "stack stayed busy after ${maxRetries + 1} tries" else "stack rejected the write"
                attempts = 0
                dropped = items.removeFirst()
            }
            // Report outside the lock, then carry on with the next packet.
            onDropped(dropped.channel, dropped.packet, reason)
        }
    }

    companion object {
        const val MAX_RETRIES = 10
        const val RETRY_DELAY_MS = 10L
        const val COMPLETE_TIMEOUT_MS = 300L
        private const val FORGET_FACTOR = 10
        private const val NONE = -1L
    }
}
