package com.krejci.halo.ble

import com.krejci.halo.ble.GattWriteQueue.Result
import com.krejci.halo.ble.RingTransport.Channel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The phone dropped the request for today's HR history because it was written while the previous
 * write was still running. These tests drive [GattWriteQueue] with a fake stack that refuses a
 * write in the same way.
 */
class GattWriteQueueTest {

    /** A fake GATT stack: one write at a time, finished [opMs] later, plus extra refusals on demand. */
    private class BusyStack(val clock: VirtualScheduler, val opMs: Long = 7) : GattWriteQueue.Sink {
        lateinit var queue: GattWriteQueue
        val delivered = mutableListOf<Byte>()
        var busy = false
        var refusals = 0
        var refuseNext = 0
        var reportCompletion = true
        var alwaysRefuse = false

        override fun send(channel: Channel, packet: ByteArray): Result {
            if (busy || alwaysRefuse || refuseNext > 0) {
                if (refuseNext > 0) refuseNext--
                refusals++
                return Result.BUSY
            }
            busy = true
            delivered += packet[1]
            clock.postDelayed({
                busy = false
                if (reportCompletion) queue.onWriteComplete()
            }, opMs)
            return Result.SENT
        }
    }

    private fun setUp(stack: BusyStack, dropped: MutableList<Byte>): GattWriteQueue {
        val q = GattWriteQueue(stack.clock, stack, { _, p, _ -> dropped += p[1] })
        stack.queue = q
        return q
    }

    private fun pkt(n: Int) = byteArrayOf(0x15, n.toByte())

    @Test
    fun backToBackWritesAllArriveInOrder() {
        val clock = VirtualScheduler()
        val stack = BusyStack(clock)
        val dropped = mutableListOf<Byte>()
        val q = setUp(stack, dropped)

        // A sync writes several requests in the same instant, like the HR history requests did.
        for (i in 0 until 20) q.enqueue(if (i % 3 == 0) Channel.BIG_DATA else Channel.COMMAND, pkt(i))
        // Something else holds the stack for a moment too.
        stack.refuseNext = 4

        clock.advanceBy(5_000)

        assertEquals((0 until 20).map { it.toByte() }, stack.delivered)
        assertTrue("no packet may be dropped", dropped.isEmpty())
        assertTrue("the fake stack must have refused some writes", stack.refusals > 0)
        assertEquals(0, q.size)
    }

    @Test
    fun aWriteThatNeverGetsThroughIsReportedAndTheQueueMovesOn() {
        val clock = VirtualScheduler()
        val stack = BusyStack(clock)
        val dropped = mutableListOf<Byte>()
        val q = setUp(stack, dropped)

        stack.alwaysRefuse = true
        q.enqueue(Channel.COMMAND, pkt(1))
        clock.advanceBy(60_000)
        assertEquals(listOf<Byte>(1), dropped)
        assertEquals(GattWriteQueue.MAX_RETRIES + 1, stack.refusals)

        stack.alwaysRefuse = false
        q.enqueue(Channel.COMMAND, pkt(2))
        clock.advanceBy(1_000)
        assertEquals(listOf<Byte>(2), stack.delivered)
    }

    @Test
    fun aMissingCompletionDoesNotStallTheQueue() {
        val clock = VirtualScheduler()
        val stack = BusyStack(clock)
        val dropped = mutableListOf<Byte>()
        val q = setUp(stack, dropped)

        stack.reportCompletion = false
        for (i in 0 until 3) q.enqueue(Channel.COMMAND, pkt(i))
        clock.advanceBy(5_000)

        assertEquals(listOf<Byte>(0, 1, 2), stack.delivered)
        assertTrue(dropped.isEmpty())
    }

    @Test
    fun clearForgetsWaitingWrites() {
        val clock = VirtualScheduler()
        val stack = BusyStack(clock)
        val dropped = mutableListOf<Byte>()
        val q = setUp(stack, dropped)

        for (i in 0 until 5) q.enqueue(Channel.COMMAND, pkt(i))
        q.clear()
        clock.advanceBy(5_000)

        assertEquals(listOf<Byte>(0), stack.delivered)
        assertEquals(0, q.size)
        assertTrue(dropped.isEmpty())
    }

    /** A stack that takes every write at once and reports completion only when the test says so. */
    private class ManualStack(var result: Result = Result.SENT) : GattWriteQueue.Sink {
        val delivered = mutableListOf<Byte>()
        var calls = 0
        override fun send(channel: Channel, packet: ByteArray): Result {
            calls++
            if (result == Result.SENT) delivered += packet[1]
            return result
        }
    }

    @Test
    fun aLateCompletionAfterTheTimeoutDoesNotFinishTheNextWrite() {
        val clock = VirtualScheduler()
        val stack = ManualStack()
        val dropped = mutableListOf<Byte>()
        val q = GattWriteQueue(clock, stack, { _, p, _ -> dropped += p[1] })

        for (i in 0 until 3) q.enqueue(Channel.COMMAND, pkt(i))
        assertEquals(listOf<Byte>(0), stack.delivered)

        // No completion for write 0: the queue gives up on it after the timeout and sends write 1.
        clock.advanceBy(GattWriteQueue.COMPLETE_TIMEOUT_MS)
        assertEquals(listOf<Byte>(0, 1), stack.delivered)

        // Now the late completion for write 0 arrives. It must not finish write 1.
        q.onWriteComplete()
        assertEquals(listOf<Byte>(0, 1), stack.delivered)

        // The real completion for write 1 lets write 2 go.
        q.onWriteComplete()
        assertEquals(listOf<Byte>(0, 1, 2), stack.delivered)
        assertTrue(dropped.isEmpty())
    }

    @Test
    fun aLateCompletionAfterClearDoesNotFinishTheNextWrite() {
        val clock = VirtualScheduler()
        val stack = ManualStack()
        val q = GattWriteQueue(clock, stack, { _, _, _ -> })

        q.enqueue(Channel.COMMAND, pkt(0))
        q.clear()
        q.enqueue(Channel.COMMAND, pkt(5))
        q.enqueue(Channel.COMMAND, pkt(6))
        assertEquals(listOf<Byte>(0, 5), stack.delivered)

        q.onWriteComplete() // late, for write 0
        assertEquals(listOf<Byte>(0, 5), stack.delivered)
        q.onWriteComplete() // for write 5
        assertEquals(listOf<Byte>(0, 5, 6), stack.delivered)
    }

    @Test
    fun aRejectedWriteIsDroppedAtOnceWithoutRetries() {
        val clock = VirtualScheduler()
        val stack = ManualStack(Result.FAILED)
        val dropped = mutableListOf<Byte>()
        val q = GattWriteQueue(clock, stack, { _, p, _ -> dropped += p[1] })

        q.enqueue(Channel.COMMAND, pkt(1))
        q.enqueue(Channel.COMMAND, pkt(2))
        assertEquals(listOf<Byte>(1, 2), dropped)
        assertEquals("no retries for a rejected write", 2, stack.calls)
        assertEquals(0, q.size)
    }
}
