package com.krejci.halo.ble

import java.util.PriorityQueue
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit

/** A virtual clock: tasks run only when the test advances time, so a 30 s sync takes milliseconds. */
class VirtualScheduler : RingScheduler {
    var now = 0L
        private set
    private var seq = 0L
    private class Task(val at: Long, val seq: Long, val r: Runnable)
    private val queue = PriorityQueue<Task>(compareBy<Task>({ it.at }, { it.seq }))

    override fun post(task: Runnable) = postDelayed(task, 0)
    override fun postDelayed(task: Runnable, delayMs: Long) { queue += Task(now + delayMs, seq++, task) }
    override fun removeCallbacks(task: Runnable) { queue.removeIf { it.r === task } }

    fun advanceBy(ms: Long) {
        val end = now + ms
        while (true) {
            val t = queue.peek() ?: break
            if (t.at > end) break
            queue.poll()
            now = t.at
            t.r.run()
        }
        now = end
    }

    /** Advance in 100 ms steps until [done] or [maxMs] of virtual time passed. */
    fun runUntil(maxMs: Long, done: () -> Boolean): Boolean {
        val end = now + maxMs
        while (now < end) {
            if (done()) return true
            advanceBy(100)
        }
        return done()
    }
}

/** Real time on one background thread, standing in for the main looper in socket tests. */
class ThreadScheduler : RingScheduler {
    private val exec = Executors.newSingleThreadScheduledExecutor { Thread(it, "test-main").apply { isDaemon = true } }
    private val futures = java.util.concurrent.ConcurrentHashMap<Runnable, ScheduledFuture<*>>()

    override fun post(task: Runnable) = postDelayed(task, 0)
    override fun postDelayed(task: Runnable, delayMs: Long) {
        futures[task] = exec.schedule(Runnable { futures.remove(task); task.run() }, delayMs, TimeUnit.MILLISECONDS)
    }
    override fun removeCallbacks(task: Runnable) { futures.remove(task)?.cancel(false) }

    /** Run [block] on the scheduler thread and wait for it. */
    fun <T> call(block: () -> T): T = exec.submit(java.util.concurrent.Callable { block() }).get(5, TimeUnit.SECONDS)

    fun shutdown() = exec.shutdownNow()
}
